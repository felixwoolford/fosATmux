package dev.tmuxremote

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal val PANE_KEY_STRIP_HEIGHT = 52.dp
private val keyPadding = PaddingValues(horizontal = 2.dp)

@Composable
internal fun PaneKeyStrip(
    canAct: Boolean, hasDraft: Boolean, onDraft: (String) -> Unit,
    onSend: () -> Unit, onKey: (PaneKey, PaneModifier?) -> Unit,
) {
    var armed by remember { mutableStateOf<PaneModifier?>(null) }
    var modifiersOpen by remember { mutableStateOf(false) }
    fun press(key: PaneKey) {
        val next = armed
        armed = null
        onKey(key, next)
    }

    Row(Modifier.fillMaxWidth().height(PANE_KEY_STRIP_HEIGHT).padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DraftMacros(Modifier.weight(1f), hasDraft, onDraft)
        Box(Modifier.weight(1f)) {
            val selected = armed
            if (selected == null) {
                OutlinedButton(onClick = { modifiersOpen = true }, enabled = canAct,
                    modifier = Modifier.fillMaxWidth(), contentPadding = keyPadding) { Text("Mod", maxLines = 1) }
            } else {
                FilledTonalButton(onClick = { modifiersOpen = true }, enabled = canAct,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "${selected.label} armed" },
                    contentPadding = keyPadding) { Text(selected.label, maxLines = 1) }
            }
            DropdownMenu(expanded = modifiersOpen, onDismissRequest = { modifiersOpen = false }) {
                if (armed != null) DropdownMenuItem(text = { Text("Clear modifier") }, onClick = {
                    armed = null
                    modifiersOpen = false
                })
                PaneModifier.entries.forEach { modifier ->
                    DropdownMenuItem(text = { Text(modifier.label) }, onClick = {
                        armed = modifier
                        modifiersOpen = false
                    })
                }
            }
        }
        OutlinedButton(onClick = { press(PaneKey.ENTER) }, enabled = canAct,
            modifier = Modifier.weight(1f), contentPadding = keyPadding) { Text("Enter", maxLines = 1) }
        OutlinedButton(onClick = { press(PaneKey.ESCAPE) }, enabled = canAct,
            modifier = Modifier.weight(1f), contentPadding = keyPadding) { Text("Esc", maxLines = 1) }
        Button(onClick = onSend, enabled = canAct && hasDraft, modifier = Modifier.weight(1f),
            colors = ButtonDefaults.buttonColors(containerColor = tmuxGreen, contentColor = onTmuxGreen),
            contentPadding = keyPadding) { Text("Send", maxLines = 1) }
    }
}

@Composable
private fun DraftMacros(modifier: Modifier, hasDraft: Boolean, onDraft: (String) -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("pane-macros", Context.MODE_PRIVATE) }
    var macros by remember(prefs) { mutableStateOf(prefs.getString("entries", "").orEmpty()) }
    var open by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }
    var replaceWith by remember { mutableStateOf<String?>(null) }

    Box(modifier) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth(), contentPadding = keyPadding) {
            Text("Macros", maxLines = 1)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            macros.lineSequence().filter { it.isNotBlank() }.forEach { macro ->
                DropdownMenuItem(text = { Text(macro, maxLines = 1, overflow = TextOverflow.Ellipsis) }, onClick = {
                    open = false
                    if (hasDraft) replaceWith = macro else onDraft(macro)
                })
            }
            DropdownMenuItem(text = { Text("Edit macros…") }, onClick = { open = false; editing = macros })
        }
    }
    editing?.let { current ->
        val lines = current.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()
        val valid = lines.size <= 24 && lines.all { line -> line.length <= MAX_PANE_DRAFT_LENGTH && line.none { it.isISOControl() } }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text("Edit macros") },
            text = {
                OutlinedTextField(value = current, onValueChange = { editing = it.take(12_000) },
                    modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 7, isError = !valid,
                    label = { Text("One draft shortcut per line") },
                    supportingText = { Text(if (valid) "For example, /model. Macros fill the draft without sending it."
                        else "Use up to 24 single-line shortcuts without control characters.") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false))
            }, confirmButton = {
                TextButton(enabled = valid, onClick = {
                    macros = lines.joinToString("\n")
                    prefs.edit().putString("entries", macros).apply()
                    editing = null
                }) { Text("Save") }
            }, dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } })
    }
    replaceWith?.let { macro ->
        AlertDialog(onDismissRequest = { replaceWith = null }, title = { Text("Replace draft?") },
            text = { Text("The macro replaces the unsent text. It won't send anything to the pane.") },
            confirmButton = { TextButton(onClick = { replaceWith = null; onDraft(macro) }) { Text("Replace") } },
            dismissButton = { TextButton(onClick = { replaceWith = null }) { Text("Cancel") } })
    }
}
