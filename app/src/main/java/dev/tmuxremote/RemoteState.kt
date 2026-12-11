package dev.tmuxremote

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** UI state is confined to the main thread; SSH operations are serialized off it. */
internal class RemoteState(context: Context) {
    private val store = HostStore(context.getSharedPreferences("ssh-host", Context.MODE_PRIVATE))
    private var profiles by mutableStateOf(store.load())
    private val lock = Mutex()
    private val directActions = Mutex()
    private var clientRevision: Int? = null
    private var client: SshClient? = null
    private var identity: SshIdentity? = null
    private var blocked = false
    private val refresh = RemotePollRequests()

    val hosts: List<SavedHost> get() = profiles.hosts
    val activeHost: SavedHost? get() = profiles.active
    val selected: PaneRef? get() = activeHost?.pane
    var revision by mutableIntStateOf(0)
        private set
    var publicKey by mutableStateOf<String?>(null)
        private set
    var keyError by mutableStateOf<String?>(null)
        private set
    var panes by mutableStateOf(emptyList<Pane>())
        private set
    var preview by mutableStateOf<FocusedPaneSnapshot?>(null)
        private set
    var windowPreviewKey by mutableStateOf<String?>(null)
        private set
    var windowPreview by mutableStateOf<WindowPreview?>(null)
        private set
    private var windowSnapshotKey: String? = null
    var status by mutableStateOf("Not connected")
        private set
    var actionNote by mutableStateOf<String?>(null)
        private set
    var online by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var directConnection by mutableStateOf(DirectConnection())
        private set

    private fun markOffline() {
        if (online) {
            directConnection.invalidate()
            directConnection = DirectConnection()
        }
        online = false
    }

    fun saveHost(id: String?, newHost: SshHost) {
        if (!busy) changeConnection(profiles.save(id, newHost))
    }

    fun switchHost(id: String) {
        if (busy) return
        val next = profiles.activate(id)
        if (next.activeId != profiles.activeId) changeConnection(next)
    }

    fun removeHost(id: String) {
        if (busy) return
        val next = profiles.remove(id)
        if (next.activeId != profiles.activeId) changeConnection(next) else saveProfiles(next)
    }

    private fun changeConnection(next: HostProfiles) {
        saveProfiles(next)
        revision++
        blocked = false
        markOffline()
        panes = emptyList()
        preview = null
        windowPreviewKey = null
        windowPreview = null
        windowSnapshotKey = null
        actionNote = null
        status = if (next.active == null) "Not connected" else "Connecting…"
        refresh.wake()
    }

    fun setWindowPreview(version: Int, key: String?) {
        if (version != revision || busy || key == windowPreviewKey) return
        if (key != null && (selected != null || (key != windowSnapshotKey && panes.none { it.ref.windowKey == key }))) return
        if (key != null && key != windowSnapshotKey) {
            windowPreview = null
            windowSnapshotKey = key
        }
        // Don't poll when away from the window, but keep its last snapshot for an immediate return.
        windowPreviewKey = key
        refresh.wake()
    }

    fun choose(version: Int, pane: PaneRef?): Boolean {
        if (version != revision || busy) return false
        if (pane != null && (!online || panes.none { it.ref == pane })) return false
        setWindowPreview(version, null)
        select(pane)
        return true
    }

    private fun select(pane: PaneRef?) {
        if (selected == pane) return
        saveProfiles(profiles.select(pane))
        preview = null
        actionNote = null
        refresh.wake()
    }

    private fun saveProfiles(next: HostProfiles) {
        if (profiles == next) return
        store.save(next)
        profiles = next
    }

