package dev.tmuxremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PaneKeyMacroTest {
    @Test fun insertMacroAddsEnterOnlyWhenRequested() {
        assertEquals(listOf(MacroStep.Type("i")), PaneKeyMacro.parse(" :i send ").steps)
        assertEquals(listOf(MacroStep.Type("i"), MacroStep.Key(PaneKey.ENTER)), PaneKeyMacro.parse(":i send enter").steps)
    }

    @Test fun acceptsQuotedTextAndStandaloneOrModifiedKeysInOrder() {
        val macro = PaneKeyMacro.parse(":esc \"say \\\"hello\\\" \\\\ π\" send Ctrl+Enter alt+esc")
        assertEquals(listOf(
            MacroStep.Key(PaneKey.ESCAPE), MacroStep.Type("say \"hello\" \\ π"),
            MacroStep.Key(PaneKey.ENTER, PaneModifier.CTRL), MacroStep.Key(PaneKey.ESCAPE, PaneModifier.ALT),
        ), macro.steps)
        assertEquals(listOf(MacroStep.Type("enter")), PaneKeyMacro.parse(":enter send").steps)
    }

    @Test fun rejectsNonMacrosInvalidSyntaxAndControlCharacters() {
        for (line in listOf("/model", ":", ":send", ":i", ":i send; enter", ":\"missing send", ":\"\" send",
            ":\"i\"send", ":ctrl+shift+enter", ":i\tsend", ":i send\nenter", ":i\u001b send")) {
            assertThrows(line, IllegalArgumentException::class.java) { PaneKeyMacro.parse(line) }
        }
    }

    @Test fun boundsSizeAndNumberOfActions() {
        assertThrows(IllegalArgumentException::class.java) { PaneKeyMacro.parse(":" + "x".repeat(1000) + " send") }
        assertThrows(IllegalArgumentException::class.java) { PaneKeyMacro.parse(":" + "esc ".repeat(17)) }
        assertEquals(16, PaneKeyMacro.parse(":" + "esc ".repeat(16)).steps.size)
    }
}
