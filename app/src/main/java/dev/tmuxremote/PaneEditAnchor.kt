package dev.tmuxremote

/** Position of the tapped visual line inside a physical tmux row, in Android pixels. */
internal data class PaneEditAnchor(val fromBottom: Int, val rowHeight: Int, val lineCenter: Int, val lineHeight: Int) {
    // LazyColumn is reversed: item offsets increase upward, from the bottom content padding.
    fun scrollOffset(
        viewportHeight: Int, bottomPadding: Int, topPadding: Int, itemSize: Int?, visibleItemOffset: Int?,
    ): Int? {
        val rowSize = itemSize ?: rowHeight
        val distanceFromBottom = rowSize - lineCenter.coerceIn(0, rowSize)
        val contentBottom = viewportHeight - bottomPadding
        val lineY = visibleItemOffset?.let { contentBottom - it - distanceFromBottom }
        val halfLine = lineHeight / 2
        if (lineY != null && lineY - halfLine >= topPadding && lineY + halfLine <= contentBottom) return null
        val center = (topPadding + contentBottom) / 2
        // A positive scrollOffset puts the item's bottom below the start of the reversed list.
        return center - contentBottom + distanceFromBottom
    }
}
