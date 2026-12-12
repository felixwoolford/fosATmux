package dev.tmuxremote

/** A validated editor shortcut, never a shell or tmux command. */
internal class PaneUndoKey private constructor(val label: String, val tmuxKeys: List<String>) {
    val vimInsertUndo: Boolean get() = label == VIM_INSERT_UNDO

    companion object {
        const val VIM_INSERT_UNDO = "Ctrl+O u"

        fun parse(text: String): PaneUndoKey? {
            val key = text.trim()
            if (key == "u") return PaneUndoKey("u", listOf("u")) // Keep existing Normal-mode settings.
            if (key.endsWith(" u") && key.dropLast(2).equals("Ctrl+O", ignoreCase = true)) {
                return PaneUndoKey(VIM_INSERT_UNDO, listOf("C-o", "u"))
            }
            val match = chord.matchEntire(key) ?: return null
            val (modifier, letter) = match.destructured
            val ctrl = modifier.equals("Ctrl", ignoreCase = true)
            val symbol = letter.lowercase()
            return PaneUndoKey("${if (ctrl) "Ctrl" else "Alt"}+${symbol.uppercase()}",
                listOf("${if (ctrl) "C" else "M"}-$symbol"))
        }

        private val chord = Regex("(Ctrl|Alt)\\+([A-Za-z_-])", RegexOption.IGNORE_CASE)
    }
}

internal enum class PaneUndoPreset(val title: String, val shortcut: String, val groupSend: Boolean = false) {
    CLAUDE("Claude", "Ctrl+_"),
    PI("Pi", "Ctrl+-"),
    VIM("Vim", PaneUndoKey.VIM_INSERT_UNDO),
    CLI("Terminal CLI", "Ctrl+_", groupSend = true),
}

// This name is interpolated into a tmux format comparison, not a shell command.
internal fun canTrackUndoProgram(name: String) = undoProgram.matches(name)
private val undoProgram = Regex("[A-Za-z0-9_.+\\-]{1,96}")

/** Kept only in memory until the next remote action, pane change, or disconnect. */
internal class SentPaneDraft(val pane: PaneRef, val program: String, val text: String)
