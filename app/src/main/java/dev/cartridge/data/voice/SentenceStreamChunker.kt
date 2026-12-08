package dev.cartridge.data.voice

/** Splits streamed text, holding English terminators until whitespace confirms a boundary. */
class SentenceStreamChunker {
    private val buffer = StringBuilder()
    private var scanned = 0
    private var atLineStart = true

    fun append(token: String): List<String> {
        buffer.append(token)
        return buildList {
            var start = 0
            for (index in scanned until buffer.length) {
                val char = buffer[index]
                val boundary = when (char) {
                    '。', '！', '？', '\n' -> true
                    '.', '!', '?' -> {
                        val next = buffer.getOrNull(index + 1)
                        val listMarker = char == '.' && atLineStart &&
                            buffer.substring(start, index).trim().let { it.isNotEmpty() && it.all(Char::isDigit) }
                        next != null && next.isWhitespace() && !listMarker
                    }
                    else -> false
                }
                if (boundary) {
                    clean(buffer.substring(start, index + 1), atLineStart)?.let(::add)
                    atLineStart = char == '\n'
                    start = index + 1
                }
            }
            if (start > 0) buffer.delete(0, start)
            scanned = (buffer.length - 1).coerceAtLeast(0)
        }
    }

    fun flush(): List<String> = listOfNotNull(clean(buffer.toString(), atLineStart)).also { reset() }

    fun reset() {
        buffer.clear()
        scanned = 0
        atLineStart = true
    }

    private fun clean(text: String, atLineStart: Boolean): String? {
        var spoken = text.trim()
        if (atLineStart) {
            if (fence.matches(spoken) || rule.matches(spoken)) return null
            spoken = spoken.replace(linePrefix, "")
        }
        return spoken
            .replace(markdownLink, "$1")
            .replace(inlineControls, "")
            .trim()
            .takeIf { it.any(Char::isLetterOrDigit) }
    }

    private companion object {
        val fence = Regex("(?:`{3,}|~{3,})[\\w.+#-]*")
        val rule = Regex("[-*_]{3,}")
        val linePrefix = Regex("^(?:(?:#{1,6}|>|[-+*]|\\d+[.)])\\s+)+")
        val markdownLink = Regex("!?\\[([^]]+)]\\([^)]*\\)")
        val inlineControls = Regex("[*`]+|~~|(?<![\\p{L}\\d])_+|_+(?![\\p{L}\\d])")
    }
}
