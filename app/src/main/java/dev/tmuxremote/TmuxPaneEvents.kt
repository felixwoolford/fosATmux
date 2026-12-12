package dev.tmuxremote

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Control mode is only a notification source. Snapshots and input use normal tmux commands. */
internal class TmuxPaneEvents(
    private val input: InputStream,
    private val output: OutputStream,
    private val pane: PaneRef,
) {
    private val lines = ControlLinePrefixes(input)
    private val muted = mutableSetOf<String>()
    private var block: String? = null

    fun subscribe(otherPanes: Set<String>) {
        while (true) {
            val line = nextOutsideBlock() ?: continue
            if (checkSession(line) != null) break
        }
        muted += otherPanes.filter { it != pane.pane && paneId.matches(it) }
        if (muted.size > 4_096) throw IOException("Too many tmux panes to watch.")
        // tmux resets per-pane flags when changing no-output, so do both in the same command.
        send("refresh-client -f '!no-output'" + muted.joinToString("") { " -A '$it:off'" })
        while (true) {
            val reply = nextOutsideBlock() ?: continue
            // Flag 1 identifies a reply to a command sent over control-mode stdin, not the attach.
            if (reply.startsWith("%end ") && reply.endsWith(" 1")) return
        }
    }

    /** Returns for each possible change to the watched grid. Never decodes the output payload. */
    fun awaitChange() {
        while (true) {
            val line = nextOutsideBlock() ?: continue
            when (line.substringBefore(' ')) {
                "%output", "%extended-output" -> {
                    val id = argument(line)
                    if (id == pane.pane) return
                    // A pane created since subscribe() isn't in the initial mute list.
                    if (paneId.matches(id) && muted.add(id)) {
                        if (muted.size > 4_096) throw IOException("Too many tmux panes to watch.")
                        send("refresh-client -A '$id:off'")
                    }
                }
                "%layout-change", "%window-pane-changed" -> if (argument(line) == pane.window) return
                "%pause" -> if (argument(line) == pane.pane) throw IOException("tmux paused the pane event stream.")
                "%session-changed" -> checkSession(line)
            }
        }
    }

    private fun nextOutsideBlock(): String? {
        val line = lines.read() ?: throw IOException("tmux closed the pane event stream.")
        val pending = block
        if (pending != null) {
            when (line) {
                "%end $pending" -> { block = null; return line }
                "%error $pending" -> throw IOException("tmux refused to start or configure pane events.")
            }
            return null
        }
        if (line.startsWith("%begin ")) {
            block = line.removePrefix("%begin ")
            return null
        }
        if (line == "%exit" || line.startsWith("%exit ")) throw IOException("tmux ended the pane event stream.")
        return line
    }

    private fun checkSession(line: String): String? = if (!line.startsWith("%session-changed ")) null else
        argument(line).also { if (it != pane.session) throw IOException("Unexpected tmux session.") }

    private fun send(line: String) {
        output.write((line + "\n").toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    private fun argument(line: String) = line.substringAfter(' ', "").substringBefore(' ')

    private companion object {
        val paneId = Regex("%[0-9]{1,10}")
    }
}

internal const val PANE_GENERATION_PREFIX = "__TMUXPEEKER_GENERATION__:"
internal const val PANE_EVENTS_UNSUPPORTED = "__TMUXPEEKER_NO_PANE_EVENTS__"
internal const val PANE_EVENTS_STALE = "__TMUXPEEKER_STALE_PANE__"
internal class PaneWaitUnsupported : IOException("This tmux does not support detached pane events.")

/** Only small generation markers cross SSH; terminal output still comes from snapshots. */
internal class DetachedPaneEvents(input: InputStream) {
    private val lines = ControlLinePrefixes(input)
    private var seen: String? = null

    fun awaitReady() { seen = nextGeneration() }

    fun awaitChange() {
        while (true) {
            val generation = nextGeneration()
            if (generation != seen) {
                seen = generation
                return
            }
        }
    }

    private fun nextGeneration(): String {
        while (true) {
            val line = lines.read() ?: throw IOException("tmux ended the detached pane watcher.")
            if (line == PANE_EVENTS_UNSUPPORTED) throw PaneWaitUnsupported()
            if (line == PANE_EVENTS_STALE) throw IOException("The watched pane no longer belongs to this tmux server.")
            if (line.startsWith(PANE_GENERATION_PREFIX)) {
                val generation = line.removePrefix(PANE_GENERATION_PREFIX)
                if (generation.length in 1..20 && generation.all { it in '0'..'9' }) return generation
                throw IOException("Invalid tmux pane generation.")
            }
        }
    }
}

/** Store only a line's prefix. Busy panes can emit large (octal-escaped) %output payloads. */
private class ControlLinePrefixes(private val input: InputStream) {
    private val buffer = ByteArray(8_192)
    private val prefix = ByteArray(160)
    private var offset = 0
    private var end = 0

    fun read(): String? {
        var kept = 0
        while (true) {
            if (offset == end) {
                end = input.read(buffer)
                offset = 0
                if (end < 0) return null
            }
            val start = offset
            while (offset < end && buffer[offset] != '\n'.code.toByte()) offset++
            val copy = minOf(offset - start, prefix.size - kept)
            buffer.copyInto(prefix, kept, start, start + copy)
            kept += copy
            if (offset < end) {
                offset++
                return String(prefix, 0, kept, Charsets.US_ASCII)
            }
        }
    }
}
