package dev.cartridge.ui

internal sealed interface ReplyPiece {
    data class Prose(val spans: List<ReplySpan>) : ReplyPiece
    data class Formula(val text: String) : ReplyPiece
}

internal data class ReplySpan(
    val text: String,
    val bold: Boolean = false,
    val code: Boolean = false,
)

private val displayMath = Regex("""(?s)\\\[(.+?)\\\]|\$\$(.+?)\$\$""")
private val listMarker = Regex("""^(\s*)[-*]\s+(.*)$""")
private val fraction = Regex("""\\frac\s*\{([^{}]+)\}\{([^{}]+)\}""")
private val squareRoot = Regex("""\\sqrt\s*\{([^{}]+)\}""")
private val superscript = Regex("""\^\{([0-9]+)\}|\^([0-9])""")
private val subscript = Regex("""_\{([0-9]+)\}|_([0-9])""")
private val leftoverCommand = Regex("""\\[a-zA-Z]+""")

private const val SUPER_DIGITS = "⁰¹²³⁴⁵⁶⁷⁸⁹"
private const val SUB_DIGITS = "₀₁₂₃₄₅₆₇₈₉"

private val symbols = listOf(
    "\\times" to "×",
    "\\cdot" to "·",
    "\\pm" to "±",
    "\\leq" to "≤",
    "\\geq" to "≥",
    "\\neq" to "≠",
    "\\approx" to "≈",
    "\\infty" to "∞",
    "\\pi" to "π",
    "\\alpha" to "α",
    "\\beta" to "β",
    "\\theta" to "θ",
    "\\left" to "",
    "\\right" to "",
    "\\," to " ",
    "\\;" to " ",
    "\\!" to "",
    "\\ " to " ",
)

internal fun formatReply(source: String): List<ReplyPiece> {
    val pieces = mutableListOf<ReplyPiece>()
    var cursor = 0
    for (match in displayMath.findAll(source)) {
        if (match.range.first > cursor) {
            prose(source.substring(cursor, match.range.first))?.let(pieces::add)
        }
        val body = match.groupValues[1].ifEmpty { match.groupValues[2] }
        val formula = readableMath(body)
        if (formula.isNotEmpty()) pieces += ReplyPiece.Formula(formula)
        cursor = match.range.last + 1
    }
    if (cursor < source.length) prose(source.substring(cursor))?.let(pieces::add)
    return pieces
}

internal fun readableMath(raw: String): String {
    var text = raw.trim()
    text = fraction.replace(text) { "${it.groupValues[1]}/${it.groupValues[2]}" }
    text = squareRoot.replace(text) { "√${it.groupValues[1]}" }
    symbols.forEach { (command, glyph) -> text = text.replace(command, glyph) }
    text = superscript.replace(text) { digitsToScript(it.groupValues[1].ifEmpty { it.groupValues[2] }, SUPER_DIGITS) }
    text = subscript.replace(text) { digitsToScript(it.groupValues[1].ifEmpty { it.groupValues[2] }, SUB_DIGITS) }
    text = leftoverCommand.replace(text, "")
    text = text.replace("{", "").replace("}", "")
    return text.replace(Regex("""[ \t]+"""), " ").trim()
}

private fun prose(raw: String): ReplyPiece.Prose? {
    val normalized = raw.lines().joinToString("\n") { line ->
        val marker = listMarker.matchEntire(line) ?: return@joinToString line
        marker.groupValues[1] + "• " + marker.groupValues[2]
    }
    val spans = parseInline(normalized)
    if (spans.isEmpty() || spans.all { it.text.isBlank() }) return null
    return ReplyPiece.Prose(spans)
}

private fun parseInline(text: String): List<ReplySpan> {
    val spans = mutableListOf<ReplySpan>()
    val buffer = StringBuilder()
    var index = 0
    fun flush(bold: Boolean = false, code: Boolean = false) {
        if (buffer.isEmpty()) return
        spans += ReplySpan(buffer.toString(), bold, code)
        buffer.clear()
    }
    while (index < text.length) {
        when {
            text.startsWith("\\(", index) -> {
                val end = text.indexOf("\\)", index + 2)
                if (end < 0) {
                    buffer.append(text.substring(index))
                    index = text.length
                } else {
                    flush()
                    spans += ReplySpan(readableMath(text.substring(index + 2, end)), code = true)
                    index = end + 2
                }
            }
            text.startsWith("**", index) -> {
                val end = text.indexOf("**", index + 2)
                if (end < 0) {
                    buffer.append("**")
                    index += 2
                } else {
                    flush()
                    spans += ReplySpan(text.substring(index + 2, end), bold = true)
                    index = end + 2
                }
            }
            text[index] == '`' -> {
                val end = text.indexOf('`', index + 1)
                if (end < 0) {
                    buffer.append('`')
                    index += 1
                } else {
                    flush()
                    spans += ReplySpan(text.substring(index + 1, end), code = true)
                    index = end + 1
                }
            }
            text[index] == '$' && (index + 1 >= text.length || text[index + 1] != '$') -> {
                val end = text.indexOf('$', index + 1)
                if (end < 0) {
                    buffer.append('$')
                    index += 1
                } else {
                    flush()
                    spans += ReplySpan(readableMath(text.substring(index + 1, end)), code = true)
                    index = end + 1
                }
            }
            else -> {
                buffer.append(text[index])
                index += 1
            }
        }
    }
    flush()
    return spans
}

private fun digitsToScript(digits: String, table: String): String =
    digits.map { digit -> table.getOrNull(digit - '0') ?: digit }.joinToString("")
