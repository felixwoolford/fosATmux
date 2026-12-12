package dev.tmuxremote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

internal data class PaneEchoTarget(val revision: Int, val pane: PaneRef)

internal const val FULL_POLL_MS = 2_000L
private const val EVENT_CAPTURE_GAP_MS = 100L
private const val INPUT_SETTLE_MS = 150L

/** Pace captures using monotonic milliseconds. The listing also serves as a liveness check. */
internal class RemotePollCadence {
    data class Next(val list: Boolean, val capture: Boolean, val waitMs: Long)

    private var listAt = 0L
    private var eventAt = 0L
    private var settleAt: Long? = null

    fun reset() { listAt = 0L; eventAt = 0L; settleAt = null }
    fun requireFull() { listAt = 0L }
    fun didList(now: Long) { listAt = now + FULL_POLL_MS }
    fun startingCapture(now: Long, echo: Boolean) {
        eventAt = now + EVENT_CAPTURE_GAP_MS
        if (echo || settleAt?.let { it <= now } == true) settleAt = null
    }
    fun inputCaptured(now: Long) { settleAt = now + INPUT_SETTLE_MS }

    fun next(now: Long, focused: Boolean, feed: Boolean, dirty: Boolean, forceList: Boolean = false, echo: Boolean = false): Next {
        val list = forceList || now >= listAt
        val settle = settleAt.takeIf { focused }
        val event = eventAt.takeIf { focused && feed && dirty }
        val capture = focused && (echo || (list && (forceList || !feed)) ||
            settle?.let { now >= it } == true || event?.let { now >= it } == true)
        return Next(list, capture, (minOf(listAt, settle ?: Long.MAX_VALUE, event ?: Long.MAX_VALUE) - now).coerceAtLeast(0))
    }
}

/** Tokens distinguish an old channel from its replacement on the very same pane. */
internal class PaneEventSubscription(val target: PaneEchoTarget)

/** Navigation/input and event notices are independent, so one cannot overwrite the other. */
internal class RemotePollRequests {
    data class Events(val subscription: PaneEventSubscription, val dirty: Boolean)
    data class Request(val sequence: Int, val echo: PaneEchoTarget? = null, val events: Events? = null)

    private val requests = MutableStateFlow(Request(0))
    val latest: Request get() = requests.value

    fun wake(echo: PaneEchoTarget? = null) {
        requests.update { it.copy(sequence = it.sequence + 1, echo = echo) }
    }

    fun subscribed(subscription: PaneEventSubscription) {
        // Capture once after enabling, closing the gap between the last poll and the subscription.
        requests.update { it.copy(events = Events(subscription, dirty = true)) }
    }

    fun changed(subscription: PaneEventSubscription) = updateEvents(subscription) { it.copy(dirty = true) }
    fun consume(subscription: PaneEventSubscription) = updateEvents(subscription) { it.copy(dirty = false) }
    fun unsubscribed(subscription: PaneEventSubscription) = updateEvents(subscription) { null }

    private fun updateEvents(subscription: PaneEventSubscription, change: (Events) -> Events?) {
        requests.update { request ->
            val events = request.events
            if (events?.subscription === subscription) request.copy(events = change(events)) else request
        }
    }

    suspend fun waitForNext(previous: Request, timeoutMs: Long) {
        withTimeoutOrNull(timeoutMs) { requests.first { it != previous } }
    }
}
