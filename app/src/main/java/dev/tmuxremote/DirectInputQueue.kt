package dev.tmuxremote

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay

internal const val DIRECT_TEXT_LIMIT = 500

internal class DirectConnection {
    @Volatile var valid = true
        private set

    fun invalidate() { valid = false }
}

/** One queue per activation and connection. It batches keys, but never resends a batch. */
internal class DirectInputQueue {
    private val input = Channel<MacroStep>(capacity = 64)
    private var active = true

    fun offer(step: MacroStep): Boolean = active && input.trySend(step).isSuccess

    suspend fun nextBatch(): List<MacroStep>? {
        val first = input.receiveCatching().getOrNull() ?: return null
        delay(16)
        if (!active) return null
        val batch = mutableListOf(first)
        repeat(7) {
            val next = input.tryReceive().getOrNull() ?: return batch
            val previous = batch.last()
            if (previous is MacroStep.Type && next is MacroStep.Type) {
                batch[batch.lastIndex] = MacroStep.Type(previous.text + next.text)
            } else batch += next
        }
        return batch
    }

    fun discard() {
        active = false
        input.cancel()
    }
}
