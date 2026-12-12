package dev.tmuxremote

import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.TextAttribute
import android.widget.EditText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

internal class DirectKeyboard {
    private var view by mutableStateOf<EditText?>(null)
    private var showRequested = false
    val ready: Boolean get() = view != null

    fun attach(editor: EditText) { view = editor }

    fun detach(editor: EditText) {
        if (view !== editor) return
        showRequested = false
        if (editor.hasFocus()) hide()
        view = null
    }

    fun show() {
        val editor = view ?: return
        showRequested = true
        onWindowFocused(editor)
    }

    // The mode menu has its own window. Defer the request until the editor's window regains focus.
    fun onWindowFocused(editor: EditText) {
        if (view !== editor || !showRequested) return
        fun canShow() = view === editor && showRequested && editor.isAttachedToWindow && editor.hasWindowFocus()
        editor.post {
            if (!canShow() || !editor.requestFocus()) return@post
            editor.post {
                if (canShow() && editor.isFocused) {
                    showRequested = false
                    editor.context.getSystemService(InputMethodManager::class.java)
                        ?.showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT)
                }
            }
        }
    }

    fun hide() {
        showRequested = false
        val editor = view ?: return
        editor.context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(editor.windowToken, 0)
    }
}

@Composable
internal fun DirectKeyboardButton(keyboard: DirectKeyboard) {
    val shown = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    IconButton(onClick = { if (shown) keyboard.hide() else keyboard.show() }, enabled = keyboard.ready,
        modifier = Modifier.size(width = 44.dp, height = 36.dp).semantics {
            contentDescription = if (shown) "Hide direct keyboard" else "Show direct keyboard"
        }) {
        Text("⌨︎", Modifier.clearAndSetSemantics {}, fontSize = 20.sp)
    }
}

@Composable
internal fun DirectPaneInput(
    online: Boolean, connection: DirectConnection, keyboard: DirectKeyboard,
    dispatch: suspend (DirectConnection, List<MacroStep>) -> Boolean,
) {
    var armedConnection by remember { mutableStateOf(connection) }
    var activation by remember { mutableIntStateOf(0) }
    var stopped by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val active = online && armedConnection === connection && !stopped
    val queue = remember(connection, activation) { DirectInputQueue() }
    var armedModifier by remember(queue) { mutableStateOf<PaneModifier?>(null) }
    val send by rememberUpdatedState(dispatch)
    DisposableEffect(queue) { onDispose { queue.discard() } }
    // Show on entry or explicit resume, not on every update while Direct is open.
    LaunchedEffect(active, keyboard.ready) {
        if (active && keyboard.ready) keyboard.show()
    }
    LaunchedEffect(queue, active) {
        if (!active) {
            queue.discard()
            return@LaunchedEffect
        }
        while (true) {
            val batch = queue.nextBatch() ?: break
            if (!send(connection, batch)) {
                queue.discard()
                stopped = true
                message = "Direct input paused. Check the pane before resuming."
                break
            }
        }
    }
    fun offer(step: MacroStep) {
        if (!active) return
        val input = step.withDirectModifier(armedModifier)
        when {
            input == null -> message = "Use a letter or a key with Mod. Clear Mod to paste or type other characters."
            !queue.offer(input) -> message = "Input buffer full. The latest key wasn’t sent."
            else -> {
                armedModifier = null
                message = null
            }
        }
    }

    if (!active) {
        TextButton(onClick = {
            armedConnection = connection
            activation++
            stopped = false
            message = null
        }, enabled = online) { Text(if (online) "Resume direct input" else "Direct input paused") }
    } else {
        Box(Modifier.fillMaxWidth().height(PANE_KEY_STRIP_HEIGHT)) {
            // Keep a real, focusable IME target without taking a row away from the pane.
            AndroidView(factory = { DirectKeyboardField(it, keyboard::onWindowFocused).also(keyboard::attach) }, modifier = Modifier.size(1.dp),
                onRelease = keyboard::detach, update = { field ->
                    field.onInput = ::offer
                    field.onUnsupported = { message = "Use Draft for multiline or long pasted text." }
                })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                DirectKeyButton(Modifier.weight(1f), PaneKey.ESCAPE, "Esc") { offer(it) }
                DirectKeyButton(Modifier.weight(1f), PaneKey.TAB, "Tab") { offer(it) }
                for ((key, glyph) in directArrows) {
                    DirectKeyButton(Modifier.weight(1f), key, glyph) { offer(it) }
                }
                val keyboardShown = WindowInsets.ime.getBottom(LocalDensity.current) > 0
                PaneModifierMenu(Modifier.weight(1f), armedModifier, enabled = true, keepKeyboardOpen = keyboardShown) {
                    armedModifier = it
                    message = null
                }
            }
        }
    }
    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun DirectKeyButton(modifier: Modifier, key: PaneKey, label: String, onKey: (MacroStep.Key) -> Unit) {
    OutlinedButton(onClick = { onKey(MacroStep.Key(key)) },
        modifier = modifier.semantics { contentDescription = "Remote ${key.label}" }, contentPadding = PaddingValues(0.dp)) {
        Text(label, Modifier.clearAndSetSemantics {}, maxLines = 1)
    }
}