    suspend fun runForeground() {
        status = if (activeHost == null) "Not connected" else "Connecting…"
        blocked = false
        try {
            keyError = null
            val key = identity ?: try {
                withContext(Dispatchers.IO) { DeviceIdentity.loadOrCreate() }.also { identity = it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                keyError = "Could not open the phone's SSH key in Android Keystore."
                status = "SSH key unavailable"
                return
            }
            publicKey = key.authorizedKey
            var backoff = 2_000L
            var lastRevision = revision
            var handled = refresh.latest
            var followUp: PaneEchoTarget? = null
            while (currentCoroutineContext().isActive) {
                val host = activeHost?.ssh
                val version = revision
                if (version != lastRevision) {
                    backoff = 2_000L
                    if (host == null) closeClient()
                    lastRevision = version
                }
                if (host == null || blocked) {
                    delay(350)
                    continue
                }
                val wanted = selected
                val wantedWindow = windowPreviewKey
                val request = refresh.latest
                val fresh = request != handled
                val echo = if (fresh) request.echo else followUp
                handled = request
                followUp = null
                var wait = 2_000L
                try {
                    if (echo != null && echo.revision == version && echo.pane == wanted && online) {
                        // Input is already acknowledged. Read just this pane, not every session.
                        val output = remote(host, key, version) { tmux -> captureFocused(tmux, echo.pane) }
                        if (refresh.latest == request && revision == version && selected == echo.pane) {
                            if (output == null) {
                                // Let the full poll reconcile a disappearing pane with the listing.
                                wait = 0
                            } else {
                                preview = output
                                if (fresh) {
                                    // tmux can acknowledge a key before the shell or TUI draws it.
                                    followUp = echo
                                    wait = 150
                                }
                            }
                        }
                    } else {
                        pollFull(host, key, version, wanted, wantedWindow)
                    }
                    backoff = 2_000L
                } catch (e: IOException) {
                    if (revision == version) {
                        markOffline()
                        status = when (e) {
                            is SshDisconnected -> "Reconnecting…"
                            is LoginRejected, is HostKeyRejected, is NoCompatibleHostKey -> {
                                blocked = true
                                e.message.orEmpty()
                            }
                            else -> e.message ?: "Unable to read tmux."
                        }
                        if (e is SshDisconnected) {
                            wait = backoff
                            backoff = (backoff * 2).coerceAtMost(12_000)
                        }
                    }
                }
                refresh.waitForNext(request, wait)
            }
        } finally {
            markOffline()
            withContext(NonCancellable) { closeClient() }
        }
    }

    private suspend fun pollFull(host: SshHost, key: SshIdentity, version: Int, wanted: PaneRef?, wantedWindow: String?) {
        val (listing, output, window) = remote(host, key, version) { tmux ->
            val listing = tmux.listPanes()
            val output = if (wanted != null && listing.any { it.ref == wanted }) captureFocused(tmux, wanted) else null
            val window = wantedWindow?.let { target ->
                try {
                    loadWindowPreview(target, listing) { pane ->
                        parseTerminalSnapshot(tmux.capture(pane, styled = true, visibleOnly = true))
                    }
                } catch (_: TmuxError) {
                    WindowPreview.Unavailable("Could not read every pane. Use the layout to open a pane.")
                }
            }
            Triple(listing, output, window)
        }
        if (revision != version) return
        panes = listing
        if (wantedWindow != null && windowPreviewKey == wantedWindow) windowPreview = window
        if (selected == wanted && wanted != null) {
            if (output == null) {
                select(null)
                actionNote = "That pane is no longer available. Choose another pane."
            } else preview = output
        }
        online = true
        status = if (listing.isEmpty()) "Connected · No tmux sessions" else "Connected"
    }

    private fun captureFocused(tmux: Tmux, pane: PaneRef): FocusedPaneSnapshot? = try {
        tmux.captureFocused(pane)
    } catch (_: PaneGone) { null }

    suspend fun createSession(version: Int, label: String): CommandFeedback {
        val host = activeHost?.ssh ?: return CommandFeedback("No host selected.", failed = true)
        val key = identity ?: return CommandFeedback("SSH key unavailable.", failed = true)
        if (version != revision || !online || busy || selected != null || windowPreviewKey != null) {
            return CommandFeedback("Connect to the host before creating a session.", failed = true)
        }
        busy = true
        actionNote = null
        return try {
            val created = remote(host, key, version) { tmux -> tmux.newSession(label) }
            CommandFeedback(if (created.isBlank()) "Session created." else "Created session $created.")
        } catch (_: SshDisconnected) {
            markOffline()
            status = "Reconnecting…"
            CommandFeedback("Creation not confirmed. Check the session list before trying again.", failed = true)
        } catch (e: IOException) {
            CommandFeedback(e.message ?: "Could not create a session.", failed = true)
        } catch (e: IllegalArgumentException) {
            CommandFeedback(e.message ?: "Invalid session name.", failed = true)
        } finally {
            refresh.wake()
            busy = false
        }
    }

    suspend fun runWindowCommand(version: Int, pane: PaneRef, command: WindowCommand): CommandFeedback {
        val host = activeHost?.ssh ?: return CommandFeedback("No host selected.", failed = true)
        val key = identity ?: return CommandFeedback("SSH key unavailable.", failed = true)
        if (version != revision || !online || busy || selected != null || windowPreviewKey != null || panes.none { it.ref == pane }) {
            return CommandFeedback("That target is not available. Check the connection and pick a pane.", failed = true)
        }
        val hasDestination = when (command) {
            is WindowCommand.MovePane -> panes.any { it.ref == command.destination }
            is WindowCommand.MoveWindow -> windowMoveTargets(panes, pane).any { it.ref.sessionKey == command.destination.sessionKey }
            else -> true
        }
        if (!hasDestination) return CommandFeedback("That destination changed. Choose it again from the current list.", failed = true)
        busy = true
        val feedback = try {
            val text = remote(host, key, version) { tmux -> tmux.manageWindow(pane, command) }
                .ifBlank { "Command completed." }
            val limit = 12_000
            val visible = parseTerminalSnapshot(text.take(limit)).joinToString("\n") { it.text }
            CommandFeedback(visible + if (text.length > limit) "\n… Output truncated." else "")
        } catch (e: SshDisconnected) {
            markOffline()
            status = "Reconnecting…"
            CommandFeedback("Command not confirmed. Check the window before trying again. Nothing will be resent automatically.", failed = true)
        } catch (e: IOException) {
            CommandFeedback(e.message ?: "Command failed.", failed = true)
        } catch (e: IllegalArgumentException) {
            CommandFeedback(e.message ?: "Invalid command.", failed = true)
        } finally {
            refresh.wake()
            busy = false
        }
        return feedback
    }

    suspend fun readDirectory(version: Int, pane: PaneRef, target: DirectoryTarget): DirectoryListing {
        val host = activeHost?.ssh ?: throw SshDisconnected()
        val key = identity ?: throw SshDisconnected()
        if (!online || version != revision || selected != pane) throw SshDisconnected()
        val listing = withTimeoutOrNull(15_000) {
            withClient(host, key, version) { ssh ->
                runInterruptible {
                    val path = when (target) {
                        DirectoryTarget.Pane -> Tmux(ssh::execute).currentDirectory(pane)
                            ?: throw IOException("tmux couldn't report the pane directory. Try Home instead.")
                        DirectoryTarget.Home -> null
                        is DirectoryTarget.Path -> target.value
                    }
                    ssh.listDirectory(path)
                }
            }
        } ?: throw IOException("Directory listing timed out. Try again.")
        if (version != revision || selected != pane) throw PaneGone()
        return listing
    }

    suspend fun split(version: Int, pane: PaneRef, sideBySide: Boolean) =
        mutate(version, pane, "Pane split.") { it.split(pane, sideBySide) }

    suspend fun send(version: Int, pane: PaneRef, text: String, appendEnter: Boolean) =
        mutate(version, pane, null, echoInput = true) { it.send(pane, text, appendEnter) }

    suspend fun press(version: Int, pane: PaneRef, key: PaneKey, modifier: PaneModifier? = null): Boolean {
        val label = modifier?.let { "${it.label}+${key.label}" } ?: key.label
        return mutate(version, pane, "$label sent.", echoInput = true) { it.press(pane, key, modifier) }
    }

    suspend fun runKeyMacro(version: Int, pane: PaneRef, macro: PaneKeyMacro) =
        mutate(version, pane, "Key macro sent.", echoInput = true) { it.runKeyMacro(pane, macro) }

    suspend fun sendDirect(version: Int, pane: PaneRef, connection: DirectConnection, steps: List<MacroStep>) =
        directActions.withLock {
            mutate(version, pane, null, echoInput = true, direct = connection) { it.sendInputSteps(pane, steps) }
        }

    suspend fun clickPane(version: Int, pane: PaneRef, connection: DirectConnection, click: PaneMouseCell) =
        directActions.withLock {
            mutate(version, pane, null, echoInput = true, direct = connection) { it.click(pane, click) }
        }

    suspend fun scrollPane(version: Int, pane: PaneRef, connection: DirectConnection, cell: PaneMouseCell, steps: Int) =
        directActions.withLock {
            if (preview?.sgrMouse != true) return@withLock false
            mutate(version, pane, null, echoInput = true, direct = connection) { it.wheel(pane, cell, steps) }
        }

    private suspend fun mutate(
        version: Int, pane: PaneRef, success: String?, echoInput: Boolean = false,
        direct: DirectConnection? = null, operation: (Tmux) -> Unit,
    ): Boolean {
        val host = activeHost?.ssh ?: return false
        val key = identity ?: return false
        // A callback rendered for a previous host must never run against the new one.
        if (version != revision || pane != selected || !online || busy || preview == null || direct?.valid == false) return false
        busy = true
        actionNote = null
        try {
            if (direct == null) remote(host, key, version, operation)
            else withClient(host, key, version) { ssh ->
                if (!direct.valid) throw SshDisconnected()
                operation(Tmux(ssh::executeConnected))
            }
            actionNote = success
            refresh.wake(if (echoInput) PaneEchoTarget(version, pane) else null)
            return true
        } catch (e: IOException) {
            actionNote = when (e) {
                is SshDisconnected -> {
                    markOffline()
                    status = "Reconnecting…"
                    "Action not confirmed. Check the pane before retrying. Nothing will be resent automatically."
                }
                else -> e.message ?: "Action failed."
            }
        } catch (e: IllegalArgumentException) {
            actionNote = e.message
        } finally {
            busy = false
        }
        return false
    }

    private suspend fun <T> remote(host: SshHost, key: SshIdentity, version: Int, call: (Tmux) -> T): T =
        withClient(host, key, version) { ssh -> call(Tmux(ssh::execute)) }

    private suspend fun <T> withClient(host: SshHost, key: SshIdentity, version: Int, call: suspend (SshClient) -> T): T =
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (clientRevision != version || client == null) {
                    client?.close()
                    client = SshClient(host, key)
                    clientRevision = version
                }
                call(client!!)
            }
        }

    private suspend fun closeClient() = withContext(Dispatchers.IO) {
        lock.withLock {
            client?.close()
            client = null
            clientRevision = null
        }
    }
}
