package dev.tmuxremote

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalTextTest {
    @Test fun preservesStyledBackgroundPaddingAndCarryAcrossLines() {
        val lines = parseTerminalSnapshot("\u001b[48;2;15;34;78mblock   \n   \u001b[49m  \n plain  \n \n")
        val block = TerminalStyle(background = 0x0F224E)
        assertEquals(listOf(
            TerminalLine("block   ", listOf(TerminalRun(0, 8, block))),
            TerminalLine("   ", listOf(TerminalRun(0, 3, block))),
            TerminalLine(" plain"),
        ), lines)
    }

    @Test fun colorsAndEmphasisCanBeSetAndResetIndependently() {
        val lines = parseTerminalSnapshot("\u001b[31;104;1;2;3;4:3;7;9mA\u001b[39;22;23;24;27;29mB\u001b[mC")
        assertEquals("ABC", lines.single().text)
        assertEquals(listOf(
            TerminalRun(0, 1, TerminalStyle(0xCD0000, 0x5C5CFF, bold = true, faint = true,
                italic = true, underline = true, inverse = true, strike = true)),
            TerminalRun(1, 2, TerminalStyle(background = 0x5C5CFF)),
        ), lines.single().runs)
    }

    @Test fun acceptsIndexedAndRgbColorEncodingsAndCountsUtf16Ranges() {
        val line = parseTerminalSnapshot("🟢\u001b[38;5;196mπ\u001b[38:2::12:34:56;48:5:244m日\u001b[0m!").single()
        assertEquals("🟢π日!", line.text)
        assertEquals(listOf(
            TerminalRun(2, 3, TerminalStyle(foreground = 0xFF0000)),
            TerminalRun(3, 4, TerminalStyle(foreground = 0x0C2238, background = 0x808080)),
        ), line.runs)
    }

    @Test fun discardsControlsWhileKeepingVisibleLinkLabelsAndNextLines() {
        val lines = parseTerminalSnapshot("a\u001b[2J\u001b]8;;https://example.invalid/path\u001b\\link\u001b]8;;\u0007b" +
            "\u001b]incomplete\n\u001b[123\nnext\u001b(B!")
        assertEquals(listOf(TerminalLine("alinkb"), TerminalLine(""), TerminalLine("next!")), lines)
    }

    @Test fun consumesUnsupportedAndInvalidColorPayloadsWithoutSpuriousEmphasis() {
        val line = parseTerminalSnapshot("\u001b[58;2;1;3;4mA\u001b[48;5;999;1mB\u001b[0;38;2;255;3mC").single()
        assertEquals("ABC", line.text)
        assertEquals(listOf(TerminalRun(1, 2, TerminalStyle(bold = true))), line.runs)
    }

    @Test fun plainOrEmptySnapshotsHaveNoStyleRuns() {
        assertEquals(listOf(TerminalLine("  hello"), TerminalLine(""), TerminalLine("world")),
            parseTerminalSnapshot("  hello   \r\n\nworld\r\n"))
        assertEquals(listOf(TerminalLine("")), parseTerminalSnapshot("\u001b[0m   \n"))
    }
}
