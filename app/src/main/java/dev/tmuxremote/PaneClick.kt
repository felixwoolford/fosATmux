package dev.tmuxremote

import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection

internal data class PaneMouseCell(val column: Int, val row: Int, val width: Int, val height: Int) {
    init { require(column in 0 until width && row in 0 until height) }

    // tmux passes -H bytes literally. SGR mouse coordinates start at one.
    fun clickKeys(): String = (event(0, 'M') + event(0, 'm')).hexKeys()

    fun wheelKeys(steps: Int): String {
        require(steps in -MAX_WHEEL_STEPS..MAX_WHEEL_STEPS && steps != 0)
        // Wheel events have no release. Positive finger travel pulls older content into view.
        return event(if (steps > 0) 64 else 65, 'M').repeat(kotlin.math.abs(steps)).hexKeys()
    }

    private fun event(button: Int, action: Char) = "\u001b[<$button;${column + 1};${row + 1}$action"
    private fun String.hexKeys() = map { it.code.toString(16).padStart(2, '0') }.joinToString(" ")

    companion object {
        fun onLiveRow(column: Int, fromBottom: Int, width: Int, height: Int): PaneMouseCell? =
            if (column in 0 until width && fromBottom in 0 until height) {
                PaneMouseCell(column, height - 1 - fromBottom, width, height)
            } else null
    }
}

internal const val MAX_WHEEL_STEPS = 12

// Observe taps rather than claiming the gesture: scrolling, pinch-to-zoom and text selection keep priority.
internal fun Modifier.observePaneTap(onTap: (Offset) -> Unit): Modifier = pointerInput(onTap) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
        if (down.isConsumed || (down.type == PointerType.Mouse &&
                !currentEvent.buttons.isPrimaryPressed)) return@awaitEachGesture
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Final)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed } ||
                change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis ||
                (change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
            if (!change.pressed) {
                onTap(change.position)
                break
            }
        }
    }
}

/** Map the touched glyph back to the original tmux row, even on a wrapped Android line. */
internal fun paneColumnAt(layout: TextLayoutResult, at: Offset): Int? {
    val line = layout.getLineForVerticalPosition(at.y)
    val start = layout.getLineStart(line)
    val end = layout.getLineEnd(line, visibleEnd = true)
    // No click on the blank space beyond the displayed glyphs, or on bidirectional text whose
    // visual order may differ from tmux's. The caller can still open the Direct controls.
    if (start >= end || at.x < layout.getLineLeft(line) || at.x >= layout.getLineRight(line) ||
        layout.getParagraphDirection(start) != ResolvedTextDirection.Ltr) return null
    val nearest = layout.getOffsetForPosition(at).coerceIn(start, end)
    val hit = if (nearest > start && at.x < layout.getBoundingBox(nearest - 1).right) nearest - 1 else nearest
    if (hit >= end || layout.getBidiRunDirection(hit) != ResolvedTextDirection.Ltr) return null
    val text = layout.layoutInput.text.text
    var index = 0
    var column = 0
    while (index < hit) {
        val cp = text.codePointAt(index)
        val next = index + Character.charCount(cp)
        if (next > hit) return null
        column += terminalCellWidth(cp) ?: return null
        index = next
    }
    return column
}

internal fun terminalCellWidth(cp: Int): Int? = when {
    cp in 32..126 -> 1
    Character.getType(cp) in nonSpacingTypes -> null
    UCharacter.getIntPropertyValue(cp, UProperty.EAST_ASIAN_WIDTH) in wideTypes -> 2
    UCharacter.hasBinaryProperty(cp, UProperty.EMOJI_PRESENTATION) -> 2
    else -> 1
}

private val wideTypes = setOf(UCharacter.EastAsianWidth.WIDE, UCharacter.EastAsianWidth.FULLWIDTH)
// A capture is not a grid of cells. Don't guess beyond tabs or combining / joined sequences.
private val nonSpacingTypes = setOf(Character.CONTROL.toInt(), Character.FORMAT.toInt(),
    Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt())
