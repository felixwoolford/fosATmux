package dev.tmuxremote

import java.io.IOException
import java.util.UUID

internal const val MAX_PANE_DRAFT_LENGTH = 4000

internal fun normalizePaneDraft(text: String): String = text.replace("\r\n", "\n").replace('\r', '\n')

internal data class PaneRef(val server: String, val session: String, val window: String, val pane: String) {
    init {
        require(server.matches(Regex("[0-9]+:[0-9]+")))
        require(session.matches(Regex("\\$[0-9]+")))
        require(window.matches(Regex("@[0-9]+")))
        require(pane.matches(Regex("%[0-9]+")))
    }

    val target: String get() = "$session:$window.$pane"
    val sessionKey: String get() = "$server $session"
    val windowKey: String get() = "$sessionKey $window"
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
    val sessionCreatedAt: Long? = null,
    val sessionLastAttachedAt: Long? = null,
    val activeInWindow: Boolean = false,
) {
    val title: String get() = "Pane $paneIndex · $program"
    val displayId: String get() = "ID: ${ref.pane.removePrefix("%")}"
}

internal class PaneGone : IOException("The selected pane no longer exists.")
internal class TmuxError(message: String) : IOException(message)

internal enum class PaneKey(val tmuxName: String, val label: String) {
    ESCAPE("Escape", "Esc"),
    ENTER("Enter", "Enter"),
    CTRL_ENTER("C-Enter", "Ctrl+Enter"),
    BACKSPACE("BSpace", "Backspace"),
    DELETE("DC", "Delete"),
    LEFT("Left", "Left"),
    RIGHT("Right", "Right"),
    UP("Up", "Up"),
    DOWN("Down", "Down"),
    TAB("Tab", "Tab"),
    HOME("Home", "Home"),
    END("End", "End"),
}

internal enum class PaneModifier(val prefix: String, val label: String) {
    CTRL("C-", "Ctrl"),
    ALT("M-", "Alt"),
    SHIFT("S-", "Shift"),
}

internal enum class CloseTarget(val label: String) { PANE("pane"), WINDOW("window"), SESSION("session") }

internal enum class LayoutPreset(val label: String, val tmuxName: String) {
    TILED("Tiled", "tiled"),
    EVEN_HORIZONTAL("Even horizontal", "even-horizontal"),
    EVEN_VERTICAL("Even vertical", "even-vertical"),
    MAIN_HORIZONTAL("Main pane above", "main-horizontal"),
    MAIN_VERTICAL("Main pane left", "main-vertical"),
}

internal sealed interface WindowCommand {
    data class Raw(val input: String) : WindowCommand
    data object NewWindow : WindowCommand
    data class RenameWindow(val name: String) : WindowCommand
    data class RenameSession(val name: String) : WindowCommand
    data class Split(val sideBySide: Boolean) : WindowCommand
    data object BreakPane : WindowCommand
    data class MovePane(val destination: PaneRef) : WindowCommand
    data class MoveWindow(val destination: PaneRef) : WindowCommand
    data class ChooseLayout(val preset: LayoutPreset) : WindowCommand
    data class SwapPanes(val destination: PaneRef) : WindowCommand
    data class ReorderWindows(val order: List<String>, val source: String, val destination: String) : WindowCommand
    data class Close(val target: CloseTarget) : WindowCommand
}

internal data class CommandFeedback(val text: String, val failed: Boolean = false)
internal data class DraftDispatch(val program: String?, val typedWithoutUndo: Boolean = false)

internal class Tmux(private val execute: (String) -> CommandResult) {
    fun listPanes(): List<Pane> {
        val result = exec("list-panes", "-a", "-F", listFormat)
        if (result.status != 0 && (result.stderr.startsWith("no server running") ||
                (result.stderr.startsWith("error connecting to ") &&
                    result.stderr.trimEnd().endsWith("(No such file or directory)")))) return emptyList()
        check(result)
        return result.stdout.lineSequence().filter { it.isNotEmpty() }.map(::parsePane).toList()
    }

