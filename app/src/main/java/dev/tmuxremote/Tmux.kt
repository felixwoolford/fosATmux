package dev.tmuxremote

import java.io.IOException

internal data class PaneRef(val server: String, val session: String, val window: String, val pane: String) {
    init {
        require(server.matches(Regex("[0-9]+:[0-9]+")))
        require(session.matches(Regex("\\$[0-9]+")))
        require(window.matches(Regex("@[0-9]+")))
        require(pane.matches(Regex("%[0-9]+")))
    }

    val target: String get() = "$session:$window.$pane"
    val windowKey: String get() = "$server $session $window"
    fun savedValue(): String = "$windowKey $pane"
}

internal data class PaneGeometry(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val windowWidth: Int,
    val windowHeight: Int,
    val zoomed: Boolean,
) {
    fun fitsWindow(): Boolean = left >= 0 && top >= 0 && width > 0 && height > 0 &&
        windowWidth > 0 && windowHeight > 0 && width <= windowWidth - left && height <= windowHeight - top
}

internal data class Pane(
    val ref: PaneRef,
    val sessionName: String,
    val windowIndex: Int,
    val windowName: String,
    val paneIndex: Int,
    val program: String,
    val geometry: PaneGeometry,
) {
    val title: String get() = "Pane $paneIndex · $program"
}

internal class PaneGone : IOException("The selected pane no longer exists.")
internal class TmuxError(message: String) : IOException(message)

internal class Tmux(private val execute: (String) -> CommandResult) {
    fun listPanes(): List<Pane> {
        val result = exec("list-panes", "-a", "-F", listFormat)
        if (result.status != 0 && (result.stderr.startsWith("no server running") ||
                (result.stderr.startsWith("error connecting to ") &&
                    result.stderr.trimEnd().endsWith("(No such file or directory)")))) return emptyList()
        check(result)
        return result.stdout.lineSequence().filter { it.isNotEmpty() }.map(::parsePane).toList()
    }

    fun capture(pane: PaneRef): String = guarded(pane, "capture-pane -p -S -160 -t ${quote(pane.target)}")
        .trimEnd('\r', '\n')

    fun split(pane: PaneRef, sideBySide: Boolean) {
        val direction = if (sideBySide) "-h" else "-v"
        guarded(pane, "split-window -d $direction -t ${quote(pane.target)}")
    }

    fun send(pane: PaneRef, text: String) {
        require(text.isNotBlank() && text.length <= 4000 && text.none { it.isISOControl() }) {
            "Enter one line of text (up to 4000 characters)."
        }
        val target = quote(pane.target)
        // Literal text, not a tmux key name, tmux command, or remote shell argument.
        guarded(pane, "send-keys -t $target -l -- ${quote(text)} ; send-keys -t $target Enter")
    }

    private fun guarded(pane: PaneRef, operation: String): String {
        // Check inside the same tmux command queue. Pane IDs are reused after a server restart.
        val result = exec("if-shell", "-F", "-t", pane.target,
            "#{==:#{pid}:#{start_time},${pane.server}}",
            "display-message -p $ready ; $operation", "display-message -p $stale")
        if (result.stdout.startsWith("$stale\n") || result.stderr.startsWith("can't find pane:") ||
            result.stderr.startsWith("can't find session:") || result.stderr.startsWith("can't find window:")) {
            throw PaneGone()
        }
        check(result)
        if (!result.stdout.startsWith("$ready\n")) throw TmuxError("tmux did not confirm the pane target.")
        return result.stdout.removePrefix("$ready\n")
    }

    // Keep diagnostics predictable, while -u preserves UTF-8 and the listing's tab delimiters.
    private fun exec(vararg args: String): CommandResult = execute("LC_ALL=C tmux -u " + args.joinToString(" ", transform = ::quote))

    private fun check(result: CommandResult) {
        if (result.status != 0) throw TmuxError(result.stderr.trim().take(350).ifBlank { "tmux command failed." })
    }

    private fun parsePane(line: String): Pane {
        val f = line.split('\t')
        try {
            require(f.size == 16)
            val geometry = PaneGeometry(f[9].toInt(), f[10].toInt(), f[11].toInt(), f[12].toInt(),
                f[13].toInt(), f[14].toInt(), zoomed = f[15] == "1")
            return Pane(PaneRef(f[0], f[1], f[3], f[6]), f[2], f[4].toInt(), f[5], f[7].toInt(), f[8], geometry)
        } catch (_: IllegalArgumentException) {
            throw TmuxError("tmux returned an unexpected pane listing.")
        }
    }

    companion object {
        private const val ready = "__TMUX_ANDROID_TARGET_OK__"
        private const val stale = "__TMUX_ANDROID_TARGET_GONE__"
        private val listFormat = listOf(
            "#{pid}:#{start_time}", "#{session_id}", "#{session_name}",
            "#{window_id}", "#{window_index}", "#{window_name}", "#{pane_id}",
            "#{pane_index}", "#{pane_current_command}", "#{pane_left}", "#{pane_top}",
            "#{pane_width}", "#{pane_height}", "#{window_width}", "#{window_height}", "#{window_zoomed_flag}",
        ).joinToString("\t")
    }
}

// Single-quoted arguments with embedded apostrophes work for both the login shell
// and tmux's nested command parser. Each parser receives its own layer of quoting.
private fun quote(text: String): String = "'" + text.replace("'", "'\\''") + "'"
