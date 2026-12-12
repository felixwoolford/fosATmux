package dev.tmuxremote

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

internal class FontPinch(val initialSize: Int) {
    private var scaled = initialSize.toFloat()
    var size = initialSize
        private set

    fun resize(zoom: Float): Int? {
        if (!zoom.isFinite() || zoom <= 0f) return null
        scaled = (scaled * zoom).coerceIn(MIN_TEXT_SIZE.toFloat(), MAX_TEXT_SIZE.toFloat())
        val next = scaled.roundToInt()
        if (next == size) return null
        size = next
        return next
    }
}

internal enum class TwoFingerAction { PINCH, WHEEL }

/** Lock to the first clear intent so a drag cannot also change the font size. */
internal class TwoFingerMotion(private val slop: Float) {
    private var horizontal = 0f
    private var vertical = 0f
    private var spread = 0f
    private var wheelStarted = false
    var action: TwoFingerAction? = null
        private set
    var zoom = 1f
        private set

    fun move(dx: Float, dy: Float, spreadChange: Float, zoomChange: Float) {
        horizontal += dx
        vertical += dy
        spread += spreadChange
        zoom *= zoomChange
        if (action != null) return
        val scale = abs(spread)
        val travel = maxOf(abs(horizontal), abs(vertical))
        action = when {
            scale >= slop && scale >= travel * 0.75f -> TwoFingerAction.PINCH
            abs(vertical) >= slop && abs(vertical) > abs(horizontal) * 1.25f && abs(vertical) > scale * 1.5f -> TwoFingerAction.WHEEL
            else -> null
        }
    }

    fun takeWheelSteps(step: Float): Int {
        if (action != TwoFingerAction.WHEEL) return 0
        val distance = abs(vertical)
        val whole = (distance / step).toInt()
        // The first step responds as soon as we recognise the swipe. Keep any partial travel
        // for the next move, without rounding it into extra ticks or sending it on release.
        val count = if (!wheelStarted && distance >= slop) whole.coerceAtLeast(1) else whole
        if (count == 0) return 0
        val direction = vertical.sign.toInt()
        vertical = if (count > MAX_WHEEL_STEPS) 0f else (distance - count * step).coerceAtLeast(0f) * direction
        wheelStarted = true
        return direction * count.coerceAtMost(MAX_WHEEL_STEPS)
    }
}

@Composable
internal fun Modifier.pinchFontSize(size: Int, onResize: (Int) -> Unit, onFinish: (Int) -> Unit): Modifier =
    paneTwoFingerGestures(size, onResize, onFinish)

@Composable
internal fun Modifier.paneTwoFingerGestures(
    size: Int, onResize: (Int) -> Unit, onFinish: (Int) -> Unit,
    wheelConnection: DirectConnection? = null, onStartWheel: ((Offset) -> PaneWheelGesture?)? = null,
): Modifier {
    val currentSize by rememberUpdatedState(size)
    val resize by rememberUpdatedState(onResize)
    val finish by rememberUpdatedState(onFinish)
    val startWheel by rememberUpdatedState(onStartWheel)
    return pointerInput(wheelConnection) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var pinch: FontPinch? = null
            var motion: TwoFingerMotion? = null
            var start: Offset? = null
            var claimed = false
            var fingersLifted = false
            var wheelCancelled = false
            var wheel: PaneWheelGesture? = null
            var releasedNormally = false
            val distancePerStep = 28.dp.toPx()
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pressed = event.changes.filter { it.pressed }
                    val released = event.changes.any { it.changedToUp() }
                    if (pressed.size >= 2) {
                        claimed = true
                        if ((pressed.size != 2 || fingersLifted) && !wheelCancelled) {
                            wheelCancelled = true
                            wheel?.discard()
                        }
                        if (start == null && wheelConnection?.valid == true && startWheel != null &&
                            pressed.size == 2 && pressed.all { it.type == PointerType.Touch }) {
                            start = (pressed[0].position + pressed[1].position) / 2f
                            motion = TwoFingerMotion(viewConfiguration.touchSlop)
                        }
                        val zoom = event.calculateZoom()
                        val intent = motion
                        if (intent == null && !fingersLifted) {
                            val scale = pinch ?: FontPinch(currentSize).also { pinch = it }
                            scale.resize(zoom)?.let(resize)
                        } else if (intent != null && !wheelCancelled && pressed.all { it.previousPressed }) {
                            val wasPending = intent.action == null
                            val delta = event.calculatePan()
                            val spread = event.calculateCentroidSize() - event.calculateCentroidSize(useCurrent = false)
                            intent.move(delta.x, delta.y, spread, zoom)
                            when (intent.action) {
                                TwoFingerAction.PINCH -> {
                                    val scale = pinch ?: FontPinch(currentSize).also { pinch = it }
                                    scale.resize(if (wasPending) intent.zoom else zoom)?.let(resize)
                                }
                                TwoFingerAction.WHEEL -> if (wheelConnection?.valid == true) {
                                    if (wasPending) wheel = start?.let { startWheel?.invoke(it) }
                                    val steps = intent.takeWheelSteps(distancePerStep)
                                    if (steps != 0) wheel?.move(steps)
                                }
                                null -> Unit
                            }
                        }
                    } else if (claimed) fingersLifted = true
                    // Don't turn the tail of a multi-touch gesture into a local swipe or tap.
                    if (claimed) event.changes.forEach { it.consume() }
                    if (pressed.isEmpty()) releasedNormally = released
                } while (pressed.isNotEmpty())
            } finally {
                if (releasedNormally && !wheelCancelled && wheelConnection?.valid == true) wheel?.finish()
                else wheel?.discard()
                pinch?.let { if (it.size != it.initialSize) finish(it.size) }
            }
        }
    }
}
