package dev.cartridge.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CartridgeMarkdownParserTest {
    @Test
    fun headingsKeepLevelAndText() {
        val blocks = CartridgeMarkdownParser.parse("# 一级\n## 二级\n### 三级")
        val headings = blocks.filterIsInstance<MarkdownBlock.Heading>()
        assertEquals(listOf(1, 2, 3), headings.map { it.level })
        assertEquals(listOf("一级", "二级", "三级"), headings.map { flatten(it.inlines) })
    }

    @Test
    fun boldItalicStrikeAndInlineCode() {
        val paragraph = CartridgeMarkdownParser.parse("这是 **粗体**、*斜体*、~~删除~~ 和 `code`").single() as MarkdownBlock.Paragraph
        assertTrue(paragraph.inlines.any { it is MarkdownInline.Bold && it.text == "粗体" })
        assertTrue(paragraph.inlines.any { it is MarkdownInline.Italic && it.text == "斜体" })
        assertTrue(paragraph.inlines.any { it is MarkdownInline.Strike && it.text == "删除" })
        assertTrue(paragraph.inlines.any { it is MarkdownInline.Code && it.text == "code" })
    }

    @Test
    fun unorderedListsUseEitherMarker() {
        val list = CartridgeMarkdownParser.parse("- 一\n* 二").single() as MarkdownBlock.BulletList
        assertEquals(listOf("一", "二"), list.items.map { flatten(it) })
    }

    @Test
    fun orderedListKeepsNumbers() {
        val list = CartridgeMarkdownParser.parse("1. 第一\n2. 第二").single() as MarkdownBlock.OrderedList
        assertEquals(listOf(1, 2), list.items.map { it.number })
        assertEquals(listOf("第一", "第二"), list.items.map { flatten(it.inlines) })
    }

    @Test
    fun quotesJoinConsecutiveLines() {
        val quote = CartridgeMarkdownParser.parse("> 甲\n> 乙").single() as MarkdownBlock.Quote
        assertEquals("甲\n乙", flatten(quote.inlines))
    }

    @Test
    fun horizontalRuleDoesNotSwallowNeighbors() {
        val blocks = CartridgeMarkdownParser.parse("上\n---\n下")
        assertTrue(blocks[0] is MarkdownBlock.Paragraph)
        assertTrue(blocks[1] is MarkdownBlock.Divider)
        assertEquals("下", flatten((blocks[2] as MarkdownBlock.Paragraph).inlines))
    }

    @Test
    fun fencedBlockKeepsLanguage() {
        val block = CartridgeMarkdownParser.parse("```kotlin\nval x = 1\n```").single() as MarkdownBlock.CodeBlock
        assertEquals("kotlin", block.language)
        assertEquals("val x = 1", block.code)
        assertTrue(block.closed)
    }

    @Test
    fun fencedBlockWithoutLanguage() {
        val block = CartridgeMarkdownParser.parse("```\nplain\n```").single() as MarkdownBlock.CodeBlock
        assertNull(block.language)
        assertEquals("plain", block.code)
        assertTrue(block.closed)
    }

    @Test
    fun unclosedFenceKeepsPartialCode() {
        val partial = CartridgeMarkdownParser.parse("先看\n```python\nprint('中文')\nprint(1)").filterIsInstance<MarkdownBlock.CodeBlock>().single()
        assertEquals("python", partial.language)
        assertEquals("print('中文')\nprint(1)", partial.code)
        assertFalse(partial.closed)
        val bare = CartridgeMarkdownParser.parse("```").single() as MarkdownBlock.CodeBlock
        assertNull(bare.language)
        assertEquals("", bare.code)
        assertFalse(bare.closed)
    }

    @Test
    fun unclosedBoldAndBacktickStayLiteral() {
        val bold = "未闭合 **粗体 后面还有字"
        val boldParagraph = CartridgeMarkdownParser.parse(bold).single() as MarkdownBlock.Paragraph
        assertEquals(bold, flatten(boldParagraph.inlines))
        val code = "使用 `code 然后继续"
        val codeParagraph = CartridgeMarkdownParser.parse(code).single() as MarkdownBlock.Paragraph
        assertEquals(code, flatten(codeParagraph.inlines))
    }

    @Test
    fun mixedChineseAndEnglish() {
        val paragraph = CartridgeMarkdownParser.parse("杭州 Hangzhou **西湖** 与 `Kyoto`").single() as MarkdownBlock.Paragraph
        assertEquals("杭州 Hangzhou ", (paragraph.inlines[0] as MarkdownInline.Text).text)
        assertEquals("西湖", (paragraph.inlines[1] as MarkdownInline.Bold).text)
        assertEquals(" 与 ", (paragraph.inlines[2] as MarkdownInline.Text).text)
        assertEquals("Kyoto", (paragraph.inlines[3] as MarkdownInline.Code).text)
    }

    @Test
    fun emptyText() {
        assertTrue(CartridgeMarkdownParser.parse("").isEmpty())
        assertTrue(CartridgeMarkdownParser.parse("\n\n").isEmpty())
    }

    private fun flatten(inlines: List<MarkdownInline>): String = buildString {
        inlines.forEach { inline ->
            when (inline) {
                is MarkdownInline.Text -> append(inline.text)
                is MarkdownInline.Bold -> append(inline.text)
                is MarkdownInline.Italic -> append(inline.text)
                is MarkdownInline.Strike -> append(inline.text)
                is MarkdownInline.Code -> append(inline.text)
            }
        }
    }
}
