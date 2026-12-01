package dev.tmuxremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TmuxTest {
    @Test fun parsesListingWithWindowLinksAndLabels() {
        val geometry = "\t60\t0\t59\t24\t120\t24\t0\n"
        val listing = Tmux { CommandResult(0,
            "100:200\t\$0\treview room\t@2\t0\tcode; work\t%1\t0\tvim$geometry" +
                "100:200\t\$1\tshared_日本語\t@2\t4\tcode; work\t%1\t0\tvim$geometry", "") }.listPanes()
        assertEquals(listOf("\$0:@2.%1", "\$1:@2.%1"), listing.map { it.ref.target })
        assertEquals("shared_日本語", listing[1].sessionName)
        assertEquals("code; work", listing[0].windowName)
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

    @Test fun rejectsControlCharactersBeforeSending() {
        val tmux = Tmux { error("must not dispatch") }
        val pane = PaneRef("100:200", "\$0", "@2", "%1")
        assertThrows(IllegalArgumentException::class.java) { tmux.send(pane, "yes\nno") }
        assertThrows(IllegalArgumentException::class.java) { tmux.send(pane, "text\u001b") }
    }
}