    fun capture(pane: PaneRef, styled: Boolean = false, visibleOnly: Boolean = false, preserveRows: Boolean = false): String {
        val bounds = "-S ${if (visibleOnly) 0 else -160} -t ${quote(pane.target)}"
        val output = if (styled) captureStyled(pane, bounds) else guarded(pane, "capture-pane -p $bounds")
        return if (preserveRows) output else output.trimEnd('\r', '\n')
    }

    fun captureFocused(pane: PaneRef): FocusedPaneSnapshot {
        val target = quote(pane.target)
        // Same tmux command queue and SSH round trip as the grid, including fast input refreshes.
        val output = captureStyled(pane, "-S -160 -t $target", "display-message -p -t $target ${quote(cursorFormat)} ; ")
        val hasHeader = output.startsWith(cursorPrefix)
        val rows = parseTerminalSnapshot(if (hasHeader) output.substringAfter('\n', "") else output, preserveRows = true)
        val metadata = if (hasHeader) output.substringBefore('\n').removePrefix(cursorPrefix) else ""
        val sgrMouse = metadata.split('\t').drop(5) == listOf("0", "1", "1", "0")
        return FocusedPaneSnapshot(rows, PaneCursor.parse(metadata, rows.size), sgrMouse)
    }

    private fun captureStyled(pane: PaneRef, bounds: String, prelude: String = ""): String = try {
        // Preserve colored spaces at the right edge of blocks.
        guarded(pane, "${prelude}capture-pane -p -e -N $bounds")
    } catch (e: TmuxError) {
        if (!e.message.orEmpty().contains("usage: capture-pane")) throw e
        guarded(pane, "${prelude}capture-pane -p -e $bounds")
    }

    fun currentDirectory(pane: PaneRef): String? =
        guarded(pane, "display-message -p -t ${quote(pane.target)} '#{pane_current_path}'")
            .removeSuffix("\n").takeIf(::isAbsoluteRemotePath)

    fun split(pane: PaneRef, sideBySide: Boolean) {
        val direction = if (sideBySide) "-h" else "-v"
        guarded(pane, "split-window -d $direction -t ${quote(pane.target)}")
    }

    fun send(pane: PaneRef, text: String, appendEnter: Boolean = true) {
        sendText(pane, text, appendEnter, reportProgram = false)
    }

    fun sendDraft(pane: PaneRef, text: String, groupedProgram: String? = null): DraftDispatch {
        val output = sendText(pane, text, appendEnter = false, reportProgram = true, groupedProgram = groupedProgram)
        return if (output.trimEnd('\n') == typedFallback) DraftDispatch(null, typedWithoutUndo = true)
        else DraftDispatch(output.lineSequence().firstOrNull()?.takeIf(::canTrackUndoProgram))
    }

    private fun sendText(
        pane: PaneRef, text: String, appendEnter: Boolean, reportProgram: Boolean, groupedProgram: String? = null,
    ): String {
        val draft = normalizePaneDraft(text)
        require(draft.isNotBlank() && draft.length <= MAX_PANE_DRAFT_LENGTH &&
            draft.none { it.isISOControl() && it != '\n' && it != '\t' }) {
            "Enter text without control keys (up to $MAX_PANE_DRAFT_LENGTH characters)."
        }
        val report = if (reportProgram) "display-message -p -t ${quote(pane.target)} '#{pane_current_command}' ; " else ""
        val needsPaste = draft.any { it == '\n' || it == '\t' }
        return if (needsPaste || groupedProgram != null) {
            require(!appendEnter) { "Paste the draft without a submit key first." }
            pasteDraft(pane, draft, report, groupedProgram, allowTypedFallback = !needsPaste)
        } else {
            val type = literalKeyCommand(pane, draft)
            guarded(pane, report + if (appendEnter) "$type ; ${keyCommand(pane, PaneKey.ENTER)}" else type)
        }
    }

