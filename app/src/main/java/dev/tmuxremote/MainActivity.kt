package dev.tmuxremote

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.BLACK),
        )
        val remote = RemoteState(applicationContext)
        val sessionBrowser = SessionBrowserState(applicationContext)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { remote.runForeground() }
        }
        setContent {
            TmuxRemoteTheme {
                RemoteScreen(remote, sessionBrowser) { key ->
                    val label = getString(R.string.ssh_public_key_clipboard_label, getString(R.string.app_name))
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, key))
                }
            }
        }
    }
}

@Composable
private fun RemoteScreen(remote: RemoteState, sessionBrowser: SessionBrowserState, copy: (String) -> Unit) {
    var managing by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var removingId by rememberSaveable { mutableStateOf<String?>(null) }
    val active = remote.activeHost
    val editing = remote.hosts.firstOrNull { it.id == editingId }
    val canCancelForm = active != null && (adding || editing != null)
    val configuring = canCancelForm || active == null
    val browsing = !configuring && !managing
    val revision = remote.revision
    var windowKey by key(active?.id, revision) { rememberSaveable { mutableStateOf<String?>(null) } }
    var layoutOpen by key(active?.id, revision) { rememberSaveable { mutableStateOf(false) } }
    val browserState = key(active?.id, revision) { rememberSaveableStateHolder() }
    var paneOrigin by key(active?.id, revision) { rememberSaveable { mutableStateOf<String?>(null) } }
    val (windowX, windowY) = key(active?.id, revision, windowKey) { rememberScrollState() to rememberScrollState() }
    val selected = remote.selected
    val previewKey = remote.windowPreviewKey
    val targetWindow = windowKey
    val showLayout = layoutOpen && targetWindow != null
    fun cancelForm() {
        adding = false
        editingId = null
    }
    fun leavePane(pane: PaneRef, returnToOrigin: Boolean = true) {
        val origin = paneOrigin?.takeIf { returnToOrigin && it == pane.windowKey }
        if (!remote.choose(revision, null)) return
        windowKey = pane.windowKey
        layoutOpen = true
        paneOrigin = null
        if (origin != null) remote.setWindowPreview(revision, origin)
    }
    fun focusPane(pane: PaneRef, origin: String? = null) {
        if (remote.choose(revision, pane)) paneOrigin = origin
    }
    BackHandler(enabled = !remote.busy && (canCancelForm ||
        (!configuring && (managing || selected != null || previewKey != null || showLayout)))) {
        when {
            canCancelForm -> cancelForm()
            managing -> managing = false
            selected != null -> leavePane(selected)
            previewKey != null -> remote.setWindowPreview(revision, null)
            else -> layoutOpen = false
        }
    }

    Scaffold { padding ->
        val edgePadded = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
        val screen = edgePadded.imePadding()
        if (browsing) {
            if (selected != null) {
                key(active?.id, revision, selected) {
                    PaneScreen(edgePadded, remote, revision, selected,
                        onSplit = { leavePane(selected, returnToOrigin = false) }, onHosts = { managing = true })
                }
                return@Scaffold
            }
            if (previewKey != null) {
                key(active?.id, revision, previewKey) {
                    val first = remote.panes.firstOrNull { it.ref.windowKey == previewKey }
                    WindowPreviewScreen(screen, first?.let { "${it.sessionName} / ${it.windowName}" } ?: "Window",
                        remote.windowPreview, remote.online, remote.status, windowX, windowY,
                        onLayout = { remote.setWindowPreview(revision, null) }, onFocus = { focusPane(it, previewKey) })
                }
                return@Scaffold
            }
        }

        Column(screen.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (browsing) active?.label.orEmpty() else stringResource(R.string.app_name), Modifier.weight(1f),
                    style = if (browsing) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleLarge,
                    color = if (browsing) tmuxGreen else MaterialTheme.colorScheme.onBackground,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (browsing) {
                    TextButton(onClick = { managing = true }, enabled = !remote.busy) { Text("Hosts") }
                }
            }

            when {
                configuring -> key(editing?.id) {
                    HostForm(editing?.ssh, remote.publicKey, remote.keyError, copy,
                        canCancel = canCancelForm,
                        onSave = {
                            remote.saveHost(editing?.id, it)
                            cancelForm()
                            managing = false
                        },
                        onCancel = ::cancelForm)
                }
                managing -> HostList(Modifier.weight(1f), remote.hosts, active?.id,
                    onAdd = { adding = true },
                    onConnect = {
                        remote.switchHost(it)
                        managing = false
                    },
                    onEdit = { editingId = it }, onRemove = { removingId = it }, onDone = { managing = false })
                else -> {
                    if (!remote.online) Text(remote.status, style = MaterialTheme.typography.bodySmall)
                    remote.actionNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    val canOpenLayout = targetWindow != null || (remote.online && remote.panes.isNotEmpty())
                    BrowserTabs(showLayout, canOpenLayout, busy = remote.busy, onSessions = { layoutOpen = false }, onLayout = {
                        if (remote.revision == revision && !remote.busy) {
                            if (windowKey == null && remote.online) {
                                sessionBrowser.recentWindow(remote.panes, active.id)?.let { pane ->
                                    windowKey = pane.windowKey
                                    sessionBrowser.markOpened(active.id, pane.sessionKey)
                                }
                            }
                            layoutOpen = windowKey != null
                        }
                    })
                    if (showLayout) {
                        browserState.SaveableStateProvider("layout") {
                            WindowOverview(targetWindow, windowTabs(remote.panes, targetWindow),
                                remote.panes.filter { it.ref.windowKey == targetWindow }, remote.panes, remote.online, remote.busy,
                                onFocus = { focusPane(it) },
                                onSelectWindow = { if (!remote.busy) windowKey = it },
                                onViewWindow = { remote.setWindowPreview(revision, targetWindow) },
                                onRunCommand = { pane, command ->
                                    val feedback = remote.runWindowCommand(revision, pane, command)
                                    if (!feedback.failed && remote.revision == revision) {
                                        when (command) {
                                            is WindowCommand.MovePane -> {
                                                sessionBrowser.markOpened(active.id, command.destination.sessionKey)
                                                windowKey = command.destination.windowKey
                                            }
                                            is WindowCommand.MoveWindow -> {
                                                sessionBrowser.markOpened(active.id, command.destination.sessionKey)
                                                windowKey = "${command.destination.sessionKey} ${pane.window}"
                                            }
                                            else -> Unit
                                        }
                                    }
                                    feedback
                                })
                        }
                    } else {
                        browserState.SaveableStateProvider("sessions") {
                            SessionBrowser(sessionBrowser, active, remote.panes, remote.online, remote.busy,
                                onSelect = {
                                    if (!remote.busy) {
                                        windowKey = it
                                        layoutOpen = true
                                    }
                                }, onCreateSession = { remote.createSession(revision, it) })
                        }
                    }
                }
            }
        }
    }
    remote.hosts.firstOrNull { it.id == removingId }?.let { removing ->
        AlertDialog(onDismissRequest = { removingId = null }, title = { Text("Remove saved host?") },
            text = { Text("Remove ${removing.label} from this device? This does not revoke its SSH key on the server.") },
            confirmButton = {
                TextButton(onClick = {
                    remote.removeHost(removing.id)
                    removingId = null
                }) { Text("Remove") }
            }, dismissButton = { TextButton(onClick = { removingId = null }) { Text("Cancel") } })
    }
}

