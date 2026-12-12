package dev.tmuxremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FontPinchTest {
    @Test fun parallelTravelLocksToWheelAndPreservesDirection() {
        val motion = TwoFingerMotion(8f)
        motion.move(0f, 4f, 0f, 1f)
        assertNull(motion.action)
        motion.move(2f, 54f, 2f, 1.03f)
        assertEquals(TwoFingerAction.WHEEL, motion.action)
        assertEquals(2, motion.takeWheelSteps(28f))
        assertEquals(0, motion.takeWheelSteps(28f)) // No repeat of the same movement.
        motion.move(0f, -114f, 22f, 1.3f)
        assertEquals(TwoFingerAction.WHEEL, motion.action)
        assertEquals(-4, motion.takeWheelSteps(28f))
        motion.move(0f, -1000f, 0f, 1f)
        assertEquals(-MAX_WHEEL_STEPS, motion.takeWheelSteps(28f))
        assertEquals(0, motion.takeWheelSteps(28f))
    }

    @Test fun respondsAtSlopThenCarriesFractionalTravelBetweenMoves() {
        val motion = TwoFingerMotion(8f)
        motion.move(0f, 7f, 0f, 1f)
        assertEquals(0, motion.takeWheelSteps(28f))
        motion.move(0f, 2f, 0f, 1f)
        assertEquals(1, motion.takeWheelSteps(28f))
        motion.move(0f, 20f, 0f, 1f)
        assertEquals(0, motion.takeWheelSteps(28f))
        motion.move(0f, 10f, 0f, 1f)
        assertEquals(1, motion.takeWheelSteps(28f))
        motion.move(0f, -29f, 0f, 1f)
        assertEquals(0, motion.takeWheelSteps(28f))
        motion.move(0f, -1f, 0f, 1f)
        assertEquals(-1, motion.takeWheelSteps(28f))
    }

    @Test fun changingSpreadLocksToPinchAndNeverSendsWheel() {
        val motion = TwoFingerMotion(8f)
        motion.move(1f, 0f, 4f, 1.1f)
        motion.move(2f, 6f, 8f, 1.1f)
        assertEquals(TwoFingerAction.PINCH, motion.action)
        assertEquals(1.21f, motion.zoom, 0.0001f)
        motion.move(0f, 90f, 0f, 1f)
        assertEquals(TwoFingerAction.PINCH, motion.action)
        assertEquals(0, motion.takeWheelSteps(28f))
    }

    @Test fun horizontalTravelDoesNotBecomeWheelInput() {
        val motion = TwoFingerMotion(8f)
        motion.move(45f, 15f, 0f, 1f)
        assertNull(motion.action)
        assertEquals(0, motion.takeWheelSteps(28f))
    }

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