    private fun pasteDraft(
        pane: PaneRef, draft: String, report: String, program: String?, allowTypedFallback: Boolean,
    ): String {
        val buffer = "tmux-remote-${UUID.randomUUID()}"
        val target = quote(pane.target)
        // Check after loading, in the server queue immediately before the paste. Never fall back
        // to raw newlines: a shell could take them as Enter instead of inserting a draft.
        val acceptsInput = acceptsDraftInput(program)
        val readyToPaste = "#{&&:#{==:#{bracket_paste_flag},1},$acceptsInput}"
        val paste = report + "paste-buffer -p -r -d -b $buffer -t $target"
        val delete = "delete-buffer -b $buffer"
        val refuse = "$delete ; display-message -p $pasteRefused"
        val otherwise = if (allowTypedFallback) {
            // Only single-line text can use literal keys, and only if the same program can still accept input.
            val fallback = "$delete ; ${literalKeyCommand(pane, draft)} ; display-message -p $typedFallback"
            "if-shell -F -t $target ${quote(acceptsInput)} ${quote(fallback)} ${quote(refuse)}"
        } else refuse
        val output = try {
            guarded(pane, "load-buffer -b $buffer - ; if-shell -F -t $target ${quote(readyToPaste)} ${quote(paste)} ${quote(otherwise)}",
                input = draft, appendInputNewline = false)
        } catch (e: IOException) {
            // Best effort for errors such as the pane disappearing after load-buffer. Never retry the paste.
            if (e !is SshDisconnected) runCatching { exec("delete-buffer", "-b", buffer) }
            throw e
        }
        if (output.lineSequence().any { it == pasteRefused }) {
            throw TmuxError("The pane changed or isn't accepting this paste. Nothing was sent; your draft is still here.")
        }
        return output
    }

    private fun acceptsDraftInput(program: String?): String {
        val flags = listOf("pane_in_mode" to "0", "pane_input_off" to "0", "pane_dead" to "0")
        val checks = if (program == null) flags else {
            require(canTrackUndoProgram(program))
            flags + ("pane_current_command" to program)
        }
        return checks.map { (format, value) -> "#{==:#{$format},$value}" }.reduce { left, right -> "#{&&:$left,$right}" }
    }

    fun withdrawDraft(pane: PaneRef, program: String, key: PaneUndoKey) {
        val allowed = acceptsDraftInput(program)
        val undo = quote(namedKeyCommand(pane, key.tmuxKeys.joinToString(" ")))
        if (guarded(pane, "if-shell -F -t ${quote(pane.target)} ${quote(allowed)} $undo 'display-message -p $undoRefused'")
                .lineSequence().any { it == undoRefused }) {
            throw TmuxError("Undo not sent: the pane's program or input mode changed.")
        }
    }

    fun press(pane: PaneRef, key: PaneKey, modifier: PaneModifier? = null) {
        guarded(pane, keyCommand(pane, key, modifier))
    }

    fun click(pane: PaneRef, cell: PaneMouseCell) = mouseInput(pane, cell, cell.clickKeys(),
        "Mouse click unavailable in this pane. Use the Direct arrow keys.")

    fun wheel(pane: PaneRef, cell: PaneMouseCell, steps: Int) =
        mouseInput(pane, cell, cell.wheelKeys(steps), "Remote scrolling is no longer available in this pane.")

