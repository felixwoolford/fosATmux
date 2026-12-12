package dev.tmuxremote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val WHEEL_BATCH_LIMIT = 4
private const val WHEEL_BATCH_GAP_MS = 50L

/** A swipe owns one sender. Keep only a small amount of pending travel on a slow connection. */
internal class PaneWheelGesture(scope: CoroutineScope, send: suspend (Int) -> Boolean) {
    private val input = WheelBatches()
    private val sender = scope.launch {
        try {
            while (true) {
                val steps = input.next() ?: break
                if (!send(steps)) break // Never replay a rejected or unconfirmed batch.
                delay(WHEEL_BATCH_GAP_MS) // Leave room for an output capture between batches.
            }
        } finally {
            input.discard()
        }
    }

    fun move(steps: Int) = input.offer(steps)
    fun finish() = input.finish()
    fun discard() {
        input.discard()
        sender.cancel()
    }
}

/** Used on the UI thread. A reversal replaces stale pending motion rather than replaying it first. */
internal class WheelBatches {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var pending = 0
    private var accepting = true

    fun offer(steps: Int) {
        if (!accepting || steps == 0) return
        val bounded = steps.coerceIn(-WHEEL_BATCH_LIMIT, WHEEL_BATCH_LIMIT)
        if ((pending > 0 && bounded < 0) || (pending < 0 && bounded > 0)) pending = 0
        pending = (pending + bounded).coerceIn(-WHEEL_BATCH_LIMIT, WHEEL_BATCH_LIMIT)
        wake.trySend(Unit)
    }

    suspend fun next(): Int? {
        while (true) {
            val steps = pending
            pending = 0
            if (steps != 0) return steps
            if (!accepting || wake.receiveCatching().isClosed) return null
        }
    }

    // On normal lift, at most one small tail batch is still useful. Cancel drops it instead.
    fun finish() {
        accepting = false
        wake.close()
    }

    fun discard() {
        pending = 0
        accepting = false
        wake.cancel()
    }
}
