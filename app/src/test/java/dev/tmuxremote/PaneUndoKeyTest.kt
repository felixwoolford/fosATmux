package dev.tmuxremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaneUndoKeyTest {
    @Test fun acceptsOneKnownKeyOrChord() {
        assertEquals("C-_", PaneUndoKey.parse(" Ctrl+_ ")?.tmuxName)
        assertEquals("C--", PaneUndoKey.parse("Ctrl+-")?.tmuxName)
        assertEquals("Ctrl+Z", PaneUndoKey.parse("ctrl+z")?.label)
        assertEquals("M-u", PaneUndoKey.parse("Alt+U")?.tmuxName)
        assertEquals("u", PaneUndoKey.parse("u")?.tmuxName)
    }

    @Test fun presetsUseTheSameKeyParserAsCustomInput() {
        assertEquals(listOf("C-_", "C--", "u", "C-_"), PaneUndoPreset.entries.map {
            PaneUndoKey.parse(it.shortcut)?.tmuxName
        })
    }

    @Test fun rejectsSequencesSubmitKeysAndTmuxSyntax() {
        listOf("", "Ctrl+Enter", "Esc u", "u;", "Ctrl+u\nAlt+u", "Alt+Ctrl+u", "U", "send-keys C-u").forEach {
            assertNull(PaneUndoKey.parse(it))
        }
    }
}
