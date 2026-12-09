package dev.tmuxremote

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

internal class SessionBrowserState(context: Context) {
    private val prefs = context.getSharedPreferences("session-browser", Context.MODE_PRIVATE)
    var order by mutableStateOf(SessionSort.entries.firstOrNull { it.name == prefs.getString("sort", null) } ?: SessionSort.NAME)
        private set
    private var visits by mutableStateOf(prefs.all.mapNotNull { (key, value) ->
        if (key.startsWith("visit.") && value is Long) key to value else null
    }.toMap())

    fun sortBy(next: SessionSort) {
        order = next
        prefs.edit().putString("sort", next.name).apply()
    }

    fun sessions(panes: List<Pane>, hostId: String): List<SessionListing> =
        listSessions(panes, order) { key -> visits[visitKey(hostId, key)] }

    fun recentWindow(panes: List<Pane>, hostId: String): PaneRef? =
        mostRecentWindow(panes) { key -> visits[visitKey(hostId, key)] }

    fun markOpened(hostId: String, sessionKey: String) {
        val key = visitKey(hostId, sessionKey)
        val now = System.currentTimeMillis() / 1000
        if (visits[key] == now) return
        val updated = visits + (key to now)
        val dropped = updated.entries.asSequence().filterNot { it.key == key }.sortedByDescending { it.value }
            .drop(255).map { it.key }.toList()
        val edit = prefs.edit().putLong(key, now)
        dropped.forEach { edit.remove(it) }
        edit.apply()
        visits = updated - dropped.toSet()
    }

    private fun visitKey(hostId: String, sessionKey: String) = "visit.$hostId.$sessionKey"
}

@Composable
internal fun SessionBrowser(
    state: SessionBrowserState, host: SavedHost, panes: List<Pane>, online: Boolean, busy: Boolean,
    onSelect: (String) -> Unit, onCreateSession: suspend (String) -> CommandFeedback,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var sortOpen by remember { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<CommandFeedback?>(null) }
    val order = state.order
    val canCreate = online && !busy && !submitting
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                feedback = null
                draft = ""
            }, enabled = canCreate) { Text("New session") }
            Box {
                TextButton(onClick = { sortOpen = true }) { Text("Sort") }
                DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                    for (option in SessionSort.entries) {
                        DropdownMenuItem(text = { Text(option.label) },
                            modifier = Modifier.semantics { selected = option == order },
                            trailingIcon = if (option == order) ({ Text("✓") }) else null,
                            onClick = {
                                sortOpen = false
                                if (option != order) {
                                    state.sortBy(option)
                                    listState.requestScrollToItem(0)
                                }
                            })
                    }
                }
            }
        }
        feedback?.takeUnless { it.failed }?.let { Text(it.text, style = MaterialTheme.typography.bodySmall) }
        if (panes.isEmpty()) {
            Text(if (online) "No tmux sessions for this SSH user." else "Waiting for tmux sessions.")
        } else {
            val sessions = state.sessions(panes, host.id)
            LazyColumn(Modifier.weight(1f), state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                sessions.forEach { session ->
                    item(key = "session-${session.key}") {
                        Text(session.name, modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
                    }
                    session.windows.forEach { window ->
                        val first = window.first()
                        item(key = first.ref.windowKey) {
                            OutlinedButton(onClick = {
                                state.markOpened(host.id, session.key)
                                onSelect(first.ref.windowKey)
                            }, enabled = online && !busy, modifier = Modifier.fillMaxWidth().padding(start = 12.dp)) {
                                val count = if (window.size == 1) "1 pane" else "${window.size} panes"
                                Text("${first.windowIndex} · ${first.windowName}  ($count)")
                            }
                        }
                    }
                }
            }
        }
    }
    draft?.let { label ->
        fun dismiss() {
            if (!submitting) {
                draft = null
                feedback = null
            }
        }
        AlertDialog(
            onDismissRequest = ::dismiss,
            title = { Text("New session") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("On ${host.label}", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(label, { draft = it.take(120) }, Modifier.fillMaxWidth(), enabled = !submitting,
                        label = { Text("Session name") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done))
                    if (submitting) Text("Creating…", style = MaterialTheme.typography.bodySmall)
                    feedback?.takeIf { it.failed }?.let {
                        Text(it.text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (canCreate && !submitting && label.isNotBlank()) {
                        submitting = true
                        feedback = null
                        scope.launch {
                            try {
                                val result = onCreateSession(label)
                                feedback = result
                                if (!result.failed) draft = null
                            } finally {
                                submitting = false
                            }
                        }
                    }
                }, enabled = canCreate && label.isNotBlank()) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = ::dismiss, enabled = !submitting) { Text("Cancel") } },
        )
    }
}
