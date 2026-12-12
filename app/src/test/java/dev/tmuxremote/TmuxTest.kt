package dev.tmuxremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TmuxTest {
    @Test fun parsesListingWithWindowLinksAndLabels() {
        val geometry = "\t60\t0\t59\t24\t120\t24\t0"
        val listing = Tmux { CommandResult(0,
            "100:200\t\$0\treview room\t@2\t0\tcode; work\t%1\t0\tvim$geometry\t1000\t2000\t1\n" +
                "100:200\t\$1\tshared_日本語\t@2\t4\tcode; work\t%1\t0\tvim$geometry\t\t0\t0\n", "") }.listPanes()
        assertEquals(listOf("\$0:@2.%1", "\$1:@2.%1"), listing.map { it.ref.target })
        assertEquals("shared_日本語", listing[1].sessionName)
        assertEquals("code; work", listing[0].windowName)
        assertEquals(listOf(1000L, null), listing.map { it.sessionCreatedAt })
        assertEquals(listOf(2000L, null), listing.map { it.sessionLastAttachedAt })
        assertEquals(listOf(true, false), listing.map { it.activeInWindow })
        assertEquals(PaneGeometry(60, 0, 59, 24, 120, 24, false), listing[0].geometry)
        assertTrue(listing[0].geometry.fitsWindow())
        assertEquals(2, listing.map { it.ref.windowKey }.distinct().size)
    }

    @Test fun neverUsesInvalidPaneIdsAsArguments() {
        assertThrows(IllegalArgumentException::class.java) { PaneRef("100:200", "\$0", "@2", "%1; kill-server") }
        assertThrows(TmuxError::class.java) { Tmux { CommandResult(0, "garbage", "") }.listPanes() }
    }

    @Test fun noTmuxServerIsAnEmptyListing() {
        assertTrue(Tmux { CommandResult(1, "", "no server running on /tmp/tmux-1000/default\n") }.listPanes().isEmpty())
        assertThrows(TmuxError::class.java) { Tmux { CommandResult(127, "", "tmux: command not found") }.listPanes() }
    }

    @Test fun createsADetachedSessionWithoutAnExistingPane() {
        val commands = mutableListOf<String>()
        val tmux = Tmux { wire ->
            commands += wire
            CommandResult(0, "reviewer's café #{version};\n", "")
        }
        assertEquals("reviewer's café #{version};", tmux.newSession(" reviewer's café #{version}; "))
        assertEquals("LC_ALL=C tmux -u 'new-session' '-d' '-P' '-F' '#{session_name}' '-s' 'reviewer'\\''s café ##{version}\\;'",
            commands.single())
    }

    @Test fun rejectsInvalidSessionNamesAndDoesNotReuseDuplicates() {
        val tmux = Tmux { error("must not dispatch") }
        for (name in listOf(" ", "a\nb", "a".repeat(121))) {
            assertThrows(IllegalArgumentException::class.java) { tmux.newSession(name) }
        }
        var calls = 0
        val duplicate = Tmux {
            calls++
            CommandResult(1, "", "duplicate session: review\n")
        }
        assertEquals("duplicate session: review", assertThrows(TmuxError::class.java) { duplicate.newSession("review") }.message)
        assertEquals(1, calls)
    }

    @Test fun readsTheSelectedPaneDirectoryWithoutTouchingItsInput() {
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        val tmux = Tmux { command ->
            assertTrue(command.contains("'if-shell' '-F' '-t' '\$0:@2.%1'"))
            assertTrue(command.contains("display-message -p -t '\\''\$0:@2.%1'\\'' '\\''#{pane_current_path}'\\''"))
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n/home/reviewer/a 'path' \n\n", "")
        }
        assertEquals("/home/reviewer/a 'path' \n", tmux.currentDirectory(pane))
        assertEquals(null, Tmux { CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n\n", "") }.currentDirectory(pane))
        assertThrows(PaneGone::class.java) {
            Tmux { CommandResult(0, "__TMUX_ANDROID_TARGET_GONE__\n", "") }.currentDirectory(pane)
        }
    }

    @Test fun requestsStyledCaptureAndFallsBackOnAnOlderTmux() {
        val commands = mutableListOf<String>()
        val tmux = Tmux { command ->
            commands += command
            if (commands.size == 1) CommandResult(1, "", "usage: capture-pane [-ep] [-t target-pane]")
            else CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n\u001b[33mcolor\n", "")
        }
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        assertEquals("\u001b[33mcolor", tmux.capture(pane, styled = true))
        assertEquals(2, commands.size)
        assertTrue(commands[0].contains("capture-pane -p -e -N -S -160"))
        assertTrue(commands[1].contains("capture-pane -p -e -S -160"))
    }

    @Test fun paneClickMapsLiveRowsToOneBasedSgrCoordinates() {
        val click = PaneMouseCell.onLiveRow(column = 10, fromBottom = 20, width = 100, height = 24)
        assertEquals(PaneMouseCell(10, 3, 100, 24), click)
        assertEquals("1b 5b 3c 30 3b 31 31 3b 34 4d 1b 5b 3c 30 3b 31 31 3b 34 6d", click!!.clickKeys())
        assertEquals(PaneMouseCell(0, 23, 100, 24), PaneMouseCell.onLiveRow(0, 0, 100, 24))
        assertEquals(null, PaneMouseCell.onLiveRow(10, 24, 100, 24))
        assertEquals(null, PaneMouseCell.onLiveRow(100, 0, 100, 24))
    }

    @Test fun clickGuardsMouseModeAndPaneSizeAtTheTargetAndIsNeverRetried() {
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        val click = PaneMouseCell(10, 3, 100, 24)
        var commands = 0
        val tmux = Tmux { command ->
            commands++
            assertTrue(command.contains("'if-shell' '-F' '-t' '\$0:@2.%1'"))
            for (check in listOf("mouse_any_flag},1", "mouse_sgr_flag},1", "pane_in_mode},0", "pane_input_off},0",
                "pane_dead},0", "pane_width},100", "pane_height},24")) assertTrue(command, command.contains(check))
            assertTrue(command.contains("send-keys -H -t") && command.contains(click.clickKeys()))
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n__TMUX_ANDROID_MOUSE_REFUSED__\n", "")
        }
        assertThrows(TmuxError::class.java) { tmux.click(pane, click) }
        assertEquals(1, commands)
    }

    @Test fun wheelBatchesSgrEventsInOneGuardedCommandWithoutReleaseBytes() {
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        val cell = PaneMouseCell(10, 3, 100, 24)
        val up = "1b 5b 3c 36 34 3b 31 31 3b 34 4d"
        val down = "1b 5b 3c 36 35 3b 31 31 3b 34 4d"
        assertEquals("$up $up", cell.wheelKeys(2))
        assertEquals(down, cell.wheelKeys(-1))
        assertThrows(IllegalArgumentException::class.java) { cell.wheelKeys(MAX_WHEEL_STEPS + 1) }
        var commands = 0
        Tmux { command ->
            commands++
            assertTrue(command.contains("'if-shell' '-F' '-t' '\$0:@2.%1'"))
            assertTrue(command.contains("mouse_any_flag},1") && command.contains("mouse_sgr_flag},1"))
            assertTrue(command.contains("__TMUX_ANDROID_MOUSE_REFUSED__") && command.contains("$up $up"))
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n", "")
        }.wheel(pane, cell, 2)
        assertEquals(1, commands)
    }

    @Test fun windowCaptureStartsAtTheFirstVisibleRow() {
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        val tmux = Tmux { command ->
            assertTrue(command.contains("capture-pane -p -e -N -S 0"))
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\nvisible\n", "")
        }
        assertEquals("visible", tmux.capture(pane, styled = true, visibleOnly = true))
    }

    @Test fun feedsRawCommandsAsDataToAProtectedTargetAndPreservesParseErrors() {
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        val tmux = Tmux { wire ->
            assertTrue(wire.startsWith("printf '%s\\n' 'display-message -p '\\''#{pane_id}'\\''' | LC_ALL=C tmux -u "))
            assertTrue(wire.contains("'if-shell' '-F' '-t' '\$0:@2.%1'"))
            assertTrue(wire.contains(" ; source-file -t '\\''\$0:@2.%1'\\'' -"))
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n%1\n", "")
        }
        assertEquals("%1", tmux.runWindowCommand(pane, " : display-message -p '#{pane_id}' "))
        val error = Tmux { CommandResult(1, "__TMUX_ANDROID_TARGET_OK__\n-:1: unknown command: oops\n", "") }
        assertEquals("-:1: unknown command: oops", assertThrows(TmuxError::class.java) {
            error.runWindowCommand(pane, "oops")
        }.message)
    }

    @Test fun managementShortcutsTargetTheChosenSessionAndPane() {
        val commands = mutableListOf<String>()
        val tmux = Tmux { wire ->
            commands += wire
            val output = if (wire.contains("new-window")) "4\n" else ""
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n$output", "")
        }
        val pane = PaneRef("100:200", "\$3", "@2", "%1")
        assertEquals("Created window 4 in this session.", tmux.newWindow(pane))
        tmux.split(pane, sideBySide = true)
        tmux.split(pane, sideBySide = false)
        tmux.toggleZoom(pane)

        assertTrue(commands.all { it.contains("'if-shell' '-F' '-t' '\$3:@2.%1'") })
        assertTrue(commands[0].contains("new-window -d -P -F") && commands[0].contains(" -t '\\''\$3:'\\''"))
        assertTrue(commands[1].contains("split-window -d -h -t '\\''\$3:@2.%1'\\''"))
        assertTrue(commands[2].contains("split-window -d -v -t '\\''\$3:@2.%1'\\''"))
        assertTrue(commands[3].contains("resize-pane -Z -t '\\''\$3:@2.%1'\\''"))
    }

    @Test fun movesAWindowAcrossNeighborsAndKeepsTheOtherWindowsInOrder() {
        val windows = listOf("@1", "@2", "@3", "@4")
        assertEquals(listOf("@2", "@3", "@4"), windowMoveSteps(windows, "@1", "@4"))
        assertEquals(listOf("@3", "@2"), windowMoveSteps(windows, "@4", "@2"))
        assertTrue(windowMoveSteps(windows, "@2", "@2").isEmpty())
        assertTrue(windowMoveSteps(windows, "@5", "@2").isEmpty())
    }

    @Test fun dragCommandsAreScopedAndRefuseAStaleWindowOrder() {
        val wires = mutableListOf<String>()
        val tmux = Tmux { wire ->
            wires += wire
            val result = if (wire.contains("list-windows")) "@1:0\n@2:1\n@3:0\n" else ""
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n$result", "")
        }
        val pane = PaneRef("100:200", "\$3", "@2", "%1")
        val move = WindowCommand.ReorderWindows(listOf("@1", "@2", "@3"), "@1", "@3")
        assertEquals("Windows reordered.", tmux.manageWindow(pane, move))
        assertEquals(2, wires.size)
        assertTrue(wires[1].indexOf("-t '\\''\$3:@2'\\''") < wires[1].indexOf("-t '\\''\$3:@3'\\''"))
        assertEquals(2, Regex("swap-window -d").findAll(wires[1]).count())
        assertTrue(wires[1].contains("select-window -t"))
        assertThrows(TmuxError::class.java) { tmux.manageWindow(pane, move.copy(order = move.order.reversed())) }
        assertEquals(3, wires.size) // Only the read, no swaps after detecting the stale order.

        val other = pane.copy(pane = "%2")
        assertEquals("Panes swapped.", tmux.manageWindow(pane, WindowCommand.SwapPanes(other)))
        assertTrue(wires.last().contains("swap-pane -d -Z -s '\\''\$3:@2.%1'\\'' -t '\\''\$3:@2.%2'\\''"))
        assertThrows(IllegalArgumentException::class.java) {
            tmux.manageWindow(pane, WindowCommand.SwapPanes(other.copy(window = "@3")))
        }
        assertEquals(4, wires.size)
    }

    @Test fun closeActionsKeepTheExactServerAndTargetScope() {
        val commands = mutableListOf<String>()
        val tmux = Tmux { wire ->
            commands += wire
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n", "")
        }
        val pane = PaneRef("100:200", "\$3", "@2", "%1")
        assertEquals("Pane closed.", tmux.manageWindow(pane, WindowCommand.Close(CloseTarget.PANE)))
        assertEquals("Window closed.", tmux.manageWindow(pane, WindowCommand.Close(CloseTarget.WINDOW)))
        assertEquals("Session closed.", tmux.manageWindow(pane, WindowCommand.Close(CloseTarget.SESSION)))
        assertTrue(commands.all { it.contains("'if-shell' '-F' '-t' '\$3:@2.%1'") &&
            it.contains("#{==:#{pid}:#{start_time},100:200}") })
        val targets = listOf("\$3:@2.%1", "\$3:@2", "\$3")
        CloseTarget.entries.zip(targets).forEachIndexed { index, (kind, target) ->
            assertTrue(commands[index].contains("kill-${kind.label} -t '\\''$target'\\'''"))
        }
        val stale = Tmux { CommandResult(0, "__TMUX_ANDROID_TARGET_GONE__\n", "") }
        assertThrows(PaneGone::class.java) { stale.manageWindow(pane, WindowCommand.Close(CloseTarget.WINDOW)) }
    }

    @Test fun breakPaneAndSessionRenameUseExplicitTargets() {
        val commands = mutableListOf<String>()
        val tmux = Tmux { wire ->
            commands += wire
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n", "")
        }
        val pane = PaneRef("100:200", "\$3", "@2", "%1")
        tmux.manageWindow(pane, WindowCommand.BreakPane)
        tmux.manageWindow(pane, WindowCommand.RenameSession("work bench"))
        assertTrue(commands[0].contains("break-pane -d -s '\\''\$3:@2.%1'\\'' -t '\\''\$3:'\\''"))
        assertTrue(commands[1].contains("rename-session -t '\\''\$3'\\'' -- '\\''work bench'\\''"))
    }

    @Test fun layoutPresetsAndMovesUseExactTargetsWithoutReplacingWindows() {
        val commands = mutableListOf<String>()
        val tmux = Tmux { wire ->
            commands += wire
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n", "")
        }
        val source = PaneRef("100:200", "\$3", "@2", "%1")
        val destination = PaneRef("100:200", "\$4", "@8", "%9")
        tmux.manageWindow(source, WindowCommand.ChooseLayout(LayoutPreset.EVEN_VERTICAL))
        tmux.manageWindow(source, WindowCommand.MovePane(destination))
        tmux.manageWindow(source, WindowCommand.MoveWindow(destination))
        assertTrue(commands.all { it.contains("'if-shell' '-F' '-t' '\$3:@2.%1'") })
        assertTrue(commands[0].contains("select-layout -t '\\''\$3:@2.%1'\\'' even-vertical"))
        assertTrue(commands[1].contains("join-pane -d -f -v -s '\\''\$3:@2.%1'\\'' -t '\\''\$4:@8.%9'\\''"))
        assertTrue(commands[2].contains("move-window -d -s '\\''\$3:@2'\\'' -t '\\''\$4:'\\''"))
        assertThrows(IllegalArgumentException::class.java) {
            tmux.manageWindow(source, WindowCommand.MovePane(destination.copy(window = source.window)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            tmux.manageWindow(source, WindowCommand.MoveWindow(destination.copy(session = source.session)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            tmux.manageWindow(source, WindowCommand.MoveWindow(destination.copy(server = "100:201")))
        }
        assertEquals(3, commands.size)
    }

    @Test fun commandInputMustBeOneLineAndNonempty() {
        val tmux = Tmux { error("must not dispatch") }
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        for (input in listOf(":", "display-message A\ndisplay-message B", "x\u001b")) {
            assertThrows(IllegalArgumentException::class.java) { tmux.runWindowCommand(pane, input) }
        }
    }

    @Test fun rejectsControlCharactersBeforeSending() {
        val tmux = Tmux { error("must not dispatch") }
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        assertThrows(IllegalArgumentException::class.java) { tmux.send(pane, "yes\nno") }
        assertThrows(IllegalArgumentException::class.java) { tmux.send(pane, "text\u001b", appendEnter = false) }
    }

    @Test fun multilineDraftIsExactStdinAndRequiresBracketedPasteAtDispatch() {
        val tmux = Tmux { command ->
            assertTrue(command.startsWith("printf '%s' ' one '\\''quote'\\''\n\tπ\n' | LC_ALL=C tmux -u "))
            val buffer = Regex("load-buffer -b (tmux-remote-[a-f0-9-]+) -").find(command)!!.groupValues[1]
            assertTrue(command.indexOf("load-buffer") < command.indexOf("bracket_paste_flag"))
            assertTrue(command.contains("#{==:#{pane_in_mode},0}") && command.contains("#{==:#{pane_input_off},0}"))
            assertTrue(command.contains("paste-buffer -p -r -d -b $buffer"))
            assertTrue(command.contains("delete-buffer -b $buffer"))
            assertTrue(command.contains("'if-shell' '-F' '-t' '\$0:@2.%1'") && !command.contains("send-keys"))
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n", "")
        }
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        tmux.send(pane, " one 'quote'\r\n\tπ\r", appendEnter = false)
    }

    @Test fun refusedMultilinePasteReportsFailureInsteadOfSendingRawNewlines() {
        val tmux = Tmux { CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n__TMUX_ANDROID_PASTE_REFUSED__\n", "") }
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        val error = assertThrows(TmuxError::class.java) { tmux.send(pane, "first\nsecond", appendEnter = false) }
        assertTrue(error.message.orEmpty().contains("Nothing was sent"))
    }

    @Test fun trackedDraftReportsProgramBeforeInputWithoutPressingEnter() {
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        val commands = mutableListOf<String>()
        val tmux = Tmux { wire ->
            commands += wire
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\nzsh\n", "")
        }
        assertEquals(DraftDispatch("zsh"), tmux.sendDraft(pane, "one line"))
        assertEquals(DraftDispatch("zsh"), tmux.sendDraft(pane, "two\nlines"))
        assertTrue(commands[0].indexOf("pane_current_command") in 0 until commands[0].indexOf("send-keys"))
        assertFalse(commands[0].contains("Enter"))
        assertTrue(commands[1].indexOf("bracket_paste_flag") < commands[1].indexOf("pane_current_command"))
        assertTrue(commands[1].indexOf("pane_current_command") < commands[1].indexOf("paste-buffer"))
    }

    @Test fun groupedSingleLineDraftPrefersPasteAndDoesNotOfferUndoAfterTypingFallback() {
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        val ok = "__TMUX_ANDROID_TARGET_OK__\n"
        val stdout = ArrayDeque(listOf(ok + "zsh\n", ok + "__TMUX_ANDROID_TYPED_WITHOUT_UNDO__\n",
            ok + "__TMUX_ANDROID_PASTE_REFUSED__\n"))
        val tmux = Tmux { command ->
            assertTrue(command.startsWith("printf '%s' 'long one line' |"))
            assertTrue(command.contains("bracket_paste_flag") && command.contains("paste-buffer -p -r -d"))
            assertEquals(2, Regex(Regex.escape("#{==:#{pane_current_command},zsh}")).findAll(command).count())
            assertEquals(1, Regex("send-keys").findAll(command).count())
            assertFalse(command.contains("Enter"))
            CommandResult(0, stdout.removeFirst(), "")
        }
        assertEquals(DraftDispatch("zsh"), tmux.sendDraft(pane, "long one line", groupedProgram = "zsh"))
        assertEquals(DraftDispatch(null, typedWithoutUndo = true), tmux.sendDraft(pane, "long one line", groupedProgram = "zsh"))
        assertThrows(TmuxError::class.java) { tmux.sendDraft(pane, "long one line", groupedProgram = "zsh") }
        assertThrows(IllegalArgumentException::class.java) { tmux.sendDraft(pane, "long one line", groupedProgram = "zsh,#{}") }
    }

    @Test fun groupedMultilineNeverFallsBackToRawKeys() {
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        val tmux = Tmux { command ->
            assertTrue(command.contains("#{==:#{pane_current_command},bash}"))
            assertTrue(command.contains("paste-buffer -p -r -d"))
            assertFalse(command.contains("send-keys") || command.contains("TYPED_WITHOUT_UNDO"))
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n__TMUX_ANDROID_PASTE_REFUSED__\n", "")
        }
        assertThrows(TmuxError::class.java) { tmux.sendDraft(pane, "one\ntwo", groupedProgram = "bash") }
    }

    @Test fun withdrawSendsOneKeyOnlyForTheSameProgramAndAcceptingPane() {
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        val key = requireNotNull(PaneUndoKey.parse("Ctrl+_"))
        var calls = 0
        val tmux = Tmux { wire ->
            calls++
            assertTrue(wire.contains("'if-shell' '-F' '-t' '\$0:@2.%1' '#{==:#{pid}:#{start_time},100:200}'"))
            assertTrue(wire.contains("#{==:#{pane_current_command},zsh}"))
            assertTrue(listOf("pane_in_mode", "pane_dead", "pane_input_off").all { wire.contains("#{==:#{$it},0}") })
            assertTrue(wire.contains("C-_"))
            assertEquals(1, Regex("send-keys").findAll(wire).count())
            assertFalse(wire.contains("BSpace") || wire.contains("Enter"))
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n__TMUX_ANDROID_UNDO_REFUSED__\n", "")
        }
        assertThrows(TmuxError::class.java) { tmux.withdrawDraft(pane, "zsh", key) }
        assertThrows(IllegalArgumentException::class.java) { tmux.withdrawDraft(pane, "name,#{}", key) }
        assertEquals(1, calls)
    }

    @Test fun vimWithdrawSendsTheInsertModeShortcutInOneGuardedCommand() {
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        var calls = 0
        val tmux = Tmux { wire ->
            calls++
            assertTrue(wire.contains("#{==:#{pane_current_command},nvim}"))
            assertTrue(wire.contains("C-o u"))
            assertEquals(1, Regex("send-keys").findAll(wire).count())
            assertFalse(wire.contains("Escape") || wire.contains("Enter"))
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n", "")
        }
        tmux.withdrawDraft(pane, "nvim", requireNotNull(PaneUndoKey.parse("Ctrl+O u")))
        assertEquals(1, calls)
    }

    @Test fun modifiersAreSentAsPartOfOneTargetedKey() {
        val commands = mutableListOf<String>()
        val tmux = Tmux { command ->
            commands += command
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n", "")
        }
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        tmux.press(pane, PaneKey.ENTER, PaneModifier.CTRL)
        tmux.press(pane, PaneKey.ESCAPE, PaneModifier.ALT)
        tmux.press(pane, PaneKey.ENTER, PaneModifier.SHIFT)
        assertEquals(listOf("C-Enter", "M-Escape", "S-Enter"), commands.map {
            assertTrue(it.contains("'if-shell' '-F' '-t' '\$0:@2.%1'"))
            assertEquals(1, Regex("send-keys").findAll(it).count())
            Regex(" ([CMS]-\\w+)' '").find(it)?.groupValues?.get(1)
        })
    }

    @Test fun keyMacroDispatchesOneGuardedOrderedSequence() {
        val commands = mutableListOf<String>()
        val tmux = Tmux { command ->
            commands += command
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n", "")
        }
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        tmux.runKeyMacro(pane, PaneKeyMacro.parse(":esc i send enter ctrl+enter"))
        val command = commands.single()
        val target = "'\\''\$0:@2.%1'\\''"
        assertTrue(command.contains("'if-shell' '-F' '-t' '\$0:@2.%1' '#{==:#{pid}:#{start_time},100:200}'"))
        assertTrue(command.contains("send-keys -t $target Escape ; send-keys -t $target -l -- '\\''i'\\'' ; " +
            "send-keys -t $target Enter ; send-keys -t $target C-Enter"))
    }

    @Test fun directTextAndBackspaceAreGuardedAndDispatchedInOrder() {
        val commands = mutableListOf<String>()
        val tmux = Tmux { command ->
            commands += command
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n", "")
        }
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        tmux.sendInputSteps(pane, listOf(MacroStep.Type(" "), MacroStep.Key(PaneKey.BACKSPACE), MacroStep.Key(PaneKey.LEFT)))
        val target = "'\\''\$0:@2.%1'\\''"
        assertTrue(commands.single().contains("send-keys -t $target -l -- '\\'' '\\'' ; send-keys -t $target BSpace ; send-keys -t $target Left"))
        assertThrows(IllegalArgumentException::class.java) {
            tmux.sendInputSteps(pane, listOf(MacroStep.Type("not\na key")))
        }
        assertEquals(1, commands.size)
    }

    @Test fun directModifiersAndTabUseTmuxKeyNamesNotLiteralText() {
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        val target = "'\\''\$0:@2.%1'\\''"
        val tmux = Tmux { command ->
            assertTrue(command.contains(listOf("Tab", "BTab", "C-Enter", "C-c", "M-b", "-l -- '\\''Z'\\''")
                .joinToString(" ; ") { "send-keys -t $target $it" }))
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n", "")
        }
        tmux.sendInputSteps(pane, listOf(MacroStep.Key(PaneKey.TAB), MacroStep.Key(PaneKey.TAB, PaneModifier.SHIFT),
            MacroStep.Key(PaneKey.ENTER, PaneModifier.CTRL), MacroStep.ModifiedLetter('C', PaneModifier.CTRL),
            MacroStep.ModifiedLetter('b', PaneModifier.ALT), MacroStep.ModifiedLetter('z', PaneModifier.SHIFT)))
    }

    @Test fun staleKeyMacroDoesNotRetryAgainstAnotherPane() {
        var calls = 0
        val tmux = Tmux { calls++; CommandResult(0, "__TMUX_ANDROID_TARGET_GONE__\n", "") }
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        assertThrows(PaneGone::class.java) { tmux.runKeyMacro(pane, PaneKeyMacro.parse(":i send")) }
        assertEquals(1, calls)
    }

    @Test fun focusedCaptureCanPreserveTrailingGridRows() {
        val tmux = Tmux { CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\nedit\n\n\n", "") }
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        assertEquals("edit\n\n\n", tmux.capture(pane, styled = true, preserveRows = true))
        assertEquals("edit", tmux.capture(pane, styled = true))
    }

    @Test fun focusedOutputCapturesCursorAndGridInOneCommand() {
        var commands = 0
        val tmux = Tmux { command ->
            commands++
            assertTrue(command.contains("#{cursor_flag}\t#{cursor_x}\t#{cursor_y}"))
            assertTrue(command.contains("capture-pane -p -e -N -S -160"))
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n__TMUX_ANDROID_CURSOR__\t1\t6\t2\t80\t3\t0\t1\t1\t0\nhistory\nedit\n\n\n", "")
        }
        val snapshot = tmux.captureFocused(PaneRef("100:200", "\$0", "@2", "%1"))
        assertEquals(listOf("history", "edit", "", ""), snapshot.rows.map { it.text })
        assertEquals(PaneCursor(6, 0), snapshot.cursor)
        assertTrue(snapshot.sgrMouse)
        assertEquals(1, commands)
    }

    @Test fun distinguishesLiteralTypingFromStandaloneKeysAndCombinedSend() {
        val commands = mutableListOf<String>()
        val tmux = Tmux { command ->
            commands += command
            CommandResult(0, "__TMUX_ANDROID_TARGET_OK__\n", "")
        }
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        tmux.send(pane, "Escape", appendEnter = false)
        tmux.press(pane, PaneKey.ESCAPE)
        tmux.press(pane, PaneKey.ENTER)
        tmux.press(pane, PaneKey.CTRL_ENTER)
        tmux.send(pane, "reply")

        assertTrue(commands.all { it.contains("'if-shell' '-F' '-t' '\$0:@2.%1'") &&
            it.contains("#{==:#{pid}:#{start_time},100:200}") })
        assertEquals(listOf(1, 1, 1, 1, 2), commands.map { Regex("send-keys").findAll(it).count() })
        assertTrue(commands[0].contains(" -l -- "))
        assertTrue(commands[1].contains(" Escape' '") && !commands[1].contains(" -l "))
        assertTrue(commands[2].contains(" Enter' '") && !commands[2].contains(" -l "))
        assertTrue(commands[3].contains(" C-Enter' '") && !commands[3].contains(" -l ") && !commands[3].contains(" Enter"))
        assertTrue(commands[4].contains(" -l -- ") && commands[4].contains(" Enter' '"))
    }
}
