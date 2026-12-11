package dev.tmuxremote

import org.junit.Assert.assertEquals
import org.junit.Test

class PaneEditAnchorTest {
    private val line = PaneEditAnchor(fromBottom = 20, rowHeight = 20, lineCenter = 10, lineHeight = 20)

    @Test fun leavesAFullyVisibleLineInPlace() {
        assertEquals(null, line.scrollOffset(200, 4, 4, 20, 60))
    }

    @Test fun centersTheTappedLineIfTheKeyboardWouldHideIt() {
        assertEquals(-86, line.scrollOffset(200, 4, 4, null, null))
        assertEquals(-86, line.scrollOffset(200, 4, 4, 20, 180))
    }

    @Test fun anchorsTheTappedVisualLineInAWrappedRowNotJustTheRow() {
        val earlyLine = PaneEditAnchor(fromBottom = 20, rowHeight = 360, lineCenter = 50, lineHeight = 20)
        assertEquals(214, earlyLine.scrollOffset(200, 4, 4, 360, 10))
        assertEquals(null, earlyLine.scrollOffset(200, 4, 4, 360, -214))
    }
}
