package dev.tmuxremote

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemotePollRequestsTest {
    private val target = PaneEchoTarget(2, PaneRef("100:200", "\$0", "@2", "%1"))

    @Test fun acknowledgedInputWakesAnIdlePollWithoutWaitingForItsTimer() = runBlocking {
        val requests = RemotePollRequests()
        val before = requests.latest
        val idleReader = async(start = CoroutineStart.UNDISPATCHED) { requests.waitForNext(before, 30_000) }
        assertFalse(idleReader.isCompleted)
        requests.wake(target)
        withTimeout(1_000) { idleReader.await() }
        assertEquals(target, requests.latest.echo)
    }

    @Test fun changesWhileReadingAreNotLostAndNavigationSupersedesAnEcho() = runBlocking {
        val requests = RemotePollRequests()
        val inFlight = requests.latest
        requests.wake(target)
        requests.wake()
        withTimeout(1_000) { requests.waitForNext(inFlight, 30_000) }
        assertEquals(2, requests.latest.sequence)
        assertNull(requests.latest.echo)
    }

    @Test fun repeatedInputToTheSamePaneStillWakesTheReader() = runBlocking {
        val requests = RemotePollRequests()
        requests.wake(target)
        val first = requests.latest
        requests.wake(target)
        withTimeout(1_000) { requests.waitForNext(first, 30_000) }
        assertEquals(target, requests.latest.echo)
        assertEquals(first.sequence + 1, requests.latest.sequence)
    }

    @Test fun healthyIdleFeedOnlyListsMetadataWhileMissingFeedAlsoCaptures() {
        val cadence = RemotePollCadence()
        cadence.didList(100)
        assertEquals(FULL_POLL_MS, cadence.next(100, focused = true, feed = true, dirty = false).waitMs)
        val idle = cadence.next(2_100, focused = true, feed = true, dirty = false)
        assertTrue(idle.list)
        assertFalse(idle.capture)
        assertTrue(cadence.next(2_100, focused = true, feed = false, dirty = false).capture)
        assertFalse(cadence.next(2_100, focused = false, feed = false, dirty = false).capture)
    }

    @Test fun outputCapturesPromptlyButBurstsWaitForTheNextSlot() {
        val cadence = RemotePollCadence()
        cadence.didList(100)
        assertTrue(cadence.next(500, focused = true, feed = true, dirty = true).capture)
        cadence.startingCapture(500, echo = false)
        val burst = cadence.next(540, focused = true, feed = true, dirty = true)
        assertFalse(burst.capture)
        assertEquals(60L, burst.waitMs)
        assertTrue(cadence.next(600, focused = true, feed = true, dirty = true).capture)
    }

    @Test fun inputIgnoresEventThrottleAndKeepsItsFollowUp() {
        val cadence = RemotePollCadence()
        cadence.didList(0)
        cadence.startingCapture(1_850, echo = false)
        assertTrue(cadence.next(1_900, focused = true, feed = true, dirty = false, echo = true).capture)
        cadence.startingCapture(1_900, echo = true)
        cadence.inputCaptured(1_900)
        assertEquals(100L, cadence.next(1_900, focused = true, feed = true, dirty = false).waitMs)
        assertTrue(cadence.next(2_000, focused = true, feed = true, dirty = false).list)
        cadence.didList(2_000)
        assertTrue(cadence.next(2_050, focused = true, feed = true, dirty = false).capture)
        cadence.startingCapture(2_050, echo = false)
        assertFalse(cadence.next(2_051, focused = true, feed = true, dirty = false).capture)
    }

    @Test fun aVanishedFocusTriggersImmediateReconciliation() {
        val cadence = RemotePollCadence()
        cadence.didList(100)
        assertFalse(cadence.next(101, focused = true, feed = true, dirty = false).list)
        cadence.requireFull()
        assertTrue(cadence.next(101, focused = true, feed = true, dirty = false).list)
    }

    @Test fun eventsCoalesceAndDoNotOverwriteInputOrReappearFromAnOldChannel() {
        val requests = RemotePollRequests()
        val old = PaneEventSubscription(target)
        requests.subscribed(old)
        requests.consume(old)
        requests.wake(target)
        requests.changed(old)
        val dirty = requests.latest
        requests.changed(old)
        assertEquals(dirty, requests.latest)
        assertEquals(target, dirty.echo)
        assertTrue(dirty.events!!.dirty)
        requests.consume(old)
        requests.changed(old) // Output during the capture must schedule another one.
        assertTrue(requests.latest.events!!.dirty)
        val replacement = PaneEventSubscription(target)
        requests.subscribed(replacement)
        requests.consume(replacement)
        requests.changed(old)
        requests.unsubscribed(old)
        assertEquals(RemotePollRequests.Events(replacement, false), requests.latest.events)
        requests.unsubscribed(replacement)
        assertNull(requests.latest.events)
    }
}