    private fun mouseInput(pane: PaneRef, cell: PaneMouseCell, keys: String, refusal: String) {
        val target = quote(pane.target)
        // A shell without mouse reporting would interpret these bytes as keyboard input.
        // Recheck modes and grid size in tmux, immediately before sending any bytes.
        val checks = listOf(
            "mouse_any_flag" to 1, "mouse_sgr_flag" to 1, "pane_in_mode" to 0, "pane_input_off" to 0,
            "pane_dead" to 0, "pane_width" to cell.width, "pane_height" to cell.height,
        ).map { (format, value) -> "#{==:#{$format},$value}" }
        val allowed = checks.reduce { first, next -> "#{&&:$first,$next}" }
        val send = quote("send-keys -H -t $target $keys")
        if (guarded(pane, "if-shell -F -t $target ${quote(allowed)} $send 'display-message -p $mouseRefused'")
                .lineSequence().any { it == mouseRefused }) {
            throw TmuxError(refusal)
        }
    }

    fun runKeyMacro(pane: PaneRef, macro: PaneKeyMacro) = sendInputSteps(pane, macro.steps)

    fun sendInputSteps(pane: PaneRef, steps: List<MacroStep>) {
        require(steps.isNotEmpty() && steps.size <= 16 && steps.all {
            it !is MacroStep.Type || (it.text.isNotEmpty() && it.text.length <= MAX_PANE_DRAFT_LENGTH && it.text.none(Char::isISOControl))
        }) { "Invalid pane input. Use Draft for multiline text." }
        val operation = steps.joinToString(" ; ") { step ->
            when (step) {
                is MacroStep.Type -> literalKeyCommand(pane, step.text)
                is MacroStep.Key -> keyCommand(pane, step.key, step.modifier)
                is MacroStep.ModifiedLetter -> when (step.modifier) {
                    PaneModifier.SHIFT -> literalKeyCommand(pane, step.letter.uppercaseChar().toString())
                    PaneModifier.CTRL -> namedKeyCommand(pane, "C-${step.letter.lowercaseChar()}")
                    PaneModifier.ALT -> namedKeyCommand(pane, "M-${step.letter}")
                }
            }
        }
        guarded(pane, operation)
    }

    fun runWindowCommand(pane: PaneRef, input: String): String {
        val command = input.trim().removePrefix(":").trim()
        require(command.isNotBlank() && command.length <= 4000 && command.none { it.isISOControl() }) {
            "Enter one tmux command line (up to 4000 characters)."
        }
        // source-file -t sets the command queue's default target. if-shell -t alone only
        // sets its own target and would let commands without -t fall back to another session.
        return guarded(pane, "source-file -t ${quote(pane.target)} -", input = command).trimEnd('\r', '\n')
    }

    fun newSession(label: String): String {
        // No pane target: this must be able to start the first session on a fresh host.
        // tmux expands -s as a format and parses a trailing semicolon even after shell quoting.
        val name = checkedName(label, "session").replace("#", "##")
        val literal = if (name.endsWith(';')) name.dropLast(1) + "\\;" else name
        val result = exec("new-session", "-d", "-P", "-F", "#{session_name}", "-s", literal)
        check(result)
        return result.stdout.trimEnd('\r', '\n')
    }

    fun newWindow(pane: PaneRef): String {
        val targetSession = quote("${pane.session}:")
        // Leave attached clients on their existing window and let tmux choose an unused index.
        val index = guarded(pane, "new-window -d -P -F '#{window_index}' -t $targetSession").trim()
        return if (index.toIntOrNull() == null) "Window created." else "Created window $index in this session."
    }

    fun toggleZoom(pane: PaneRef) {
        guarded(pane, "resize-pane -Z -t ${quote(pane.target)}")
    }

    fun renameWindow(pane: PaneRef, label: String) {
        guarded(pane, "rename-window -t ${quote(pane.target)} -- ${nameArgument(label, "window")}")
    }

