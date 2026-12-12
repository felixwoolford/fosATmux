package dev.tmuxremote

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TmuxPaneEventsTest {
    private val target = PaneRef("100:200", "\$0", "@2", "%1")
    private val attach = "%begin 1 1 0\n%end 1 1 0\n%session-changed \$0 test\n"
    private val configured = "%begin 1 2 1\n%end 1 2 1\n"
    private val commands = ByteArrayOutputStream()

    private fun reader(text: String) = TmuxPaneEvents(ByteArrayInputStream(text.toByteArray()), commands, target)

    @Test fun watchesOnlyTargetAndMutesNewPanesWithoutReadingTheirPayload() {
        val feed = reader(attach + configured + "%extended-output %9 0 : " + "x".repeat(20_000) + "\n" +
            "%begin 2 3 1\n%end 2 3 1\n%output %1 first\\012second\n")
        feed.subscribe(setOf("%1", "%2"))
        feed.awaitChange()
        assertEquals("refresh-client -f '!no-output' -A '%2:off'\nrefresh-client -A '%9:off'\n", commands.toString())
        assertThrows(IOException::class.java) { feed.awaitChange() }
    }

    @Test fun waitsForRealSetupReplyAndIgnoresOutputShapedCommandText() {
        val feed = reader(attach + "%begin 1 2 0\n%output %1 not-a-notification\n%end 1 2 0\n" + configured +
            "%begin 2 5 0\n%output %1 ignored\n%end 2 5 0\n%layout-change @8 unrelated\n%layout-change @2 changed\n")
        feed.subscribe(emptySet())
        feed.awaitChange()
        assertThrows(IOException::class.java) { feed.awaitChange() }
    }

    @Test fun refusedSetupWrongSessionAndPauseFallBack() {
        assertThrows(IOException::class.java) {
            reader(attach + "%begin 1 2 1\nunknown flag\n%error 1 2 1\n").subscribe(emptySet())
        }
        assertThrows(IOException::class.java) {
            reader("%session-changed \$8 wrong\n").subscribe(emptySet())
        }
        val feed = reader(attach + configured + "%pause %1\n")
        feed.subscribe(emptySet())
        assertThrows(IOException::class.java) { feed.awaitChange() }
    }

    @Test fun detachedEventsWakeOncePerGenerationIncludingOutputBetweenWaits() {
        // Start at 7, get an activity wake at 8, then re-arm at 12 (several missed pulses).
        val feed = detached("7", "8", "12", "12", "13")
        feed.awaitReady()
        repeat(3) { feed.awaitChange() }
        assertThrows(IOException::class.java) { feed.awaitChange() }
    }

    @Test fun detachedEventsDistinguishUnsupportedHostFromStaleTargetOrInvalidStream() {
        assertThrows(PaneWaitUnsupported::class.java) { detached(PANE_EVENTS_UNSUPPORTED).awaitReady() }
        listOf(PANE_EVENTS_STALE, "invalid").forEach { line ->
            val failure = assertThrows(IOException::class.java) { detached(line).awaitReady() }
            assertFalse(failure is PaneWaitUnsupported)
        }
    }

    @Test fun detachedCommandChecksServerAndFiltersPaneEventsWithoutAttachingOrChangingSettings() {
        val command = detachedPaneEventsCommand(target)
        assertTrue(command.startsWith("exec sh -c "))
        assertTrue(command.contains("#{==:#{pid}:#{start_time},100:200}"))
        assertTrue(command.contains("#{==:#{pane},%1}"))
        assertTrue(command.contains("wait-for -E -F"))
        assertTrue(command.contains("pane-activity"))
        assertEquals(2, Regex(PANE_GENERATION_PREFIX).findAll(command).count())
        listOf("attach-session", "set-hook", "pipe-pane", "refresh-client", "tmux -u -N -C").forEach {
            assertFalse(command.contains(it))
        }
    }

    private fun detached(vararg messages: String): DetachedPaneEvents = DetachedPaneEvents(ByteArrayInputStream(
        messages.joinToString("\n", postfix = "\n") { if (it.startsWith("__")) it else PANE_GENERATION_PREFIX + it }.toByteArray()
    ))

    @Test fun observerAttachesOnlyAfterCheckingServerAndDoesNotSetSizeOrUpdateEnvironment() {
        val command = paneEventsCommand(target)
        assertTrue(command.startsWith("LC_ALL=C exec tmux -u -N -C 'if-shell' '-F' '-t' '\$0:@2.%1'"))
        assertTrue(command.contains("#{==:#{pid}:#{start_time},100:200}"))
        assertTrue(command.contains("attach-session -E -f ignore-size,no-output,pause-after=1"))
        assertFalse(command.contains("refresh-client"))
    }
}
