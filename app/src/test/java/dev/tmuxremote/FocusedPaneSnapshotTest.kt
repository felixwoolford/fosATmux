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
