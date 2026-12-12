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
import androidx.compose.ui.window.PopupProperties

internal val PANE_KEY_STRIP_HEIGHT = 52.dp
private val keyPadding = PaddingValues(horizontal = 2.dp)

@Composable
internal fun PaneKeyStrip(
    canAct: Boolean, hasDraft: Boolean, onDraft: (String) -> Unit,
    onSend: () -> Unit, onWithdraw: (() -> Unit)? = null,
    onKey: (PaneKey, PaneModifier?) -> Unit, onMacro: (PaneKeyMacro) -> Unit,
) {
    var armed by remember { mutableStateOf<PaneModifier?>(null) }
    fun press(key: PaneKey) {
        val next = armed
        armed = null
        onKey(key, next)
    }

    Row(Modifier.fillMaxWidth().height(PANE_KEY_STRIP_HEIGHT).padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        OutlinedButton(onClick = { press(PaneKey.ESCAPE) }, enabled = canAct,
            modifier = Modifier.weight(1f), contentPadding = keyPadding) { Text("Esc", maxLines = 1) }
        OutlinedButton(onClick = { press(PaneKey.TAB) }, enabled = canAct,
            modifier = Modifier.weight(1f), contentPadding = keyPadding) { Text("Tab", maxLines = 1) }
        PaneMacros(Modifier.weight(1.3f), canAct, hasDraft, onDraft, onMacro)
        PaneModifierMenu(Modifier.weight(1f), armed, canAct) { armed = it }
        OutlinedButton(onClick = { press(PaneKey.ENTER) }, enabled = canAct,
            modifier = Modifier.weight(1f), contentPadding = keyPadding) { Text("Enter", maxLines = 1) }
        if (onWithdraw != null && !hasDraft) {
            OutlinedButton(onClick = onWithdraw, enabled = canAct, modifier = Modifier.weight(1f).semantics {
                contentDescription = "Withdraw last send"
            }, contentPadding = keyPadding) { Text("Undo", maxLines = 1) }
        } else {
            Button(onClick = onSend, enabled = canAct && hasDraft, modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = tmuxGreen, contentColor = onTmuxGreen),
                contentPadding = keyPadding) { Text("Send", maxLines = 1) }
        }
    }
}

@Composable
internal fun PaneModifierMenu(
    modifier: Modifier, armed: PaneModifier?, enabled: Boolean, keepKeyboardOpen: Boolean = false,
    onChange: (PaneModifier?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        if (armed == null) {
            OutlinedButton(onClick = { open = true }, enabled = enabled,
                modifier = Modifier.fillMaxWidth(), contentPadding = keyPadding) { Text("Mod", maxLines = 1) }
        } else {
            FilledTonalButton(onClick = { open = true }, enabled = enabled,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "${armed.label} armed" },
                contentPadding = keyPadding) { Text(armed.label, maxLines = 1) }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false },
            properties = PopupProperties(focusable = !keepKeyboardOpen)) {
            if (armed != null) DropdownMenuItem(text = { Text("Clear modifier") }, onClick = {
                open = false
                onChange(null)
            })
            PaneModifier.entries.forEach { choice ->
                DropdownMenuItem(text = { Text(choice.label) }, onClick = {
                    open = false
                    onChange(choice)
                })
            }
        }
    }
}

private enum class MacroEditor(val title: String, val label: String, val help: String) {
    DRAFT("Draft macros", "One draft shortcut per line", "For example, /model. These fill the draft without sending."),
    KEYS("Key macros", "One key macro per line", "Try :i send for INSERT, or :i send enter to also press Enter. Quote text with spaces. Keys: Enter, Esc, Ctrl+Enter, and other single modifiers."),
}

@Composable
private fun PaneMacros(
    modifier: Modifier, canAct: Boolean, hasDraft: Boolean,
    onDraft: (String) -> Unit, onMacro: (PaneKeyMacro) -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("pane-macros", Context.MODE_PRIVATE) }
    var drafts by remember(prefs) { mutableStateOf(prefs.getString("entries", "").orEmpty()) }
    var keys by remember(prefs) { mutableStateOf(prefs.getString("key-entries", "").orEmpty()) }
    val keyMacros = remember(keys) {
        keys.lineSequence().mapNotNull { runCatching { PaneKeyMacro.parse(it) }.getOrNull() }.toList()
    }
    var open by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<MacroEditor?>(null) }
    var editedText by remember { mutableStateOf("") }
    var replaceWith by remember { mutableStateOf<String?>(null) }

    fun edit(kind: MacroEditor, text: String) {
        open = false
        editedText = text
        editing = kind
    }

    Box(modifier) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth(), contentPadding = keyPadding) {
            Text("Macros", maxLines = 1)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            drafts.lineSequence().filter { it.isNotBlank() }.forEach { macro ->
                DropdownMenuItem(text = { Text(macro, maxLines = 1, overflow = TextOverflow.Ellipsis) }, onClick = {
                    open = false
                    if (hasDraft) replaceWith = macro else onDraft(macro)
                })
            }
            keyMacros.forEach { macro ->
                DropdownMenuItem(text = { Text("Run ${macro.source}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    enabled = canAct, onClick = { open = false; onMacro(macro) })
            }
            DropdownMenuItem(text = { Text("Edit draft macros…") }, onClick = { edit(MacroEditor.DRAFT, drafts) })
            DropdownMenuItem(text = { Text("Edit key macros…") }, onClick = { edit(MacroEditor.KEYS, keys) })
        }
    }
    editing?.let { kind ->
        val lines = editedText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()
        val error = when {
            lines.size > 24 -> "Use up to 24 macros."
            kind == MacroEditor.KEYS -> lines.firstNotNullOfOrNull {
                runCatching { PaneKeyMacro.parse(it) }.exceptionOrNull()?.message
            }
            lines.any { it.length > MAX_PANE_DRAFT_LENGTH || it.any(Char::isISOControl) } ->
                "Use single-line drafts without control characters."
            else -> null
        }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text("Edit ${kind.title.lowercase()}") },
            text = {
                VerbatimTextInput {
                    OutlinedTextField(value = editedText, onValueChange = { editedText = it.take(12_000) },
                        modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 7, isError = error != null,
                        label = { Text(kind.label) }, supportingText = { Text(error ?: kind.help) },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false))
                }
            }, confirmButton = {
                TextButton(enabled = error == null, onClick = {
                    val saved = lines.joinToString("\n")
                    if (kind == MacroEditor.KEYS) {
                        keys = saved
                        prefs.edit().putString("key-entries", saved).apply()
                    } else {
                        drafts = saved
                        prefs.edit().putString("entries", saved).apply()
                    }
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