private val directArrows = listOf(
    PaneKey.LEFT to "←", PaneKey.UP to "↑", PaneKey.DOWN to "↓", PaneKey.RIGHT to "→",
)

/** Only committed text goes to the pane. The native edit buffer holds any IME pre-edit text. */
private class DirectKeyboardField(context: Context, private val onWindowFocused: (EditText) -> Unit) : EditText(context) {
    var onInput: (MacroStep) -> Unit = {}
    var onUnsupported: () -> Unit = {}

    init {
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        alpha = 0f
        isFocusableInTouchMode = true
        isClickable = false
        isLongClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) onWindowFocused(this)
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        return object : InputConnectionWrapper(base, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean = committed(text)
            override fun commitText(text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean = committed(text)

            override fun performEditorAction(editorAction: Int): Boolean =
                if (editorAction == EditorInfo.IME_ACTION_DONE || editorAction == EditorInfo.IME_NULL) press(PaneKey.ENTER)
                else super.performEditorAction(editorAction)

            override fun finishComposingText(): Boolean {
                val finished = super.finishComposingText()
                // A focus change can finish composition. It must not send an uncommitted edit.
                if (length() > 0) this@DirectKeyboardField.text.clear()
                return finished
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean =
                if (length() > 0) super.deleteSurroundingText(beforeLength, afterLength) else deleteRemote(beforeLength, afterLength)

            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean =
                if (length() > 0) super.deleteSurroundingTextInCodePoints(beforeLength, afterLength) else deleteRemote(beforeLength, afterLength)

            private fun committed(text: CharSequence?): Boolean {
                if (length() > 0) this@DirectKeyboardField.text.clear()
                // The IME may commit a Spanned newline rather than a plain String.
                val value = text?.toString()
                if (value == "\n" || value == "\r") return press(PaneKey.ENTER)
                return insert(value)
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val key = directKey(keyCode, event)
        if (key != null && (length() == 0 || key !in listOf(PaneKey.BACKSPACE, PaneKey.DELETE))) return press(key)
        if (length() == 0 && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed) {
            val unicode = event.unicodeChar
            if (unicode > 0 && Character.isValidCodePoint(unicode) && !Character.isISOControl(unicode)) {
                return insert(String(Character.toChars(unicode)))
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = directKey(keyCode, event) != null || super.onKeyUp(keyCode, event)

    override fun onTextContextMenuItem(id: Int): Boolean {
        if (id != android.R.id.paste && id != android.R.id.pasteAsPlainText) return super.onTextContextMenuItem(id)
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        return insert(clipboard?.primaryClip?.getItemAt(0)?.text)
    }

    private fun press(key: PaneKey): Boolean {
        onInput(MacroStep.Key(key))
        return true
    }

    private fun deleteRemote(before: Int, after: Int): Boolean {
        if (before !in 0..16 || after !in 0..16 || before + after > 16) return false
        repeat(before) { press(PaneKey.BACKSPACE) }
        repeat(after) { press(PaneKey.DELETE) }
        return true
    }

    private fun insert(text: CharSequence?): Boolean {
        if (text.isNullOrEmpty()) return true
        if (text.length > DIRECT_TEXT_LIMIT || text.any(Char::isISOControl)) {
            onUnsupported()
            return true
        }
        onInput(MacroStep.Type(text.toString()))
        return true
    }
}

private fun directKey(code: Int, event: KeyEvent): PaneKey? = when (code) {
    KeyEvent.KEYCODE_DEL -> PaneKey.BACKSPACE
    KeyEvent.KEYCODE_FORWARD_DEL -> PaneKey.DELETE
    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> if (event.isCtrlPressed) PaneKey.CTRL_ENTER else PaneKey.ENTER
    KeyEvent.KEYCODE_ESCAPE -> PaneKey.ESCAPE
    KeyEvent.KEYCODE_DPAD_LEFT -> PaneKey.LEFT
    KeyEvent.KEYCODE_DPAD_UP -> PaneKey.UP
    KeyEvent.KEYCODE_DPAD_DOWN -> PaneKey.DOWN
    KeyEvent.KEYCODE_DPAD_RIGHT -> PaneKey.RIGHT
    KeyEvent.KEYCODE_TAB -> PaneKey.TAB
    KeyEvent.KEYCODE_MOVE_HOME -> PaneKey.HOME
    KeyEvent.KEYCODE_MOVE_END -> PaneKey.END
    else -> null
}
