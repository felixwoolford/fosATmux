package dev.tmuxremote

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

internal enum class PaneRefreshBackend { DETACHED, CONTROL }

/** UI state is confined to the main thread; SSH operations are serialized off it. */
internal class RemoteState(context: Context) {
    private val store = HostStore(context.getSharedPreferences("ssh-host", Context.MODE_PRIVATE))
    private val livePreferences = context.getSharedPreferences("pane-events", Context.MODE_PRIVATE)
    private var liveHosts by mutableStateOf(livePreferences.getStringSet("enabled-hosts", emptySet()).orEmpty().toSet())
    private var controlHosts by mutableStateOf(livePreferences.getStringSet("control-fallback-hosts", emptySet()).orEmpty().toSet())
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
    val liveRefreshEnabled get() = activeHost?.id in liveHosts
    val controlFallbackEnabled get() = activeHost?.id in controlHosts
    val liveRefreshBackend get() = watching?.takeIf { it.first.revision == revision && it.first.pane == selected }?.second
    private var watching by mutableStateOf<Pair<PaneEchoTarget, PaneRefreshBackend>?>(null)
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
    var lastSentDraft by mutableStateOf<SentPaneDraft?>(null)
        private set
    var online by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var directConnection by mutableStateOf(DirectConnection())
        private set

    private fun markOffline() {
        lastSentDraft = null
        if (online) {
            directConnection.invalidate()
            directConnection = DirectConnection()
        }
        online = false
    }

    fun saveHost(id: String?, newHost: SshHost) {
        if (busy) return
        val next = profiles.save(id, newHost)
        if (id != null && hosts.firstOrNull { it.id == id }?.ssh != newHost) forgetLiveRefresh(id)
        changeConnection(next)
    }

    fun switchHost(id: String) {
        if (busy) return
        val next = profiles.activate(id)
        if (next.activeId != profiles.activeId) changeConnection(next)
    }

    fun removeHost(id: String) {
        if (busy) return
        val next = profiles.remove(id)
        forgetLiveRefresh(id)
        if (next.activeId != profiles.activeId) changeConnection(next) else saveProfiles(next)
    }

    fun setLiveRefresh(enabled: Boolean) {
        val id = activeHost?.id ?: return
        saveLiveHosts(if (enabled) liveHosts + id else liveHosts - id)
    }

    fun setControlFallback(enabled: Boolean) {
        val id = activeHost?.id ?: return
        saveControlHosts(if (enabled) controlHosts + id else controlHosts - id)
    }

    private fun forgetLiveRefresh(id: String) {
        saveLiveHosts(liveHosts - id)
        saveControlHosts(controlHosts - id)
    }

    private fun saveControlHosts(ids: Set<String>) {
        if (ids == controlHosts) return
        controlHosts = ids
        livePreferences.edit().putStringSet("control-fallback-hosts", ids).apply()
    }

    private fun saveLiveHosts(ids: Set<String>) {
        if (ids == liveHosts) return
        liveHosts = ids
        livePreferences.edit().putStringSet("enabled-hosts", ids).apply()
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
        lastSentDraft = null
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

    suspend fun runForeground() = coroutineScope {
        status = if (activeHost == null) "Not connected" else "Connecting…"
        blocked = false
        val watcher = launch { watchFocusedPane() }
        try {
            keyError = null
            val key = identity ?: try {
                withContext(Dispatchers.IO) { DeviceIdentity.loadOrCreate() }.also { identity = it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                keyError = "Could not open the phone's SSH key in Android Keystore."
                status = "SSH key unavailable"
                return@coroutineScope
            }
            publicKey = key.authorizedKey
            var backoff = 2_000L
            var lastRevision = revision
            var lastTarget: PaneEchoTarget? = null
            var handled = refresh.latest.sequence
            val cadence = RemotePollCadence()
            while (currentCoroutineContext().isActive) {
                val host = activeHost?.ssh
                val version = revision
                if (version != lastRevision) {
                    backoff = 2_000L
                    if (host == null) closeClient()
                    cadence.reset()
                    lastRevision = version
                }
                if (host == null || blocked) {
                    delay(350)
                    continue
                }
                val wanted = selected
                val target = wanted?.let { PaneEchoTarget(version, it) }
                if (target != lastTarget) cadence.reset()
                lastTarget = target
                val request = refresh.latest
                val fresh = request.sequence != handled
                handled = request.sequence
                val echo = fresh && target != null && request.echo == target && online
                val events = request.events?.takeIf { it.subscription.target == target }
                val now = SystemClock.elapsedRealtime()
                val plan = cadence.next(now, wanted != null, events != null, events?.dirty == true,
                    forceList = !online || (fresh && request.echo == null), echo = echo)
                if (!plan.list && !plan.capture) {
                    refresh.waitForNext(request, plan.waitMs)
                    continue
                }
                var retry = FULL_POLL_MS
                try {
                    if (plan.capture) {
                        // Consume before the snapshot. Output produced during the read wakes us again.
                        events?.let { refresh.consume(it.subscription) }
                        cadence.startingCapture(now, echo)
                    }
                    if (plan.list) {
                        pollFull(host, key, version, wanted, windowPreviewKey, plan.capture)
                        cadence.didList(SystemClock.elapsedRealtime())
                    } else if (wanted != null) {
                        val output = remote(host, key, version) { tmux -> captureFocused(tmux, wanted) }
                        if (revision == version && selected == wanted) {
                            if (output == null) cadence.requireFull() else preview = output
                        }
                    }
                    // tmux can acknowledge a key before the shell or TUI draws it.
                    if (echo && revision == version && selected == wanted && preview != null) {
                        cadence.inputCaptured(SystemClock.elapsedRealtime())
                    }
                    backoff = FULL_POLL_MS
                    continue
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
                            retry = backoff
                            backoff = (backoff * 2).coerceAtMost(12_000)
                        }
                    }
                }
                refresh.waitForNext(refresh.latest.takeIf { it.sequence == request.sequence } ?: request, retry)
            }
        } finally {
            markOffline()
            withContext(NonCancellable) {
                watcher.cancelAndJoin()
                closeClient()
            }
        }
    }

