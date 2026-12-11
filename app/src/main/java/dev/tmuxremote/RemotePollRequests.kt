package dev.tmuxremote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal data class PaneEchoTarget(val revision: Int, val pane: PaneRef)

/** A conflated wake-up for the foreground reader; it never queues an input command. */
internal class RemotePollRequests {
    data class Request(val sequence: Int, val echo: PaneEchoTarget? = null)

    private val requests = MutableStateFlow(Request(0))
    val latest: Request get() = requests.value

    fun wake(echo: PaneEchoTarget? = null) {
        requests.value = Request(latest.sequence + 1, echo)
    }

    suspend fun waitForNext(previous: Request, timeoutMs: Long) {
        withTimeoutOrNull(timeoutMs) { requests.first { it != previous } }
    }
}