@Composable
private fun BrowserTabs(layoutOpen: Boolean, canOpenLayout: Boolean, busy: Boolean, onSessions: () -> Unit, onLayout: () -> Unit) {
    SecondaryTabRow(selectedTabIndex = if (layoutOpen) 1 else 0, containerColor = MaterialTheme.colorScheme.background) {
        Tab(selected = !layoutOpen, onClick = onSessions, enabled = !busy, modifier = Modifier.height(40.dp), text = { Text("Sessions") })
        Tab(selected = layoutOpen, onClick = onLayout, enabled = !busy && canOpenLayout,
            modifier = Modifier.height(40.dp), text = { Text("Windows") })
    }
}

@Composable
private fun HostList(
    modifier: Modifier, hosts: List<SavedHost>, activeId: String?, onAdd: () -> Unit,
    onConnect: (String) -> Unit, onEdit: (String) -> Unit, onRemove: (String) -> Unit, onDone: () -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onAdd) { Text("Add host") }
            TextButton(onClick = onDone) { Text("Done") }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(hosts, key = { it.id }) { host ->
                val active = host.id == activeId
                Text(host.label, style = MaterialTheme.typography.titleSmall)
                if (active) Text("Active host", style = MaterialTheme.typography.bodySmall)
                Row {
                    OutlinedButton(onClick = { onConnect(host.id) }) { Text(if (active) "Open" else "Connect") }
                    TextButton(onClick = { onEdit(host.id) }) { Text("Edit") }
                    TextButton(onClick = { onRemove(host.id) }) { Text("Remove") }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun HostForm(
    initial: SshHost?, publicKey: String?, keyError: String?, copy: (String) -> Unit,
    canCancel: Boolean, onSave: (SshHost) -> Unit, onCancel: () -> Unit,
) {
    var address by rememberSaveable { mutableStateOf(initial?.address.orEmpty()) }
    var port by rememberSaveable { mutableStateOf(initial?.port?.toString() ?: "22") }
    var user by rememberSaveable { mutableStateOf(initial?.user.orEmpty()) }
    var fingerprint by rememberSaveable { mutableStateOf(initial?.fingerprint.orEmpty()) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Add this phone's public key to ~/.ssh/authorized_keys for the user that owns the tmux sessions.")
        when {
            publicKey != null -> {
                SelectionContainer { Text(publicKey, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                OutlinedButton(onClick = { copy(publicKey) }) { Text("Copy public key") }
            }
            keyError != null -> Text(keyError, color = MaterialTheme.colorScheme.error)
            else -> Text("Preparing phone SSH key…")
        }
        OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Tailnet host name or IP") })
        OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("SSH user") })
        OutlinedTextField(port, { port = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("SSH port") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        OutlinedTextField(fingerprint, { fingerprint = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Host key SHA256 fingerprint") })
        Text("Get the ECDSA fingerprint from the host via a trusted connection:\nssh-keygen -lf /etc/ssh/ssh_host_ecdsa_key.pub -E sha256",
            style = MaterialTheme.typography.bodySmall)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                try {
                    onSave(SshHost(address.trim(), port.trim().toIntOrNull() ?: 0, user.trim(), fingerprint.trim()))
                } catch (e: IllegalArgumentException) {
                    error = e.message
                }
            }, enabled = publicKey != null) { Text("Save and connect") }
            if (canCancel) TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}
