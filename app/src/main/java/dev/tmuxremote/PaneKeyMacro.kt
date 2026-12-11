package dev.tmuxremote

internal sealed interface MacroStep {
    data class Type(val text: String) : MacroStep
    data class Key(val key: PaneKey, val modifier: PaneModifier? = null) : MacroStep
    data class ModifiedLetter(val letter: Char, val modifier: PaneModifier) : MacroStep {
        init { require(letter in 'a'..'z' || letter in 'A'..'Z') }
    }
}

/** A validated sequence of literal text and pane keys, not a shell or tmux command. */
internal class PaneKeyMacro private constructor(val source: String, val steps: List<MacroStep>) {
    companion object {
        fun parse(line: String): PaneKeyMacro {
            require(line.length <= 1000 && line.none { it.isISOControl() }) {
                "Use one line of up to 1000 characters without control characters."
            }
            val source = line.trim()
            require(source.startsWith(':')) { "Start the key macro with :" }
            val tokens = tokenize(source.drop(1))
            val steps = buildList {
                var i = 0
                while (i < tokens.size) {
                    val token = tokens[i++]
                    val next = tokens.getOrNull(i)
                    if (next != null && !next.quoted && next.value.equals("send", ignoreCase = true)) {
                        require(token.value.isNotEmpty()) { "Put text before send." }
                        add(MacroStep.Type(token.value))
                        i++
                    } else {
                        add((if (token.quoted) null else parseKey(token.value))
                            ?: throw IllegalArgumentException("Use a key (Enter or Esc) or put send after text."))
                    }
                    require(size <= 16) { "Use at most 16 actions in a key macro." }
                }
            }
            require(steps.isNotEmpty()) { "Add a key or text followed by send." }
            return PaneKeyMacro(source, steps)
        }

        private fun parseKey(value: String): MacroStep.Key? {
            val key = when (value.substringAfter('+').lowercase()) {
                "enter" -> PaneKey.ENTER
                "esc", "escape" -> PaneKey.ESCAPE
                else -> return null
            }
            val modifier = if ('+' in value) {
                PaneModifier.entries.firstOrNull { it.label.equals(value.substringBefore('+'), ignoreCase = true) }
                    ?: return null
            } else null
            return MacroStep.Key(key, modifier)
        }

        private data class Token(val value: String, val quoted: Boolean)

        private fun tokenize(body: String): List<Token> = buildList {
            var i = 0
            while (i < body.length) {
                if (body[i].isWhitespace()) {
                    i++
                } else if (body[i] == '"') {
                    i++
                    val value = buildString {
                        while (i < body.length && body[i] != '"') {
                            if (body[i] == '\\') {
                                i++
                                require(i < body.length && (body[i] == '\\' || body[i] == '"')) {
                                    "Inside quotes, escape only a quote or a backslash."
                                }
                            }
                            append(body[i++])
                        }
                    }
                    require(i < body.length) { "Close the quoted text." }
                    i++
                    require(i == body.length || body[i].isWhitespace()) { "Put a space after quoted text." }
                    add(Token(value, quoted = true))
                } else {
                    val start = i
                    while (i < body.length && !body[i].isWhitespace()) i++
                    val value = body.substring(start, i)
                    require('"' !in value) { "Wrap the entire text in double quotes." }
                    add(Token(value, quoted = false))
                }
            }
        }
    }
}
