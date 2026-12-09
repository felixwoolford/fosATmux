package dev.tmuxremote

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

internal data class ReorderAnchor<T>(val item: T, val onGrip: Boolean)

/** A mouse or a grip can start immediately; ordinary touch still scrolls until held. */
internal suspend fun <T> PointerInputScope.detectLayoutReorder(
    hit: (Offset, IntSize) -> ReorderAnchor<T>?,
    onStart: (item: T, down: Offset, at: Offset, viewport: IntSize) -> Unit,
    onMove: (Offset, IntSize) -> Unit,
    onDrop: (T, Offset, IntSize) -> Unit,
    onStop: () -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val mouse = down.type == PointerType.Mouse
        if (mouse && currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
        val anchor = hit(down.position, size) ?: return@awaitEachGesture
        var start: PointerInputChange? = null
        if (mouse || anchor.onGrip) {
            val slop = viewConfiguration.touchSlop / 2f
            while (start == null) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (!change.pressed || change.isConsumed || event.changes.count { it.pressed } > 1) return@awaitEachGesture
                if ((change.position - down.position).getDistance() >= slop) {
                    change.consume()
                    start = change
                }
            }
        } else {
            start = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        }
        onStart(anchor.item, down.position, start.position, size)
        try {
            while (true) {
                // Beat the strip/list scroller and the drawer to movement once reordering has started.
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == start.id } ?: break
                if (change.isConsumed || event.changes.count { it.pressed } > 1) break
                change.consume()
                if (!change.pressed) {
                    // A canceled or lost pointer must not commit the last hovered target.
                    if (event.type == PointerEventType.Release && change.previousPressed) {
                        onDrop(anchor.item, change.position, size)
                    }
                    break
                }
                onMove(change.position, size)
            }
        } finally {
            onStop()
        }
    }
}

@Composable
internal fun ReorderGrip(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier.size(16.dp)) {
        val r = 1.25.dp.toPx()
        for (column in 1..2) for (row in 1..3) {
            drawCircle(color, r, Offset(size.width * column / 3f, size.height * row / 4f))
        }
    }
}
