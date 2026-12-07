package dev.cartridge.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyFormatTest {
    @Test
    fun displayMathBecomesReadableFormula() {
        val pieces = formatReply("用公式表示就是：\n\\[ a^2 + b^2 = c^2 \\]")
        val formula = pieces.filterIsInstance<ReplyPiece.Formula>().single()
        assertEquals("a² + b² = c²", formula.text)
        assertTrue(pieces.first() is ReplyPiece.Prose)
    }

    @Test
    fun inlineMathAndListsStayInProse() {
        val pieces = formatReply("- \\( a \\) 和 \\( b \\) 是直角边\n- \\( c \\) 是斜边")
        val prose = pieces.filterIsInstance<ReplyPiece.Prose>().single()
        val text = prose.spans.joinToString("") { it.text }
        assertEquals("• a 和 b 是直角边\n• c 是斜边", text)
        assertTrue(prose.spans.any { it.code && it.text == "a" })
    }

    @Test
    fun unclosedDisplayMathStaysVisible() {
        val pieces = formatReply("公式 \\[ a^2")
        val text = (pieces.single() as ReplyPiece.Prose).spans.joinToString("") { it.text }
        assertTrue(text.contains("\\[ a^2"))
    }

    @Test
    fun fractionSqrtAndBold() {
        assertEquals("1/2", readableMath("\\frac{1}{2}"))
        assertEquals("√x", readableMath("\\sqrt{x}"))
        val prose = formatReply("这是 **勾股** 定理").filterIsInstance<ReplyPiece.Prose>().single()
        assertTrue(prose.spans.any { it.bold && it.text == "勾股" })
    }
}
