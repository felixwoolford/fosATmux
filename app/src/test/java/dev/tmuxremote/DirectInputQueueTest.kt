package dev.tmuxremote

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectInputQueueTest {
    @Test fun preservesOrderAndCoalescesOnlyAdjacentText() = runBlocking {
        val queue = DirectInputQueue()
        val backspace = MacroStep.Key(PaneKey.BACKSPACE)
        listOf(MacroStep.Type("a"), MacroStep.Type(" "), backspace, MacroStep.Type("β"), MacroStep.Key(PaneKey.LEFT))
            .forEach { assertTrue(queue.offer(it)) }
        assertEquals(listOf(MacroStep.Type("a "), backspace, MacroStep.Type("β"), MacroStep.Key(PaneKey.LEFT)), queue.nextBatch())
    }

    @Test fun appliesModifiersToNamedKeysAndSingleLettersButNotPastes() {
        assertEquals(MacroStep.Key(PaneKey.TAB, PaneModifier.SHIFT), MacroStep.Key(PaneKey.TAB).withDirectModifier(PaneModifier.SHIFT))
        assertEquals(MacroStep.Key(PaneKey.ENTER, PaneModifier.CTRL), MacroStep.Key(PaneKey.ENTER).withDirectModifier(PaneModifier.CTRL))
        assertEquals(MacroStep.ModifiedLetter('c', PaneModifier.CTRL), MacroStep.Type("c").withDirectModifier(PaneModifier.CTRL))
        assertEquals(MacroStep.Key(PaneKey.CTRL_ENTER), MacroStep.Key(PaneKey.CTRL_ENTER).withDirectModifier(PaneModifier.ALT))
        assertNull(MacroStep.Type("cat").withDirectModifier(PaneModifier.CTRL))
        assertNull(MacroStep.Type("π").withDirectModifier(PaneModifier.CTRL))
        assertEquals(MacroStep.Type("cat"), MacroStep.Type("cat").withDirectModifier(null))
    }

    @Test fun discardsUnsentInputEvenIfTheBatchWasAlreadyForming() = runBlocking {
        val queue = DirectInputQueue()
        assertTrue(queue.offer(MacroStep.Type("a")))
        val batch = async(start = CoroutineStart.UNDISPATCHED) { queue.nextBatch() }
        queue.discard()
        assertNull(batch.await())
        assertFalse(queue.offer(MacroStep.Type("b")))
        assertNull(queue.nextBatch())
    }

    @Test fun doesNotExpandAnUnboundedQueue() {
        val queue = DirectInputQueue()
        repeat(64) { assertTrue(queue.offer(MacroStep.Type("a"))) }
        assertFalse(queue.offer(MacroStep.Key(PaneKey.ENTER)))
        queue.discard()
    }
}
