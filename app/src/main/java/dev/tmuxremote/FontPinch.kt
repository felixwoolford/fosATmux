package dev.tmuxremote

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.roundToInt

internal class FontPinch(val initialSize: Int) {
    private var scaled = initialSize.toFloat()
    var size = initialSize
        private set

    fun resize(zoom: Float): Int? {
        if (!zoom.isFinite() || zoom <= 0f) return null
        scaled = (scaled * zoom).coerceIn(MIN_TEXT_SIZE.toFloat(), MAX_TEXT_SIZE.toFloat())
        val next = scaled.roundToInt()
        if (next == size) return null
        size = next
        return next
    }
}

@Composable
internal fun Modifier.pinchFontSize(size: Int, onResize: (Int) -> Unit, onFinish: (Int) -> Unit): Modifier {
    val currentSize by rememberUpdatedState(size)
    val resize by rememberUpdatedState(onResize)
    val finish by rememberUpdatedState(onFinish)
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var pinch: FontPinch? = null
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.count { it.pressed } >= 2) {
                        val scale = pinch ?: FontPinch(currentSize).also { pinch = it }
                        scale.resize(event.calculateZoom())?.let(resize)
                    }
                    // Claim multi-touch before the child handles scroll or selection. Leave a
                    // one-finger gesture entirely alone, and don't turn a pinch's tail into a drag.
                    if (pinch != null) event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            } finally {
                pinch?.let { if (it.size != it.initialSize) finish(it.size) }
            }
        }
    }
}
