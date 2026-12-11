package dev.tmuxremote

import org.junit.Assert.assertEquals
import org.junit.Test

class FocusedPaneSnapshotTest {
    private fun capture(text: String) = FocusedPaneSnapshot(parseTerminalSnapshot(text, preserveRows = true))

    @Test fun keepsPhysicalRowsWithoutInventingAnExtraRowAtTheEnd() {
        val pane = capture("old\r\n\r\nnew\n\n\n")
        assertEquals(listOf("old", "", "new", "", ""), pane.rows.map { it.text })
        assertEquals(listOf(2, 3, 4), pane.displayRows().map { it.fromBottom })
        assertEquals(listOf("new", "", "old"), pane.displayRows().map { it.line.text })
        assertEquals(listOf(2), capture("\n\n\n").displayRows().map { it.fromBottom })
    }

    @Test fun visibleCursorKeepsAnOtherwiseBlankRowInTheDisplay() {
        val pane = capture("history\ncurrent\n\n\n")
        val withCursor = pane.copy(cursor = PaneCursor(12, 0))
        assertEquals(2, pane.bottomBlankRows)
        assertEquals(0, withCursor.bottomBlankRows)
        assertEquals(FocusedPaneRow(0, TerminalLine("")), withCursor.displayRows().first())
        assertEquals(2, withCursor.displayRows().first { it.line.text == "current" }.fromBottom)
    }

    @Test fun interpretsCursorInLiveGridRatherThanCountingHistoryRows() {
        assertEquals(PaneCursor(9, 2), PaneCursor.parse("1\t9\t1\t12\t4\t0", capturedRows = 70))
        assertEquals(PaneCursor(11, 2), PaneCursor.parse("1\t12\t1\t12\t4\t0", capturedRows = 70))
        assertEquals(null, PaneCursor.parse("0\t9\t1\t12\t4\t0", capturedRows = 70))
        assertEquals(null, PaneCursor.parse("1\t9\t1\t12\t4\t1", capturedRows = 70))
        assertEquals(null, PaneCursor.parse("1\t9\t1\t12\t4\t0", capturedRows = 3))
        assertEquals(null, PaneCursor.parse("1\t\t\t12\t4\t0", capturedRows = 70))
    }

    @Test fun changingBlankRowsBelowTheEditDoesNotChangeTheEditRowKey() {
        val before = capture("line one\nediting\n\n\n")
        val after = capture("line one\nedited!\n\nstatus\n")
        assertEquals(2, before.displayRows().first { it.line.text == "editing" }.fromBottom)
        assertEquals(2, after.displayRows().first { it.line.text == "edited!" }.fromBottom)
    }

    @Test fun pannedViewCanKeepItsAnchorWhenTheEditedRowBecomesBlank() {
        val before = capture("line one\nediting\n\n\n")
        val after = capture("line one\n\n\n\n")
        assertEquals(listOf(3), after.displayRows().map { it.fromBottom })
        assertEquals(FocusedPaneRow(2, TerminalLine("")), after.displayRows(before.bottomBlankRows).first())
    }
}
