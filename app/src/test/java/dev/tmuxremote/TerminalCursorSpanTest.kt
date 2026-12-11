package dev.tmuxremote

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalCursorSpanTest {
    @Test fun locatesExistingGlyphsAndUnprintedCells() {
        assertEquals(TerminalCursorSpan(2, 3), terminalCursorSpan("abc", 2))
        assertEquals(TerminalCursorSpan(3, 4, 1), terminalCursorSpan("abc", 3))
        assertEquals(TerminalCursorSpan(8, 9, 6), terminalCursorSpan("abc", 8))
        assertEquals(TerminalCursorSpan(7, 8, 8), terminalCursorSpan("", 7))
    }

    @Test fun doesNotGuessAcrossTabsOrPadUnboundedColumns() {
        assertEquals(null, terminalCursorSpan("a\tb", 2))
        assertEquals(null, terminalCursorSpan("abc", 4096))
    }
}
