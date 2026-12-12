package dev.tmuxremote

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization

@Composable
internal fun PaneUndoKeyDialog(program: String, initial: PaneUndoKey?, dismiss: () -> Unit, save: (PaneUndoKey?) -> Unit) {
    var text by remember { mutableStateOf(initial?.label.orEmpty()) }
    val key = PaneUndoKey.parse(text)
    AlertDialog(onDismissRequest = dismiss, title = { Text("Withdraw key for $program") }, text = {
        VerbatimTextInput {
            OutlinedTextField(text, { text = it.take(24) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Remote Undo key") }, isError = text.isNotBlank() && key == null,
                supportingText = { Text("Use the editor's one-step Undo, for example Ctrl+_, Ctrl+Z, Alt+U, or Vim's u in Normal mode. Leave blank to clear it.") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false))
        }
    }, confirmButton = {
        TextButton(onClick = { save(key) }, enabled = text.isBlank() || key != null) { Text("Save") }
    }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
internal fun WithdrawDraftDialog(key: PaneUndoKey, enabled: Boolean, dismiss: () -> Unit, withdraw: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text("Withdraw last send?") }, text = {
        Text("This restores your draft and presses ${key.label} in the pane. Only continue if the sent text is still the last unsent edit. Check the pane before sending again.")
    }, confirmButton = { TextButton(onClick = withdraw, enabled = enabled) { Text("Withdraw") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}
