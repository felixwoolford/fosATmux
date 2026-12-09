package dev.tmuxremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowPreviewTest {
    private val left = pane("@1", "%0", 0, 0, 59)
    private val right = pane("@1", "%1", 1, 60, 60)
    private val other = pane("@2", "%2", 0, 0, 120)

    @Test fun capturesOnlyTheSelectedWindowsPanesAndKeepsTheirGeometry() {
        val requested = mutableListOf<PaneRef>()
        val snapshot = loadWindowPreview(left.ref.windowKey, listOf(other, right, left)) { ref ->
            requested += ref
            listOf(TerminalLine("visible ${ref.pane}"))
        } as WindowPreview.Ready

        assertEquals(listOf(left.ref, right.ref), requested)
        assertEquals(120, snapshot.columns)
        assertEquals(36, snapshot.rows)
        assertEquals(listOf(left, right), snapshot.tiles.map { it.pane })
        assertEquals(listOf("visible %0", "visible %1"), snapshot.tiles.map { it.lines.single().text })
    }

    @Test fun rejectsZoomedMissingOrInconsistentGeometryBeforeCapture() {
        val badWidth = right.copy(geometry = right.geometry.copy(windowWidth = 130))
        val zoomed = left.copy(geometry = left.geometry.copy(zoomed = true))
        for (listing in listOf(emptyList(), listOf(other), listOf(left, badWidth), listOf(zoomed, right))) {
            val result = loadWindowPreview(left.ref.windowKey, listing) { error("must not capture") }
            assertTrue(result is WindowPreview.Unavailable)
        }
    }

    @Test fun handlesAClosedPaneWithoutPublishingAPartialWindow() {
        val result = loadWindowPreview(left.ref.windowKey, listOf(left, right)) { ref ->
            if (ref == right.ref) throw PaneGone()
            listOf(TerminalLine("first"))
        }
        assertTrue(result is WindowPreview.Unavailable)
    }

    private fun pane(window: String, id: String, index: Int, left: Int, width: Int) =
        Pane(PaneRef("100:200", "\$0", window, id), "work", 0, "review", index, "sh",
            PaneGeometry(left, 0, width, 36, 120, 36, false))
}
