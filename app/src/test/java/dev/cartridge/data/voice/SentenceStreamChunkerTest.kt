package dev.cartridge.data.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class SentenceStreamChunkerTest {
    private val chunker = SentenceStreamChunker()

    @Test fun emitsChineseAndEnglishSentencesAsTokensArrive() {
        assertEquals(listOf("你好。"), chunker.append("你好。Hello"))
        assertEquals(emptyList<String>(), chunker.append("!"))
        assertEquals(listOf("Hello!", "How are you?", "下一行"), chunker.append(" How are you? 下一行\n"))
    }

    @Test fun preservesDecimalAcrossTokenBoundaries() {
        assertEquals(emptyList<String>(), chunker.append("Pi is 3."))
        assertEquals(listOf("Pi is 3.14."), chunker.append("14. Next"))
        assertEquals(listOf("Next"), chunker.flush())
        assertEquals(emptyList<String>(), chunker.flush())
    }

    @Test fun removesMarkdownFromSpokenText() {
        assertEquals(
            listOf("Title", "bold and inline", "val x = 1", "List item"),
            chunker.append("## Title\n- **bold** and `inline`\n```kotlin\nval x = 1\n```\n1. List item\n"),
        )
    }

    @Test fun flushesAnUnpunctuatedTail() {
        assertEquals(listOf("第一句！"), chunker.append("第一句！最后几个字"))
        assertEquals(listOf("最后几个字"), chunker.flush())
    }
}
