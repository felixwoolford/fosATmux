package dev.tmuxremote

/** A cell's UTF-16 range in the rendered row, plus any unprinted spaces the row needs. */
internal data class TerminalCursorSpan(val start: Int, val end: Int, val padding: Int = 0)

internal fun terminalCursorSpan(text: String, column: Int): TerminalCursorSpan? {
    if (column !in 0..4095) return null
    var offset = 0
    var cell = 0
    while (offset < text.length) {
        val cp = text.codePointAt(offset)
        val width = terminalCellWidth(cp) ?: return null
        val end = offset + Character.charCount(cp)
        if (column < cell + width) return TerminalCursorSpan(offset, end)
        cell += width
        offset = end
    }
    val padding = column - cell + 1
    return TerminalCursorSpan(text.length + padding - 1, text.length + padding, padding)
}