    fun manageWindow(pane: PaneRef, command: WindowCommand): String {
        val paneTarget = quote(pane.target)
        val windowTarget = quote("${pane.session}:${pane.window}")
        val sessionTarget = quote(pane.session)
        return when (command) {
            is WindowCommand.Raw -> runWindowCommand(pane, command.input)
            WindowCommand.NewWindow -> newWindow(pane)
            is WindowCommand.RenameWindow -> {
                renameWindow(pane, command.name)
                "Window renamed."
            }
            is WindowCommand.RenameSession -> {
                guarded(pane, "rename-session -t $sessionTarget -- ${nameArgument(command.name, "session")}")
                "Session renamed."
            }
            is WindowCommand.Split -> {
                split(pane, command.sideBySide)
                "Pane split."
            }
            WindowCommand.BreakPane -> {
                guarded(pane, "break-pane -d -s $paneTarget -t ${quote("${pane.session}:")}")
                "Pane moved to a new window in this session."
            }
            is WindowCommand.MovePane -> {
                val destination = command.destination
                require(pane.server == destination.server && pane.window != destination.window) {
                    "Choose a different window on this host."
                }
                // Split across the bottom of the destination without activating the moved pane.
                guarded(pane, "join-pane -d -f -v -s $paneTarget -t ${quote(destination.target)}")
                "Pane moved."
            }
            is WindowCommand.MoveWindow -> {
                val destination = command.destination
                require(pane.server == destination.server && pane.session != destination.session && pane.window != destination.window) {
                    "Choose another session that does not already contain this window."
                }
                // Let tmux pick a free index. Do not replace a window or select it on the destination.
                guarded(pane, "move-window -d -s $windowTarget -t ${quote("${destination.session}:")}")
                "Window moved."
            }
            is WindowCommand.ChooseLayout -> {
                guarded(pane, "select-layout -t $paneTarget ${command.preset.tmuxName}")
                "Layout applied: ${command.preset.label}."
            }
            is WindowCommand.SwapPanes -> {
                val destination = command.destination
                require(pane != destination && pane.windowKey == destination.windowKey) { "Choose two panes in the same window." }
                guarded(pane, "swap-pane -d -Z -s $paneTarget -t ${quote(destination.target)}")
                "Panes swapped."
            }
            is WindowCommand.ReorderWindows -> reorderWindows(pane, command)
            is WindowCommand.Close -> {
                val target = when (command.target) {
                    CloseTarget.PANE -> paneTarget
                    CloseTarget.WINDOW -> windowTarget
                    CloseTarget.SESSION -> sessionTarget
                }
                guarded(pane, "kill-${command.target.label} -t $target")
                "${command.target.label.replaceFirstChar { it.uppercaseChar() }} closed."
            }
        }.trimEnd('\r', '\n')
    }

    private fun reorderWindows(pane: PaneRef, move: WindowCommand.ReorderWindows): String {
        val id = Regex("@[0-9]+")
        require(move.order.size <= 128 && move.order.all { it.matches(id) } && move.order.distinct() == move.order) {
            "Cannot reorder this set of windows."
        }
        val steps = windowMoveSteps(move.order, move.source, move.destination)
        require(steps.isNotEmpty()) { "Choose two different windows in the same session." }

        val listing = guarded(pane, "list-windows -t ${quote(pane.session)} -F '#{window_id}:#{window_active}'")
            .lineSequence().filter { it.isNotEmpty() }.map { it.split(':') }.toList()
        if (listing.map { it.first() } != move.order) throw TmuxError("Window order changed. Refresh and try again.")
        val active = listing.singleOrNull { it.getOrNull(1) == "1" }?.first()
        fun target(windowId: String) = quote("${pane.session}:$windowId")
        val from = target(move.source)
        val commands = steps.map { neighbor -> "swap-window -d -s $from -t ${target(neighbor)}" }.toMutableList()
        if (active != null && (active == move.source || active in steps)) {
            // Swaps can leave the active slot pointing at another window. Restore the original window by ID.
            val current = target(active)
            val restore = quote("select-window -t $current")
            commands += "if-shell -F -t $current '#{?window_active,0,1}' $restore"
        }
        guarded(pane, commands.joinToString(" ; "))
        return "Windows reordered."
    }

