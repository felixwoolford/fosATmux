package dev.tmuxremote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun PaneUndoKeyDialog(
    program: String, initial: PaneUndoKey?, initialGroupSend: Boolean, dismiss: () -> Unit,
    save: (PaneUndoKey?, Boolean) -> Unit,
) {
    var text by remember { mutableStateOf(initial?.label.orEmpty()) }
    var groupSend by remember { mutableStateOf(initialGroupSend) }
    val key = PaneUndoKey.parse(text)
    AlertDialog(onDismissRequest = dismiss, modifier = Modifier.imePadding(),
        properties = DialogProperties(decorFitsSystemWindows = false), title = { Text("Withdraw key for $program") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PaneUndoPreset.entries.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { preset ->
                        OutlinedButton(onClick = {
                            text = preset.shortcut
                            groupSend = preset.groupSend
                        }, modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 4.dp)) { Text(preset.title) }
                    }
                }
            }
            VerbatimTextInput {
                OutlinedTextField(text, { text = it.take(24) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Remote Undo key") }, isError = text.isNotBlank() && key == null,
                    supportingText = {
                        Text(when {
                            key?.vimInsertUndo == true -> "Vim: Insert mode only. Undoes the whole edit block."
                            key?.label == "u" -> "Plain u needs Vim's Normal mode."
                            else -> "Terminal CLI assumes Emacs-style editing. Leave blank to clear."
                        })
                    },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false))
            }
            Row(Modifier.fillMaxWidth().toggleable(groupSend, role = Role.Checkbox) { groupSend = it },
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = groupSend, onCheckedChange = null)
                Text("Group Send as one paste")
            }
        }
    }, confirmButton = {
        TextButton(onClick = { save(key, groupSend) }, enabled = text.isBlank() || key != null) { Text("Save") }
    }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
internal fun WithdrawDraftDialog(
    key: PaneUndoKey?, enabled: Boolean, dismiss: () -> Unit, editKey: () -> Unit, withdraw: () -> Unit,
) {
    val actionPadding = PaddingValues(horizontal = 6.dp)
    AlertDialog(onDismissRequest = dismiss, title = { Text("Withdraw last send?") }, text = {
        Text(if (key == null) "Set the editor's Undo key before withdrawing this send."
            else "This restores your draft and sends ${key.label} to the pane. " +
                if (key.vimInsertUndo) "Only continue in Vim Insert mode if this Send is the whole edit block. Check the pane before sending again."
                else "Only continue if the sent text is still the last unsent edit. Check the pane before sending again.")
    }, confirmButton = {
        TextButton(onClick = withdraw, enabled = enabled && key != null, contentPadding = actionPadding) { Text("Withdraw") }
    }, dismissButton = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = editKey, contentPadding = actionPadding) { Text(if (key == null) "Set key" else "Change key") }
            TextButton(onClick = dismiss, contentPadding = actionPadding) { Text("Cancel") }
        }
    })
}
