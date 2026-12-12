package dev.tmuxremote

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.UserInfo
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit

internal data class SshHost(val address: String, val port: Int, val user: String, val fingerprint: String) {
    init {
        require(address.matches(Regex("[A-Za-z0-9][A-Za-z0-9.:%_-]{0,252}|:[A-Fa-f0-9:]+"))) {
            "Enter a host name or IP address, without ssh:// or a port."
        }
        require(port in 1..65535) { "Enter an SSH port from 1 to 65535." }
        require(user.isNotBlank() && user.length <= 80 && user.none { it.isWhitespace() || it.isISOControl() || it == '@' }) {
            "Enter the SSH user that owns the tmux sessions."
        }
        require(fingerprint.matches(Regex("SHA256:[A-Za-z0-9+/]{43}"))) {
            "Enter the host key's SHA256 fingerprint (starting with SHA256:)."
        }
    }
}

internal data class CommandResult(val status: Int, val stdout: String, val stderr: String)
internal class SshDisconnected(cause: Throwable? = null) : IOException("SSH connection lost or unavailable", cause)
internal class HostKeyRejected : IOException("The host key does not match the saved fingerprint.")
internal class LoginRejected : IOException("The host rejected the phone's public key.")
internal class NoCompatibleHostKey : IOException("The server did not offer a supported ECDSA host key.")

internal fun fingerprintOf(key: ByteArray): String = "SHA256:" + Base64.getEncoder().withoutPadding()
    .encodeToString(MessageDigest.getInstance("SHA-256").digest(key))

/** Used sequentially on a worker thread, with one SSH connection per configured host. */
internal class SshClient(private val host: SshHost, private val identity: SshIdentity) : AutoCloseable {
    private var session: Session? = null

    private fun connect(): Session {
        session?.takeIf { it.isConnected }?.let { return it }
        close()
        val pin = PinnedHostKey(host.fingerprint)
        val next = JSch().run {
            addIdentity(identity, null)
            getSession(host.user, host.address, host.port)
        }
        next.hostKeyRepository = pin
        next.setConfig("StrictHostKeyChecking", "yes")
        // A fingerprint pins one key. Negotiate only its key family, not the server's default key.
        next.setConfig("server_host_key", "ecdsa-sha2-nistp256,ecdsa-sha2-nistp384,ecdsa-sha2-nistp521")
        next.setConfig("PreferredAuthentications", "publickey")
        next.setServerAliveInterval(5_000)
        next.setServerAliveCountMax(2)
        try {
            next.connect(8_000)
        } catch (e: JSchException) {
            next.disconnect()
            throw when {
                pin.rejected -> HostKeyRejected()
                e.message.orEmpty().startsWith("Auth fail") -> LoginRejected()
                e.message.orEmpty().contains("algorithmName=server_host_key") -> NoCompatibleHostKey()
                else -> SshDisconnected(e)
            }
        }
        session = next
        return next
    }

    fun execute(command: String): CommandResult = execute(connect(), command)

    // Queued direct keystrokes belong to the current connection, never a newly opened one.
    fun executeConnected(command: String): CommandResult =
        execute(session?.takeIf { it.isConnected } ?: throw SshDisconnected(), command)

    private fun execute(active: Session, command: String): CommandResult {
        var channel: ChannelExec? = null
        try {
            channel = active.openChannel("exec") as ChannelExec
            val stdout = LimitedOutput()
            val stderr = LimitedOutput(8 * 1024)
            channel.setCommand(command)
            channel.setPty(false)
            channel.setInputStream(null)
            channel.setOutputStream(stdout)
            channel.setErrStream(stderr)
            channel.connect(5_000)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (!channel.isClosed) {
                if (!active.isConnected || System.nanoTime() >= deadline) throw SshDisconnected()
                Thread.sleep(20)
            }
            // Closing a transport without receiving the remote exit status is not success.
            val status = channel.exitStatus
            if (status == -1) throw SshDisconnected()
            return CommandResult(status, stdout.text(), stderr.text())
        } catch (e: JSchException) {
            close()
            throw SshDisconnected(e)
        } catch (e: SshDisconnected) {
            close()
            throw e
        } finally {
            channel?.disconnect()
        }
    }

    /** Allocate on the already-pinned session, without opening or replacing that transport. */
    fun paneEventChannel(pane: PaneRef): SshPaneEventChannel {
        val active = session?.takeIf { it.isConnected } ?: throw SshDisconnected()
        val channel = try {
            active.openChannel("exec") as ChannelExec
        } catch (e: JSchException) {
            throw IOException("Could not open a pane event channel.", e)
        }
        return SshPaneEventChannel(channel, pane)
    }

