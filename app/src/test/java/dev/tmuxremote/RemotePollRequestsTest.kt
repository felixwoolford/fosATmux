package dev.tmuxremote

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
}
