package dev.tmuxremote

/** A single intentional editor key, never a shell or tmux command. */
internal class PaneUndoKey private constructor(val label: String, val tmuxName: String) {
    companion object {
        fun parse(text: String): PaneUndoKey? {
            val key = text.trim()
            if (key == "u") return PaneUndoKey("u", "u") // Vim's Normal-mode undo.
            val match = chord.matchEntire(key) ?: return null
            val (modifier, letter) = match.destructured
            val ctrl = modifier.equals("Ctrl", ignoreCase = true)
            val symbol = letter.lowercase()
            return PaneUndoKey("${if (ctrl) "Ctrl" else "Alt"}+${symbol.uppercase()}",
                "${if (ctrl) "C" else "M"}-$symbol")
        }

        private val chord = Regex("(Ctrl|Alt)\\+([A-Za-z_-])", RegexOption.IGNORE_CASE)
    }
}

internal enum class PaneUndoPreset(val title: String, val shortcut: String) {
    CLAUDE("Claude", "Ctrl+_"),
    PI("Pi", "Ctrl+-"),
    VIM("Vim", "u"),
    CLI("Terminal CLI", "Ctrl+_"),
}

// This name is interpolated into a tmux format comparison, not a shell command.
internal fun canTrackUndoProgram(name: String) = undoProgram.matches(name)
private val undoProgram = Regex("[A-Za-z0-9_.+\\-]{1,96}")

/** Kept only in memory until the next remote action, pane change, or disconnect. */
internal class SentPaneDraft(val pane: PaneRef, val program: String, val text: String)
