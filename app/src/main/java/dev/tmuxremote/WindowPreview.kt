package dev.tmuxremote

internal sealed interface WindowPreview {
    data class Ready(val columns: Int, val rows: Int, val tiles: List<WindowTile>) : WindowPreview
    data class Unavailable(val message: String) : WindowPreview
}

internal data class WindowTile(val pane: Pane, val lines: List<TerminalLine>)

/** Capture the visible grid only. Reading history and sending input belong to the focused pane. */
internal fun loadWindowPreview(key: String, panes: List<Pane>, capture: (PaneRef) -> List<TerminalLine>): WindowPreview {
    val window = panes.filter { it.ref.windowKey == key }.sortedBy { it.paneIndex }
    val frame = window.firstOrNull()?.geometry
        ?: return WindowPreview.Unavailable("This window is no longer available.")
    if (window.any { it.geometry.zoomed }) {
        return WindowPreview.Unavailable("This window is zoomed in tmux. Use the layout to open a pane.")
    }
    if (window.any { !it.geometry.fitsWindow() || it.geometry.windowWidth != frame.windowWidth ||
            it.geometry.windowHeight != frame.windowHeight }) {
        return WindowPreview.Unavailable("The window layout is changing. Waiting for the next refresh…")
    }
    // Bound work per refresh on very large windows; the independent pane view stays available.
    if (window.size > 16 || frame.windowWidth > 512 || frame.windowHeight > 192) {
        return WindowPreview.Unavailable("This window is too large for a live preview. Open an individual pane.")
    }
    return try {
        val tiles = window.map { WindowTile(it, capture(it.ref).take(it.geometry.height)) }
        WindowPreview.Ready(frame.windowWidth, frame.windowHeight, tiles)
    } catch (_: PaneGone) {
        WindowPreview.Unavailable("The window layout changed. Waiting for the next refresh…")
    }
}
