package dev.tmuxremote

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val remote = RemoteState(applicationContext)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { remote.runForeground() }
        }
        setContent {
            MaterialTheme {
                RemoteScreen(remote) { key ->
                    getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("tmux Remote public key", key))
                }
            }
        }
    }
}

@Composable
private fun RemoteScreen(remote: RemoteState, copy: (String) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var windowKey by rememberSaveable { mutableStateOf<String?>(null) }
    val configuring = editing || remote.host == null
    val selected = remote.selected
    fun showLayout(pane: PaneRef) {
        windowKey = pane.windowKey
        remote.choose(null)
    }
    BackHandler(enabled = !remote.busy && (editing || selected != null || windowKey != null)) {
        when {
            editing -> editing = false
            selected != null -> showLayout(selected)
            else -> windowKey = null
        }
    }

    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("tmux Remote", style = MaterialTheme.typography.titleLarge)
                if (!configuring) TextButton(onClick = { editing = true }, enabled = !remote.busy) { Text("Host") }
            }

            if (configuring) {
                HostForm(remote.host, remote.publicKey, remote.keyError, copy,
                    onSave = {
                        if (remote.host != it) windowKey = null
                        remote.saveHost(it)
                        editing = false
                    },
                    onCancel = { editing = false })
            } else {
                Text("${remote.host?.address} · ${remote.status}", style = MaterialTheme.typography.bodySmall)
                remote.actionNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                HorizontalDivider()
                when {
                    selected != null -> PaneScreen(Modifier.weight(1f), remote, selected, onLayout = { showLayout(selected) })
                    windowKey != null -> WindowOverview(remote.panes.filter { it.ref.windowKey == windowKey },
                        remote.online, onBack = { windowKey = null }, onFocus = remote::choose)
                    else -> WindowList(remote.panes, remote.online, onSelect = { windowKey = it })
                }
            }
        }
    }
}

@Composable
private fun HostForm(
    initial: SshHost?, publicKey: String?, keyError: String?, copy: (String) -> Unit,
    onSave: (SshHost) -> Unit, onCancel: () -> Unit,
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
            if (initial != null) TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}

@Composable
private fun WindowList(panes: List<Pane>, online: Boolean, onSelect: (String) -> Unit) {
    if (panes.isEmpty()) {
        Text(if (online) "No tmux sessions for this SSH user." else "Waiting for tmux sessions.")
        return
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        panes.groupBy { it.ref.session }.values.sortedBy { it.first().sessionName }.forEach { session ->
            item(key = "session-${session.first().ref.session}") {
                Text(session.first().sessionName, modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
            }
            session.groupBy { it.ref.windowKey }.values.sortedBy { it.first().windowIndex }.forEach { window ->
                val first = window.first()
                item(key = first.ref.windowKey) {
                    OutlinedButton(onClick = { onSelect(first.ref.windowKey) }, enabled = online,
                        modifier = Modifier.fillMaxWidth().padding(start = 12.dp)) {
                        val count = if (window.size == 1) "1 pane" else "${window.size} panes"
                        Text("${first.windowIndex} · ${first.windowName}  ($count)")
                    }
                }
            }
        }
    }
}

@Composable
private fun PaneScreen(modifier: Modifier, remote: RemoteState, ref: PaneRef, onLayout: () -> Unit) {
    val pane = remote.panes.firstOrNull { it.ref == ref }
    var reply by rememberSaveable(ref.savedValue()) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val canAct = remote.online && !remote.busy && pane != null && remote.preview != null
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onLayout, enabled = !remote.busy) { Text("Layout") }
            Text(pane?.let { "${it.sessionName} / ${it.windowName} / ${it.title}" } ?: "Restoring pane…",
                style = MaterialTheme.typography.titleSmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { scope.launch { if (remote.split(true)) onLayout() } }, enabled = canAct,
                modifier = Modifier.weight(1f)) { Text("Split side by side") }
            OutlinedButton(onClick = { scope.launch { if (remote.split(false)) onLayout() } }, enabled = canAct,
                modifier = Modifier.weight(1f)) { Text("Split top / bottom") }
        }
        val output = remote.preview
        val lines = (output ?: "Waiting for pane output…").lines().asReversed()
        SelectionContainer(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)) {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp), reverseLayout = true,
                verticalArrangement = Arrangement.Top) {
                items(lines) { line -> Text(line.ifEmpty { " " }, fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodyMedium) }
            }
        }
        OutlinedTextField(reply, { reply = it.take(4000) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Reply to pane") })
        Button(onClick = {
            val text = reply
            scope.launch { if (remote.send(text) && reply == text) reply = "" }
        }, enabled = canAct && reply.isNotBlank()) { Text("Send + Enter") }
    }
}
