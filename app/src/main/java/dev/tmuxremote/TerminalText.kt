package dev.tmuxremote

/** Colors are packed RGB values; null means the terminal's default color. */
internal data class TerminalStyle(
    val foreground: Int? = null,
    val background: Int? = null,
    val bold: Boolean = false,
    val faint: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val inverse: Boolean = false,
    val strike: Boolean = false,
)

internal data class TerminalRun(val start: Int, val end: Int, val style: TerminalStyle)
internal data class TerminalLine(val text: String, val runs: List<TerminalRun> = emptyList())

private val defaultStyle = TerminalStyle()
private val ansiColors = intArrayOf(
    0x000000, 0xCD0000, 0x00CD00, 0xCDCD00, 0x0000EE, 0xCD00CD, 0x00CDCD, 0xE5E5E5,
    0x7F7F7F, 0xFF0000, 0x00FF00, 0xFFFF00, 0x5C5CFF, 0xFF00FF, 0x00FFFF, 0xFFFFFF,
)
private val cubeLevels = intArrayOf(0, 95, 135, 175, 215, 255)

/** Read SGR styling from a tmux capture, not terminal commands or clickable hyperlinks. */
internal fun parseTerminalSnapshot(snapshot: String, preserveRows: Boolean = false): List<TerminalLine> {
    val lines = mutableListOf<TerminalLine>()
    val text = StringBuilder()
    var runs = mutableListOf<TerminalRun>()
    var style = defaultStyle
    var runStart = 0

    fun finishRun() {
        if (style != defaultStyle && runStart < text.length) runs.add(TerminalRun(runStart, text.length, style))
        runStart = text.length
    }

    fun finishLine() {
        finishRun()
        // Keep background-colored cells at the right edge, but don't scroll into empty padding.
        val ink = text.indexOfLast { it != ' ' && it != '\t' } + 1
        val background = runs.lastOrNull { it.style.background != null || it.style.inverse }?.end ?: 0
        val end = maxOf(ink, background)
        if (end < text.length) {
            while (runs.lastOrNull()?.let { it.start >= end } == true) runs.removeAt(runs.lastIndex)
            if (runs.lastOrNull()?.let { it.end > end } == true) {
                runs[runs.lastIndex] = runs.last().copy(end = end)
            }
        }
        lines.add(TerminalLine(text.substring(0, end), runs))
        text.clear()
        runs = mutableListOf()
        runStart = 0
        // tmux can carry the last cell's attributes across a line break.
    }

    var i = 0
    while (i < snapshot.length) {
        val code = snapshot[i++]
        if (code == '\n') {
            finishLine()
            continue
        }
        val escape = if (code == '\u001b') snapshot.getOrNull(i) else null
        when {
            code == '\u009b' || escape == '[' -> {
                if (escape != null) i++
                val start = i
                while (i < snapshot.length && snapshot[i] in '\u0020'..'\u003f') i++
                if (i < snapshot.length && snapshot[i] in '\u0040'..'\u007e') {
                    if (snapshot[i] == 'm' && i - start <= 128) {
                        val parameters = snapshot.substring(start, i)
                        if (parameters.all { it in '0'..'9' || it == ';' || it == ':' }) {
                            val next = applySgr(style, parameters)
                            if (next != style) {
                                finishRun()
                                style = next
                            }
                        }
                    }
                    i++
                }
            }
            code in "\u0090\u0098\u009d\u009e\u009f" || escape?.let { it in "]PX^_" } == true -> {
                if (escape != null) i++
                while (i < snapshot.length && snapshot[i] !in "\r\n") {
                    val ch = snapshot[i++]
                    if (ch == '\u0007' || ch == '\u009c') break
                    if (ch == '\u001b' && snapshot.getOrNull(i) == '\\') {
                        i++
                        break
                    }
                }
            }
            code == '\u001b' -> {
                while (i < snapshot.length && snapshot[i] in '\u0020'..'\u002f') i++
                if (i < snapshot.length && snapshot[i] in '\u0030'..'\u007e') i++
            }
            code == '\t' || !code.isISOControl() -> text.append(code)
        }
    }
    if (!preserveRows || lines.isEmpty() || !snapshot.endsWith('\n')) finishLine()
    if (!preserveRows) while (lines.size > 1 && lines.last().text.isEmpty()) lines.removeAt(lines.lastIndex)
    return lines
}

private fun applySgr(previous: TerminalStyle, parameters: String): TerminalStyle {
    val parts = parameters.split(';')
    var style = previous
    var i = 0
    while (i < parts.size) {
        val part = parts[i++]
        val code = if (part.isEmpty()) 0 else part.substringBefore(':').toIntOrNull() ?: continue
        if (code == 38 || code == 48 || code == 58) {
            val color = if (':' in part) {
                val sub = part.split(':')
                val mode = sub.getOrNull(1)
                val values = sub.drop(2)
                // ISO RGB may include an empty or zero color-space slot before r:g:b.
                val components = if (mode == "2" && values.size == 4 && values.first() in listOf("", "0")) {
                    values.drop(1)
                } else values
                extendedColor(mode, components)
            } else {
                val mode = parts.getOrNull(i++) ?: break
                val count = when (mode) { "5" -> 1; "2" -> 3; else -> 0 }
                val end = (i + count).coerceAtMost(parts.size)
                extendedColor(mode, parts.subList(i, end)).also { i = end }
            }
            if (color != null) {
                if (code == 38) style = style.copy(foreground = color)
                if (code == 48) style = style.copy(background = color)
            }
            continue
        }
        style = when (code) {
            0 -> defaultStyle
            1 -> style.copy(bold = true)
            2 -> style.copy(faint = true)
            3 -> style.copy(italic = true)
            4 -> style.copy(underline = part != "4:0")
            7 -> style.copy(inverse = true)
            9 -> style.copy(strike = true)
            21 -> style.copy(underline = true)
            22 -> style.copy(bold = false, faint = false)
            23 -> style.copy(italic = false)
            24 -> style.copy(underline = false)
            27 -> style.copy(inverse = false)
            29 -> style.copy(strike = false)
            in 30..37 -> style.copy(foreground = ansiColors[code - 30])
            39 -> style.copy(foreground = null)
            in 40..47 -> style.copy(background = ansiColors[code - 40])
            49 -> style.copy(background = null)
            in 90..97 -> style.copy(foreground = ansiColors[8 + code - 90])
            in 100..107 -> style.copy(background = ansiColors[8 + code - 100])
            else -> style
        }
    }
    return style
}

private fun extendedColor(mode: String?, values: List<String>): Int? {
    val numbers = values.map { value -> value.toIntOrNull()?.takeIf { it in 0..255 } ?: return null }
    return when (mode) {
        "2" -> if (numbers.size == 3) rgb(numbers[0], numbers[1], numbers[2]) else null
        "5" -> numbers.singleOrNull()?.let(::indexedColor)
        else -> null
    }
}

private fun indexedColor(index: Int): Int = when (index) {
    in 0..15 -> ansiColors[index]
    in 16..231 -> {
        val offset = index - 16
        rgb(cubeLevels[offset / 36], cubeLevels[offset / 6 % 6], cubeLevels[offset % 6])
    }
    else -> (8 + (index - 232) * 10).let { rgb(it, it, it) }
}

private fun rgb(r: Int, g: Int, b: Int) = (r shl 16) or (g shl 8) or b
