package dev.tmuxremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaneUndoKeyTest {
    @Test fun acceptsOneKnownKeyOrChord() {
        assertEquals(listOf("C-_"), PaneUndoKey.parse(" Ctrl+_ ")?.tmuxKeys)
        assertEquals(listOf("C--"), PaneUndoKey.parse("Ctrl+-")?.tmuxKeys)
        assertEquals("Ctrl+Z", PaneUndoKey.parse("ctrl+z")?.label)
        assertEquals(listOf("M-u"), PaneUndoKey.parse("Alt+U")?.tmuxKeys)
        assertEquals(listOf("u"), PaneUndoKey.parse("u")?.tmuxKeys)
    }

    @Test fun presetsUseTheSameShortcutParserAsCustomInput() {
        assertEquals(listOf(listOf("C-_"), listOf("C--"), listOf("C-o", "u"), listOf("C-_")), PaneUndoPreset.entries.map {
            PaneUndoKey.parse(it.shortcut)?.tmuxKeys
        })
    }

    @Test fun onlyTerminalCliEnablesGroupedSendByDefault() {
        assertEquals(listOf(PaneUndoPreset.CLI), PaneUndoPreset.entries.filter { it.groupSend })
    }

    @Test fun groupedDraftSendDefaultsToShellProgramsOnly() {
        listOf("bash", "zsh", "fish", "-zsh", "sh", "ksh").forEach { assertTrue(groupDraftSendByDefault(it)) }
        listOf("vim", "nvim", "claude", "pi", "node", "ssh", "", null).forEach { assertFalse(groupDraftSendByDefault(it)) }
    }

    @Test fun rejectsUnrecognisedSequencesSubmitKeysAndTmuxSyntax() {
        listOf("", "Ctrl+Enter", "Esc u", "Ctrl+O U", "Ctrl+O u x", "u;", "Ctrl+u\nAlt+u", "Alt+Ctrl+u", "U", "send-keys C-u").forEach {
            assertNull(PaneUndoKey.parse(it))
        }
    }
}