    private fun nameArgument(label: String, kind: String): String = quote(checkedName(label, kind))

    private fun checkedName(label: String, kind: String): String {
        val name = label.trim()
        require(name.isNotEmpty() && name.length <= 120 && name.none { it.isISOControl() }) {
            "Enter a $kind name (up to 120 characters)."
        }
        return name
    }

    // Literal text, not a tmux key name or a command.
    private fun literalKeyCommand(pane: PaneRef, text: String) =
        "send-keys -t ${quote(pane.target)} -l -- ${quote(text)}"

    private fun keyCommand(pane: PaneRef, key: PaneKey, modifier: PaneModifier? = null) = namedKeyCommand(pane,
        if (key == PaneKey.TAB && modifier == PaneModifier.SHIFT) "BTab" else "${modifier?.prefix.orEmpty()}${key.tmuxName}")

    private fun namedKeyCommand(pane: PaneRef, name: String) = "send-keys -t ${quote(pane.target)} $name"

    private fun guarded(pane: PaneRef, operation: String, input: String? = null, appendInputNewline: Boolean = true): String {
        // Check inside the same tmux command queue. Pane IDs are reused after a server restart.
        val result = exec("if-shell", "-F", "-t", pane.target,
            "#{==:#{pid}:#{start_time},${pane.server}}",
            "display-message -p $ready ; $operation", "display-message -p $stale", input = input, appendInputNewline = appendInputNewline)
        if (result.stdout.startsWith("$stale\n") || result.stderr.startsWith("can't find pane:") ||
            result.stderr.startsWith("can't find session:") || result.stderr.startsWith("can't find window:")) {
            throw PaneGone()
        }
        val confirmed = result.stdout.startsWith("$ready\n")
        if (input != null && confirmed && result.status != 0 && result.stderr.isBlank()) {
            // source-file reports tmux parse errors on stdout.
            check(result.copy(stderr = result.stdout.removePrefix("$ready\n")))
        }
        check(result)
        if (!confirmed) throw TmuxError("tmux did not confirm the pane target.")
        return result.stdout.removePrefix("$ready\n")
    }

    // Keep diagnostics predictable, while -u preserves UTF-8 and the listing's tab delimiters.
    private fun exec(vararg args: String, input: String? = null, appendInputNewline: Boolean = true): CommandResult {
        // Quote stdin for the shell exactly once. Preserve raw bytes for paste and terminate source-file lines.
        val format = if (appendInputNewline) "%s\\n" else "%s"
        val stdin = if (input == null) "" else "printf '$format' ${quote(input)} | "
        return execute(stdin + "LC_ALL=C tmux -u " + args.joinToString(" ", transform = ::quote))
    }

    private fun check(result: CommandResult) {
        if (result.status != 0) throw TmuxError(result.stderr.trim().take(350).ifBlank { "tmux command failed." })
    }

    private fun parsePane(line: String): Pane {
        val f = line.split('\t')
        try {
            require(f.size == 19)
            val geometry = PaneGeometry(f[9].toInt(), f[10].toInt(), f[11].toInt(), f[12].toInt(),
                f[13].toInt(), f[14].toInt(), zoomed = f[15] == "1")
            return Pane(PaneRef(f[0], f[1], f[3], f[6]), f[2], f[4].toInt(), f[5], f[7].toInt(), f[8], geometry,
                sessionCreatedAt = f[16].toLongOrNull()?.takeIf { it > 0 },
                sessionLastAttachedAt = f[17].toLongOrNull()?.takeIf { it > 0 }, activeInWindow = f[18] == "1")
        } catch (_: IllegalArgumentException) {
            throw TmuxError("tmux returned an unexpected pane listing.")
        }
    }