    private data class Watch(val target: PaneEchoTarget, val connection: DirectConnection, val allowControl: Boolean)

    private suspend fun watchFocusedPane() {
        snapshotFlow {
            val wanted = selected
            if (wanted != null && online && liveRefreshEnabled && preview != null) {
                Watch(PaneEchoTarget(revision, wanted), directConnection, controlFallbackEnabled)
            } else null
        }.collectLatest { watch ->
            if (watch == null) return@collectLatest
            while (currentCoroutineContext().isActive) {
                try {
                    try {
                        watchPane(watch, PaneRefreshBackend.DETACHED)
                    } catch (_: PaneWaitUnsupported) {
                        // A transient failure on a capable host must never turn into an attachment.
                        if (watch.allowControl) watchPane(watch, PaneRefreshBackend.CONTROL)
                        else return@collectLatest // Poll until the target, connection, or preference changes.
                    }
                } catch (_: IOException) {
                    // The side channel is optional; ordinary SSH polling and input still work.
                }
                delay(30_000) // Don't continuously retry on a failing host.
            }
        }
    }

    private suspend fun watchPane(watch: Watch, backend: PaneRefreshBackend) {
        val target = watch.target
        val subscription = PaneEventSubscription(target)
        val peers = if (backend == PaneRefreshBackend.CONTROL) {
            panes.mapNotNull { it.ref.takeIf { it.sessionKey == target.pane.sessionKey }?.pane }.toSet()
        } else emptySet()
        try {
            withContext(Dispatchers.IO) {
                val channel = lock.withLock {
                    if (!watch.connection.valid || clientRevision != target.revision) throw SshDisconnected()
                    client?.paneEventChannel(target.pane) ?: throw SshDisconnected()
                }
                channel.use {
                    val awaitChange: () -> Unit = withTimeoutOrNull(5_000) {
                        runInterruptible {
                            when (backend) {
                                PaneRefreshBackend.DETACHED -> channel.startDetached().also { it.awaitReady() }::awaitChange
                                PaneRefreshBackend.CONTROL -> channel.start().also { it.subscribe(peers) }::awaitChange
                            }
                        }
                    } ?: return@use
                    refresh.subscribed(subscription)
                    withContext(Dispatchers.Main.immediate) { watching = target to backend }
                    while (isActive) {
                        runInterruptible { awaitChange() }
                        refresh.changed(subscription)
                    }
                }
            }
        } finally {
            refresh.unsubscribed(subscription)
            watching = null
        }
    }

    private suspend fun pollFull(
        host: SshHost, key: SshIdentity, version: Int, wanted: PaneRef?, wantedWindow: String?, capture: Boolean,
    ) {
        val oldGeometry = panes.firstOrNull { it.ref == wanted }?.geometry
        val (listing, output, window) = remote(host, key, version) { tmux ->
            val listing = tmux.listPanes()
            val focused = listing.firstOrNull { it.ref == wanted }
            val output = focused?.takeIf { capture || it.geometry != oldGeometry }?.let { captureFocused(tmux, it.ref) }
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
        lastSentDraft?.let { draft ->
            if (listing.none { it.ref == draft.pane && it.program == draft.program }) lastSentDraft = null
        }
        if (wantedWindow != null && windowPreviewKey == wantedWindow) windowPreview = window
        if (selected == wanted && wanted != null) {
            if (listing.none { it.ref == wanted } || (capture && output == null)) {
                select(null)
                actionNote = "That pane is no longer available. Choose another pane."
            } else if (output != null) preview = output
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

    suspend fun sendDraft(version: Int, pane: PaneRef, text: String, groupedProgram: String? = null): Boolean {
        val connection = directConnection
        var dispatch: DraftDispatch? = null
        val sent = mutate(version, pane, null, echoInput = true) { dispatch = it.sendDraft(pane, text, groupedProgram) }
        if (sent && version == revision && pane == selected && online && connection === directConnection) {
            lastSentDraft = dispatch?.program?.let { SentPaneDraft(pane, it, text) }
            if (dispatch?.typedWithoutUndo == true) {
                actionNote = "Bracketed paste unavailable. Sent as typing; Undo is unavailable for this send."
            }
        }
        return sent
    }

    suspend fun withdrawDraft(version: Int, draft: SentPaneDraft, key: PaneUndoKey): Boolean {
        if (version != revision || selected != draft.pane || busy || !online || lastSentDraft !== draft) return false
        return mutate(version, draft.pane, "Draft restored. Undo sent; check the pane.", echoInput = true,
            direct = directConnection) { it.withdrawDraft(draft.pane, draft.program, key) }
            .also { if (!it) actionNote = "Draft restored locally. ${actionNote ?: "Undo was not sent."}" }
    }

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
        lastSentDraft = null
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
