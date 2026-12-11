package dev.tmuxremote

/** Rows in a focused capture, including the blank cells below the last line of text. */
internal data class FocusedPaneSnapshot(
    val rows: List<TerminalLine>, val cursor: PaneCursor? = null, val sgrMouse: Boolean = false,
) {
    init { require(rows.isNotEmpty()) }

    // Trim the initial view like a transcript. Keys, however, count from the real grid bottom:
    // filling or clearing a lower row must not give every row above it a new identity.
    // A visible cursor counts as content, even when it sits on an otherwise blank row.
    val bottomBlankRows = minOf(rows.lastIndex - rows.indexOfLast { it.text.isNotEmpty() }.coerceAtLeast(0),
        cursor?.fromBottom ?: rows.lastIndex)

    fun displayRows(maxTrim: Int? = null): List<FocusedPaneRow> {
        val trim = minOf(bottomBlankRows, maxTrim ?: bottomBlankRows)
        return (trim until rows.size).map { FocusedPaneRow(it, rows[rows.lastIndex - it]) }
    }
}

internal data class FocusedPaneRow(val fromBottom: Int, val line: TerminalLine)

internal data class PaneCursor(val column: Int, val fromBottom: Int) {
    companion object {
        fun parse(metadata: String, capturedRows: Int): PaneCursor? {
            val fields = metadata.split('\t')
            if (fields.size < 6 || fields[0] != "1" || fields[5] != "0") return null
            val x = fields[1].toIntOrNull() ?: return null
            val y = fields[2].toIntOrNull() ?: return null
            val width = fields[3].toIntOrNull() ?: return null
            val height = fields[4].toIntOrNull() ?: return null
            if (width <= 0 || height !in 1..capturedRows || x !in 0..width || y !in 0 until height) return null
            // At the right margin tmux can report x == width until the next character wraps.
            return PaneCursor(minOf(x, width - 1), height - 1 - y)
        }
    }
}
