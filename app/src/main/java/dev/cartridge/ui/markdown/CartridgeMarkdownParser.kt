package dev.cartridge.ui.markdown

internal sealed interface MarkdownBlock {
    data class Heading(val level: Int, val inlines: List<MarkdownInline>) : MarkdownBlock
    data class Paragraph(val inlines: List<MarkdownInline>) : MarkdownBlock
    data class BulletList(val items: List<List<MarkdownInline>>) : MarkdownBlock
    data class OrderedList(val items: List<Item>) : MarkdownBlock {
        data class Item(val number: Int, val inlines: List<MarkdownInline>)
    }
    data class Quote(val inlines: List<MarkdownInline>) : MarkdownBlock
    data object Divider : MarkdownBlock
    data class CodeBlock(val language: String?, val code: String, val closed: Boolean) : MarkdownBlock
}

internal sealed interface MarkdownInline {
    data class Text(val text: String) : MarkdownInline
    data class Bold(val text: String) : MarkdownInline
    data class Italic(val text: String) : MarkdownInline
    data class Strike(val text: String) : MarkdownInline
    data class Code(val text: String) : MarkdownInline
}

internal object CartridgeMarkdownParser {
    fun parse(source: String): List<MarkdownBlock> {
        if (source.isEmpty()) return emptyList()
        val lines = source.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val blocks = mutableListOf<MarkdownBlock>()
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            if (line.isBlank()) {
                index += 1
                continue
            }
            if (line.startsWith("```")) {
                val language = line.removePrefix("```").trim().ifEmpty { null }
                val content = mutableListOf<String>()
                index += 1
                var closed = false
                while (index < lines.size) {
                    if (lines[index].trim() == "```") {
                        closed = true
                        index += 1
                        break
                    }
                    content += lines[index]
                    index += 1
                }
                blocks += MarkdownBlock.CodeBlock(language, content.joinToString("\n"), closed)
                continue
            }
            val heading = headingOf(line)
            if (heading != null) {
                blocks += MarkdownBlock.Heading(heading.first, parseInlines(heading.second))
                index += 1
                continue
            }
            if (isDivider(line)) {
                blocks += MarkdownBlock.Divider
                index += 1
                continue
            }
            if (line.startsWith(">")) {
                val quoted = mutableListOf<String>()
                while (index < lines.size && lines[index].startsWith(">")) {
                    quoted += quoteBody(lines[index])
                    index += 1
                }
                blocks += MarkdownBlock.Quote(parseInlines(quoted.joinToString("\n")))
                continue
            }
            if (bulletBody(line) != null) {
                val items = mutableListOf<List<MarkdownInline>>()
                while (index < lines.size) {
                    val body = bulletBody(lines[index]) ?: break
                    items += parseInlines(body)
                    index += 1
                }
                blocks += MarkdownBlock.BulletList(items)
                continue
            }
            if (orderedBody(line) != null) {
                val items = mutableListOf<MarkdownBlock.OrderedList.Item>()
                while (index < lines.size) {
                    val item = orderedBody(lines[index]) ?: break
                    items += MarkdownBlock.OrderedList.Item(item.first, parseInlines(item.second))
                    index += 1
                }
                blocks += MarkdownBlock.OrderedList(items)
                continue
            }
            val paragraph = mutableListOf<String>()
            while (index < lines.size && lines[index].isNotBlank() && !isStructural(lines[index])) {
                paragraph += lines[index]
                index += 1
            }
            if (paragraph.isNotEmpty()) {
                blocks += MarkdownBlock.Paragraph(parseInlines(paragraph.joinToString("\n")))
            }
        }
        return blocks
    }
}

private fun isStructural(line: String): Boolean =
    line.startsWith("```") ||
        headingOf(line) != null ||
        isDivider(line) ||
        line.startsWith(">") ||
        bulletBody(line) != null ||
        orderedBody(line) != null

private fun headingOf(line: String): Pair<Int, String>? {
    if (!line.startsWith("#")) return null
    var level = 0
    while (level < line.length && level < 3 && line[level] == '#') level += 1
    if (level == 0 || level >= line.length || line[level] == '#') return null
    if (line[level] != ' ' && line[level] != '\t') return null
    val content = line.substring(level + 1).trimEnd()
    if (content.isBlank()) return null
    return level to content
}

private fun isDivider(line: String): Boolean {
    val trimmed = line.trim()
    return trimmed.length >= 3 && trimmed.all { it == '-' }
}

private fun quoteBody(line: String): String {
    val rest = line.substring(1)
    return if (rest.startsWith(" ") || rest.startsWith("\t")) rest.substring(1) else rest
}

private fun bulletBody(line: String): String? {
    if (line.length < 2 || (line[0] != '-' && line[0] != '*')) return null
    if (line[1] != ' ' && line[1] != '\t') return null
    return line.substring(2)
}

private fun orderedBody(line: String): Pair<Int, String>? {
    var index = 0
    while (index < line.length && line[index].isDigit()) index += 1
    if (index == 0 || index > 9 || index >= line.length || line[index] != '.') return null
    val space = index + 1
    if (space >= line.length || (line[space] != ' ' && line[space] != '\t')) return null
    val number = line.substring(0, index).toIntOrNull() ?: return null
    return number to line.substring(space + 1)
}

private fun parseInlines(text: String): List<MarkdownInline> {
    if (text.isEmpty()) return emptyList()
    val out = mutableListOf<MarkdownInline>()
    val buffer = StringBuilder()
    fun flush() {
        if (buffer.isEmpty()) return
        out += MarkdownInline.Text(buffer.toString())
        buffer.clear()
    }
    var index = 0
    while (index < text.length) {
        // Unclosed markers are copied literally so the rest of a streaming reply stays visible.
        if (text.startsWith("~~", index)) {
            val end = text.indexOf("~~", index + 2)
            if (end < 0) {
                buffer.append("~~")
                index += 2
            } else {
                flush()
                out += MarkdownInline.Strike(text.substring(index + 2, end))
                index = end + 2
            }
            continue
        }
        if (text.startsWith("**", index)) {
            val end = text.indexOf("**", index + 2)
            if (end < 0) {
                buffer.append("**")
                index += 2
            } else {
                flush()
                out += MarkdownInline.Bold(text.substring(index + 2, end))
                index = end + 2
            }
            continue
        }
        if (text[index] == '`') {
            val end = text.indexOf('`', index + 1)
            val lineEnd = text.indexOf('\n', index + 1).let { if (it < 0) text.length else it }
            if (end < 0 || end > lineEnd) {
                buffer.append('`')
                index += 1
            } else {
                flush()
                out += MarkdownInline.Code(text.substring(index + 1, end))
                index = end + 1
            }
            continue
        }
        if (text[index] == '*') {
            val end = closingStar(text, index + 1)
            if (end < 0) {
                buffer.append('*')
                index += 1
            } else {
                flush()
                out += MarkdownInline.Italic(text.substring(index + 1, end))
                index = end + 1
            }
            continue
        }
        buffer.append(text[index])
        index += 1
    }
    flush()
    return out
}

private fun closingStar(text: String, start: Int): Int {
    var index = start
    while (index < text.length) {
        if (text[index] == '\n') return -1
        if (text[index] == '*') {
            if (index + 1 < text.length && text[index + 1] == '*') {
                index += 2
                continue
            }
            return index
        }
        index += 1
    }
    return -1
}
