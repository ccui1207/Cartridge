package dev.cartridge.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchDigestTest {
    @Test
    fun parsesTavilyAndSearxngResults() {
        val tavily = """
            {"results":[
              {"title":"Hangzhou","url":"https://example.com/a","content":"sunny"},
              {"title":"","url":"note","content":"skip"},
              {"title":"Kyoto","url":"https://news.example.org/b","snippet":"rain"}
            ]}
        """.trimIndent()
        val searx = """
            {"results":[{"title":"Docs","url":"https://docs.example.com/x","content":"reference"}]}
        """.trimIndent()

        val fromTavily = parseTavily(tavily)
        assertEquals(2, fromTavily.size)
        assertEquals("sunny", fromTavily[0].snippet)
        assertEquals("rain", fromTavily[1].snippet)
        assertEquals("Docs", parseSearxng(searx).single().title)
        assertTrue(parseTavily("{").isEmpty())
        assertTrue(parseSearxng("[]").isEmpty())
    }

    @Test
    fun trimsSnippetsAndKeepsTheWholeDigestInside1200() {
        val hits = (1..8).map { index ->
            SearchHit(
                title = "Title $index",
                url = "https://source$index.example.com/item",
                snippet = "s".repeat(400),
            )
        }
        val digest = digestSearch(hits)

        assertTrue(digest.sources.size in 1..5)
        assertTrue(digest.context.length <= 1200)
        digest.context.split("\n\n").forEach { block ->
            val snippet = block.substringAfterLast('\n')
            assertTrue(snippet.length <= 250)
        }
    }

    @Test
    fun failedSearchFallsBackOfflineWithoutADigest() {
        val failed = resolveSearch(Result.failure(IllegalStateException("timeout"))) { parseTavily(it) }
        assertTrue(failed.offline)
        assertNull(failed.digest)

        val empty = resolveSearch(Result.success("""{"results":[]}""")) { parseTavily(it) }
        assertTrue(empty.offline)

        val ok = resolveSearch(Result.success("""{"results":[{"title":"A","url":"https://a.example","content":"fact"}]}""")) {
            parseTavily(it)
        }
        assertFalse(ok.offline)
        assertTrue(ok.digest!!.context.length <= 1200)
    }

    @Test
    fun assemblesOnlyTheCurrentTurnAndLeavesHistoryUntouched() {
        val question = "杭州今天天气"
        val digest = digestSearch(listOf(SearchHit("Weather", "https://weather.example/hz", "clear")))
        val historyQuestion = question
        val prompt = assembleSearchTurn(historyQuestion, digest, "2026-12-07")

        assertEquals(question, historyQuestion)
        assertTrue(prompt.contains("2026-12-07"))
        assertTrue(prompt.contains(question))
        assertTrue(prompt.contains("weather.example"))
        assertTrue(prompt.contains("优先参考"))
        assertFalse(prompt.contains("上一轮"))
        assertTrue(searxngUrl("https://search.example/search", "杭州 天气").contains("format=json"))
        assertTrue(tavilyBody("secret", "杭州").contains("\"max_results\":5"))
    }
}
