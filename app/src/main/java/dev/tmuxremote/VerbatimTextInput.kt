package dev.tmuxremote

import android.text.InputType
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor

// Some keyboards still correct things like a standalone i unless NO_SUGGESTIONS is explicit,
// even when Compose doesn't set AUTO_CORRECT. Keep the field multiline and preserve manual case.
@OptIn(ExperimentalComposeUiApi::class)
private val verbatimTextInput = PlatformTextInputInterceptor { request, next ->
    next.startInputMethod { editor ->
        request.createInputConnection(editor).also {
            val automatic = InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            editor.inputType = (editor.inputType and automatic.inv()) or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun VerbatimTextInput(content: @Composable () -> Unit) {
    InterceptPlatformTextInput(verbatimTextInput, content)
}