    companion object {
        private const val ready = "__TMUX_ANDROID_TARGET_OK__"
        private const val stale = "__TMUX_ANDROID_TARGET_GONE__"
        private const val pasteRefused = "__TMUX_ANDROID_PASTE_REFUSED__"
        private const val typedFallback = "__TMUX_ANDROID_TYPED_WITHOUT_UNDO__"
        private const val mouseRefused = "__TMUX_ANDROID_MOUSE_REFUSED__"
        private const val undoRefused = "__TMUX_ANDROID_UNDO_REFUSED__"
        private const val cursorPrefix = "__TMUX_ANDROID_CURSOR__\t"
        private const val cursorFormat = cursorPrefix + "#{cursor_flag}\t#{cursor_x}\t#{cursor_y}\t#{pane_width}\t#{pane_height}\t#{pane_in_mode}" +
            "\t#{mouse_any_flag}\t#{mouse_sgr_flag}\t#{pane_input_off}"
        private val listFormat = listOf(
            "#{pid}:#{start_time}", "#{session_id}", "#{session_name}",
            "#{window_id}", "#{window_index}", "#{window_name}", "#{pane_id}",
            "#{pane_index}", "#{pane_current_command}", "#{pane_left}", "#{pane_top}",
            "#{pane_width}", "#{pane_height}", "#{window_width}", "#{window_height}", "#{window_zoomed_flag}",
            "#{session_created}", "#{session_last_attached}", "#{pane_active}",
        ).joinToString("\t")
    }
}

/** Never attach to a recycled target. No PTY, environment update, or sizing command. */
internal fun paneEventsCommand(pane: PaneRef): String {
    val attach = "attach-session -E -f ignore-size,no-output,pause-after=1 -t ${quote(pane.session)}"
    val args = listOf("if-shell", "-F", "-t", pane.target, "#{==:#{pid}:#{start_time},${pane.server}}", attach)
    return "LC_ALL=C exec tmux -u -N -C " + args.joinToString(" ", transform = ::quote)
}

/** The wait and its initial generation are queued together on the same unattached tmux client. */
internal fun detachedPaneEventsCommand(pane: PaneRef): String {
    val target = quote(pane.target)
    val generation = "display-message -p -t $target ${quote(PANE_GENERATION_PREFIX + "#{pane_output_generation}")}"
    val paneMatches = quote("#{==:#{pane},${pane.pane}}")
    val wait = "wait-for -E -F $paneMatches pane-activity"
    val observe = "if-shell -F -t $target ${quote("#{!=:#{pane_output_generation},}")} " +
        "${quote("$generation ; $wait ; $generation")} ${quote("display-message -p $PANE_EVENTS_UNSUPPORTED")}"
    val args = listOf("if-shell", "-F", "-t", pane.target, "#{==:#{pid}:#{start_time},${pane.server}}", observe,
        "display-message -p $PANE_EVENTS_STALE")
    // The shell is tied to the SSH channel's stdin. On EOF the watchdog terminates this shell,
    // whose exit trap reaps the blocked waiter. No temporary files, tmux hooks, or pane pipes.
    val script = """
        LC_ALL=C; export LC_ALL
        cleanup() {
            trap '' HUP INT TERM
            for child in ${'$'}(jobs -p); do kill "${'$'}child" 2>/dev/null || :; done
            wait
        }
        trap cleanup 0
        trap 'exit 0' HUP INT TERM
        exec 3<&0
        ( IFS= read -r unused <&3; kill -TERM "${'$'}${'$'}" 2>/dev/null ) >/dev/null 2>&1 &
        while :; do
            tmux -u -N ${args.joinToString(" ", transform = ::quote)} </dev/null 3<&- &
            wait "${'$'}!" || exit "${'$'}?"
            sleep 0.1 || exit "${'$'}?"
        done
    """.trimIndent()
    return "exec sh -c ${quote(script)}"
}

// Single-quoted arguments with embedded apostrophes work for both the login shell
// and tmux's nested command parser. Each parser receives its own layer of quoting.
private fun quote(text: String): String = "'" + text.replace("'", "'\\''") + "'"
