package dev.tmuxremote

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** UI state is confined to the main thread; SSH operations are serialized off it. */
internal class RemoteState(context: Context) {
    private val prefs = context.getSharedPreferences("ssh-host", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private var clientHost: SshHost? = null
    private var client: SshClient? = null
    private var identity: SshIdentity? = null
    private var blocked = false
    private var revision = 0

    var host by mutableStateOf(loadHost())
        private set
    var publicKey by mutableStateOf<String?>(null)
        private set
    var keyError by mutableStateOf<String?>(null)
        private set
    var panes by mutableStateOf(emptyList<Pane>())
        private set
    var selected by mutableStateOf(if (host == null) null else loadPane())
        private set
    var preview by mutableStateOf<String?>(null)
        private set
    var status by mutableStateOf("Not connected")
        private set
    var actionNote by mutableStateOf<String?>(null)
        private set
    var online by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set

    fun saveHost(newHost: SshHost) {
        if (host != newHost) {
            choose(null)
            panes = emptyList()
        }
        host = newHost
        prefs.edit().putString("address", newHost.address).putInt("port", newHost.port)
            .putString("user", newHost.user).putString("fingerprint", newHost.fingerprint).apply()
        revision++
        blocked = false
        online = false
        status = "Connecting…"
    }

    fun choose(pane: PaneRef?) {
        if (selected == pane) return
        selected = pane
        preview = null
        actionNote = null
        prefs.edit().putString("pane", pane?.savedValue()).apply()
    }

    suspend fun runForeground() {
        status = if (host == null) "Not connected" else "Connecting…"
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
            while (currentCoroutineContext().isActive) {
                val host = host
                if (host == null || blocked) {
                    delay(350)
                    continue
                }
                val version = revision
                if (version != lastRevision) backoff = 2_000L
                lastRevision = version
                val wanted = selected
                var wait = 2_000L
                try {
                    val (listing, output) = remote(host, key) { tmux ->
                        val listing = tmux.listPanes()
                        val output = if (wanted != null && listing.any { it.ref == wanted }) {
                            try { tmux.capture(wanted) } catch (_: PaneGone) { null }
                        } else null
                        listing to output
                    }
                    if (revision == version) {
                        panes = listing
                        if (selected == wanted && wanted != null) {
                            if (output == null) {
                                choose(null)
                                actionNote = "That pane is no longer available. Choose another pane."
                            } else preview = output
                        }
                        online = true
                        status = if (listing.isEmpty()) "Connected · No tmux sessions" else "Connected"
                    }
                    backoff = 2_000L
                } catch (e: IOException) {
                    if (revision == version) {
                        online = false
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
                // An edited host or new selection should not have to wait for the old backoff.
                var elapsed = 0L
                while (elapsed < wait && revision == version && selected == wanted) {
                    delay(250)
                    elapsed += 250
                }
            }
        } finally {
            online = false
            withContext(NonCancellable + Dispatchers.IO) {
                lock.withLock {
                    client?.close()
                    client = null
                    clientHost = null
                }
            }
        }
    }

    suspend fun split(sideBySide: Boolean) = mutate("Pane split.") { tmux, pane -> tmux.split(pane, sideBySide) }
    suspend fun send(text: String): Boolean = mutate("Input sent.") { tmux, pane -> tmux.send(pane, text) }

    private suspend fun mutate(success: String, operation: (Tmux, PaneRef) -> Unit): Boolean {
        val host = host ?: return false
        val pane = selected ?: return false
        val key = identity ?: return false
        if (!online || busy) return false
        busy = true
        actionNote = null
        try {
            remote(host, key) { operation(it, pane) }
            actionNote = success
            return true
        } catch (e: IOException) {
            actionNote = when (e) {
                is SshDisconnected -> {
                    online = false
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

    private suspend fun <T> remote(host: SshHost, key: SshIdentity, call: (Tmux) -> T): T =
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (clientHost != host || client == null) {
                    client?.close()
                    client = SshClient(host, key)
                    clientHost = host
                }
                call(Tmux(client!!::execute))
            }
        }

    private fun loadHost(): SshHost? = runCatching {
        SshHost(prefs.getString("address", "").orEmpty(), prefs.getInt("port", 22),
            prefs.getString("user", "").orEmpty(), prefs.getString("fingerprint", "").orEmpty())
    }.getOrNull()

    private fun loadPane(): PaneRef? = runCatching {
        val fields = prefs.getString("pane", "").orEmpty().split(' ')
        if (fields.size == 4) PaneRef(fields[0], fields[1], fields[2], fields[3]) else null
    }.getOrNull()
}
