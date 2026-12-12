package dev.tmuxremote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaneWheelGestureTest {
    @Test fun sendsBeforeReleaseAndCoalescesWhileABatchIsInFlight() = runBlocking {
        val calls = Channel<Int>(Channel.UNLIMITED)
        val firstAcknowledged = CompletableDeferred<Unit>()
        val gesture = PaneWheelGesture(this) { steps ->
            calls.send(steps)
            firstAcknowledged.await()
            true
        }
        try {
            gesture.move(1)
            assertEquals(1, withTimeout(1_000) { calls.receive() })
            // Simulate several events while SSH is busy, then reverse while still dragging.
            repeat(20) { gesture.move(1) }
            gesture.move(-2)
            firstAcknowledged.complete(Unit)
            assertEquals(-2, withTimeout(1_000) { calls.receive() })
        } finally {
            gesture.discard()
        }
    }

    @Test fun aNormalLiftKeepsOneBoundedTailAndCancelDropsIt() = runBlocking {
        val normal = WheelBatches()
        repeat(20) { normal.offer(1) }
        normal.finish()
        normal.offer(-2)
        assertEquals(4, normal.next())
        assertNull(normal.next())

        val cancelled = WheelBatches()
        cancelled.offer(-3)
        cancelled.discard()
        assertNull(cancelled.next())
    }
}