    fun listDirectory(path: String?): DirectoryListing {
        val active = connect()
        var channel: ChannelSftp? = null
        try {
            channel = active.openChannel("sftp") as ChannelSftp
            channel.connect(5_000)
            val resolved = path ?: channel.home
            if (!isAbsoluteRemotePath(resolved)) throw IOException("SFTP did not return an absolute directory path.")
            val directory = resolved.trimEnd('/').ifEmpty { "/" }
            val entries = mutableListOf<DirectoryEntry>()
            var truncated = false
            channel.ls(sftpDirectoryArgument(directory)) { entry ->
                if (!isRemoteEntryName(entry.filename)) return@ls ChannelSftp.LsEntrySelector.CONTINUE
                if (entries.size == 2_000) {
                    truncated = true
                    return@ls ChannelSftp.LsEntrySelector.BREAK
                }
                val kind = when {
                    entry.attrs.isDir -> EntryKind.DIRECTORY
                    entry.attrs.isLink -> EntryKind.LINK
                    else -> EntryKind.FILE
                }
                entries += DirectoryEntry(entry.filename, kind)
                ChannelSftp.LsEntrySelector.CONTINUE
            }
            return DirectoryListing(directory, entries.distinctBy { it.name }.sortedWith(
                compareBy<DirectoryEntry> { it.kind.ordinal }.thenBy { it.name.lowercase() }.thenBy { it.name }), truncated)
        } catch (e: JSchException) {
            if (!active.isConnected) throw SshDisconnected(e)
            throw IOException("Could not open SFTP on this host. Check that the SSH server enables it.", e)
        } catch (e: SftpException) {
            if (!active.isConnected || e.id == ChannelSftp.SSH_FX_CONNECTION_LOST) throw SshDisconnected(e)
            val message = when (e.id) {
                ChannelSftp.SSH_FX_NO_SUCH_FILE -> "That directory is not visible over SFTP."
                ChannelSftp.SSH_FX_PERMISSION_DENIED -> "SFTP does not have permission to list that directory."
                else -> "Could not list that directory over SFTP."
            }
            throw IOException(message, e)
        } finally {
            channel?.disconnect()
        }
    }

    override fun close() {
        session?.disconnect()
        session = null
    }
}

/** Separate channel: neither its lifetime nor its failure closes the command transport. */
internal class SshPaneEventChannel(private val channel: ChannelExec, private val pane: PaneRef) : AutoCloseable {
    private var remoteStdin: OutputStream? = null

    fun start(): TmuxPaneEvents {
        val (input, output) = open(paneEventsCommand(pane))
        return TmuxPaneEvents(input, output, pane)
    }

    fun startDetached(): DetachedPaneEvents = DetachedPaneEvents(open(detachedPaneEventsCommand(pane)).first)

    private fun open(command: String): Pair<InputStream, OutputStream> {
        channel.setCommand(command)
        channel.setPty(false)
        // Drain stdout through a pipe; discard diagnostics rather than retaining remote output.
        channel.setErrStream(object : OutputStream() {
            override fun write(value: Int) = Unit
            override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
        })
        val input: InputStream = channel.inputStream
        val output = channel.outputStream.also { remoteStdin = it }
        try {
            channel.connect(3_000)
        } catch (e: JSchException) {
            throw IOException("Could not start tmux pane events.", e)
        }
        return input to output
    }

    override fun close() {
        try {
            // EOF also stops the non-attaching watcher when the SSH session itself is reused.
            remoteStdin?.close()
        } catch (_: IOException) {
            // The transport may already be gone.
        } finally {
            channel.disconnect()
        }
    }
}

private class PinnedHostKey(private val expected: String) : HostKeyRepository {
    var rejected: Boolean = false
        private set

    override fun check(host: String, key: ByteArray): Int {
        rejected = fingerprintOf(key) != expected
        return if (rejected) HostKeyRepository.CHANGED else HostKeyRepository.OK
    }
    override fun add(hostkey: HostKey, ui: UserInfo?) = Unit
    override fun remove(host: String, type: String?) = Unit
    override fun remove(host: String, type: String?, key: ByteArray?) = Unit
    override fun getKnownHostsRepositoryID(): String = "pinned host fingerprint"
    override fun getHostKey(): Array<HostKey> = emptyArray()
    override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
}

private class LimitedOutput(private val limit: Int = 768 * 1024) : OutputStream() {
    private val buffer = ByteArrayOutputStream()
    private var truncated = false

    @Synchronized
    override fun write(value: Int) {
        if (buffer.size() < limit) buffer.write(value) else truncated = true
    }

    @Synchronized
    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        val n = length.coerceAtMost(limit - buffer.size())
        buffer.write(bytes, offset, n)
        truncated = truncated || n < length
    }

    @Synchronized
    fun text(): String {
        if (truncated) throw IOException("The host returned too much output.")
        return buffer.toString(Charsets.UTF_8.name())
    }
}
