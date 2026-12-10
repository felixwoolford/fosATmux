package dev.tmuxremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FontPinchTest {
    @Test fun smallPinchMovementsAccumulateWithoutRoundingAwayTheGesture() {
        val pinch = FontPinch(8)
        assertNull(pinch.resize(1.04f))
        assertEquals(9, pinch.resize(1.04f))
        assertEquals(7, pinch.resize(0.8f))
    }

    @Test fun pinchClampsAndCanReverseImmediatelyAtEitherLimit() {
        val pinch = FontPinch(14)
        assertEquals(MAX_TEXT_SIZE, pinch.resize(4f))
        assertEquals(11, pinch.resize(0.5f))
        assertEquals(MIN_TEXT_SIZE, pinch.resize(0.1f))
        assertEquals(12, pinch.resize(2f))
    }

    @Test fun ignoresInvalidScalesAndKeepsIndependentSizes() {
        val draft = FontPinch(8)
        val terminal = FontPinch(14)
        assertNull(draft.resize(Float.NaN))
        assertNull(draft.resize(0f))
        assertEquals(12, draft.resize(1.5f))
        assertEquals(14, terminal.size)
    }
}
