package dev.tmuxremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Opt-in integration test against the disposable fixture in scripts/test-ssh.sh. */
class SshTmuxIntegrationTest {
    @Test fun authenticatesPinsHostAndRestoresPaneAfterDrop() {
        val env = System.getenv()
        val port = env["TMUX_TEST_SSH_PORT"]?.toIntOrNull()
        assumeTrue("Run scripts/test-ssh.sh to start the loopback fixture", port != null)
        val directory = env.getValue("TMUX_TEST_SOCKET_DIR")
        val hostKey = File(env.getValue("TMUX_TEST_SSH_HOST_KEY")).readText().split(' ')[1]
        val fingerprint = fingerprintOf(Base64.getDecoder().decode(hostKey))
        val identity = identity()
        File(env.getValue("TMUX_TEST_SSH_AUTHORIZED_KEYS")).writeText(identity.authorizedKey + "\n")
        localTmux(directory, "new-session", "-d", "-s", "agent test", "-n", "coding window", "-x", "180", "-y", "24",
            "stty -echo; printf 'agent ready\\n'; cat")
        try {
            DropProxy(port!!).use { proxy ->
                val host = SshHost("127.0.0.1", proxy.port, env.getValue("TMUX_TEST_SSH_USER"), fingerprint)
                SshClient(host.copy(fingerprint = "SHA256:" + "A".repeat(43)), identity).use { wrong ->
                    assertThrows(HostKeyRejected::class.java) { wrong.execute("true") }
                }
                SshClient(host, identity()).use { wrong ->
                    assertThrows(LoginRejected::class.java) { wrong.execute("true") }
                }
                SshClient(host, identity).use { ssh ->
                    val tmux = Tmux(ssh::execute)
                    val pane = tmux.listPanes().single()
                    assertEquals("agent test", pane.sessionName)
                    assertEquals("coding window", pane.windowName)
                    await { tmux.capture(pane.ref).contains("agent ready") }
                    val reply = "Literal 'quote' \"double\" \\ \$HOME ; #{pane_id} %1 & π 日本語"
                    tmux.send(pane.ref, reply)
                    await { tmux.capture(pane.ref).lineSequence().any { it == reply } }
                    tmux.split(pane.ref, sideBySide = true)
                    val columns = tmux.listPanes().sortedBy { it.geometry.left }
                    assertEquals(2, columns.size)
                    assertEquals(pane.ref, columns[0].ref)
                    assertEquals(columns[0].geometry.width + 1, columns[1].geometry.left)
                    assertEquals(columns[0].geometry.top, columns[1].geometry.top)
                    tmux.split(pane.ref, sideBySide = false)
                    val mixed = tmux.listPanes()
                    assertEquals(3, mixed.size)
                    assertTrue(mixed.all { it.geometry.fitsWindow() && !it.geometry.zoomed })
                    val leftColumn = mixed.filter { it.geometry.left == 0 }.sortedBy { it.geometry.top }
                    assertEquals(2, leftColumn.size)
                    assertEquals(leftColumn[0].geometry.height + 1, leftColumn[1].geometry.top)
                    localTmux(directory, "resize-pane", "-Z", "-t", pane.ref.target)
                    assertTrue(tmux.listPanes().all { it.geometry.zoomed })
                    localTmux(directory, "resize-pane", "-Z", "-t", pane.ref.target)

                    proxy.dropConnections()
                    val resumed = awaitValue {
                        try { tmux.listPanes().single { it.ref == pane.ref } } catch (_: SshDisconnected) { null }
                    }
                    assertEquals(pane.ref, resumed.ref)
                    assertEquals(1, tmux.capture(resumed.ref).lineSequence().count { it == reply })

                    localTmux(directory, "kill-server")
                    await { tmux.listPanes().isEmpty() }
                    localTmux(directory, "new-session", "-d", "-s", "replacement", "sleep 60")
                    val replacement = tmux.listPanes().single().ref
                    assertEquals(pane.ref.pane, replacement.pane)
                    assertThrows(PaneGone::class.java) { tmux.split(pane.ref, sideBySide = true) }
                    assertEquals(1, tmux.listPanes().size)
                }
            }
        } finally {
            runCatching { localTmux(directory, "kill-server") }
        }
    }

    private fun identity() = SshIdentity(KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    })

    private fun localTmux(directory: String, vararg args: String) {
        val process = ProcessBuilder("tmux", "-f", "/dev/null", *args).redirectErrorStream(true).run {
            environment()["TMUX_TMPDIR"] = directory
            environment().remove("TMUX")
            start()
        }
        assertTrue("tmux did not exit", process.waitFor(8, TimeUnit.SECONDS))
        assertEquals(process.inputStream.bufferedReader().readText(), 0, process.exitValue())
    }

    private fun await(predicate: () -> Boolean) = awaitValue { true.takeIf { predicate() } }
    private fun <T> awaitValue(call: () -> T?): T {
        repeat(30) {
            call()?.let { return it }
            Thread.sleep(100)
        }
        error("Condition did not become true")
    }
}

private class DropProxy(private val upstreamPort: Int) : AutoCloseable {
    private val address = InetAddress.getByName("127.0.0.1")
    private val listener = ServerSocket(0, 8, address)
    val port: Int get() = listener.localPort
    private val connections = mutableSetOf<Socket>()

    init {
        thread(isDaemon = true) {
            while (!listener.isClosed) {
                val downstream = try { listener.accept() } catch (_: IOException) { break }
                val upstream = try { Socket(address, upstreamPort) } catch (_: IOException) {
                    downstream.close()
                    continue
                }
                synchronized(connections) {
                    connections.add(downstream)
                    connections.add(upstream)
                }
                relay(downstream, upstream)
                relay(upstream, downstream)
            }
        }
    }

    private fun relay(from: Socket, to: Socket) {
        thread(isDaemon = true) {
            try { from.getInputStream().copyTo(to.getOutputStream()) } catch (_: IOException) {
                // Disconnects are deliberate in this fixture.
            } finally {
                from.close()
                to.close()
                synchronized(connections) { connections.removeAll(listOf(from, to)) }
            }
        }
    }

    fun dropConnections() = synchronized(connections) {
        for (socket in connections) socket.close()
        connections.clear()
    }

    override fun close() {
        listener.close()
        dropConnections()
    }
}
