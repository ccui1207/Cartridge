package dev.cartridge.search

import java.net.URI
import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal enum class SearchProvider { TAVILY, SEARXNG }

internal data class SearchConfig(
    val provider: SearchProvider,
    val tavilyKey: String,
    val searxngUrl: String,
) {
    val ready: Boolean
        get() = when (provider) {
            SearchProvider.TAVILY -> tavilyKey.isNotBlank()
            SearchProvider.SEARXNG -> searxngUrl.startsWith("http://") || searxngUrl.startsWith("https://")
        }
}

internal data class SearchHit(val title: String, val url: String, val snippet: String)

data class SourceLink(val label: String, val url: String)

internal data class SearchDigest(val context: String, val sources: List<SourceLink>)

internal data class SearchOutcome(val digest: SearchDigest?, val offline: Boolean)

private val searchJson = Json { ignoreUnknownKeys = true }

internal const val SEARCH_MAX_HITS = 5
internal const val SEARCH_SNIPPET_CHARS = 250
internal const val SEARCH_BUDGET_CHARS = 1200

internal fun parseTavily(body: String): List<SearchHit> = parseResults(body) { item ->
    hit(item, snippetKey = "content", alternateSnippet = "snippet")
}

internal fun parseSearxng(body: String): List<SearchHit> = parseResults(body) { item ->
    hit(item, snippetKey = "content", alternateSnippet = "snippet")
}

internal fun digestSearch(
    hits: List<SearchHit>,
    maxHits: Int = SEARCH_MAX_HITS,
    snippetChars: Int = SEARCH_SNIPPET_CHARS,
    budget: Int = SEARCH_BUDGET_CHARS,
): SearchDigest {
    val blocks = mutableListOf<String>()
    val sources = mutableListOf<SourceLink>()
    var used = 0
    for (hit in hits.take(maxHits.coerceAtLeast(1))) {
        val url = hit.url.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) continue
        val title = hit.title.trim().ifEmpty { sourceLabel(url) }.take(80)
        val snippet = hit.snippet.trim().replace(Regex("\\s+"), " ").take(snippetChars)
        val block = "[${blocks.size + 1}] $title\n$url\n$snippet"
        val gap = if (blocks.isEmpty()) 0 else 2
        val next = used + gap + block.length
        if (next > budget) {
            val room = budget - used - gap
            if (blocks.isEmpty() && room > 0) {
                blocks += block.take(room)
                sources += SourceLink(sourceLabel(url, title), url)
            }
            break
        }
        blocks += block
        sources += SourceLink(sourceLabel(url, title), url)
        used = next
    }
    return SearchDigest(blocks.joinToString("\n\n"), sources)
}

internal fun resolveSearch(body: Result<String>, parse: (String) -> List<SearchHit>): SearchOutcome {
    val text = body.getOrNull() ?: return SearchOutcome(null, offline = true)
    val digest = digestSearch(parse(text))
    return if (digest.context.isEmpty()) SearchOutcome(null, offline = true) else SearchOutcome(digest, offline = false)
}

/** Current-turn prompt only. Callers keep the original user text in history. */
internal fun assembleSearchTurn(question: String, digest: SearchDigest, today: String): String = buildString {
    append("今天是 ").append(today.trim()).append("。\n")
    append("下面是联网搜索摘要。请优先参考这些结果，回答保持简洁；摘要里没有的内容请直接说明。\n\n")
    append(digest.context.trim())
    append("\n\n问题：").append(question.trim())
}

internal fun tavilyBody(apiKey: String, query: String): String = buildJsonObject {
    put("api_key", apiKey)
    put("query", query)
    put("max_results", SEARCH_MAX_HITS)
    put("search_depth", "basic")
    put("include_answer", false)
}.toString()

internal fun searxngUrl(base: String, query: String): String {
    val trimmed = base.trim()
    val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
    val joiner = if ('?' in trimmed) "&" else "?"
    return "$trimmed${joiner}q=$encoded&format=json"
}

internal fun encodeSources(sources: List<SourceLink>): String = buildJsonArray {
    sources.forEach { source ->
        add(buildJsonObject {
            put("label", source.label)
            put("url", source.url)
        })
    }
}.toString()

internal fun decodeSources(text: String?): List<SourceLink> {
    if (text.isNullOrBlank()) return emptyList()
    val array = runCatching { searchJson.parseToJsonElement(text) }.getOrNull() as? JsonArray ?: return emptyList()
    return array.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val url = obj.string("url") ?: return@mapNotNull null
        if (!url.startsWith("http://") && !url.startsWith("https://")) return@mapNotNull null
        SourceLink(obj.string("label")?.ifBlank { sourceLabel(url) } ?: sourceLabel(url), url)
    }
}

internal fun sourceLabel(url: String, title: String = ""): String {
    val host = runCatching { URI(url).host }.getOrNull()?.removePrefix("www.")?.takeIf { it.isNotBlank() }
    return (host ?: title.trim()).take(32).ifBlank { "source" }
}

private fun parseResults(body: String, read: (JsonObject) -> SearchHit?): List<SearchHit> {
    val root = runCatching { searchJson.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return emptyList()
    val results = root["results"] as? JsonArray ?: return emptyList()
    return results.mapNotNull { (it as? JsonObject)?.let(read) }
}

private fun hit(item: JsonObject, snippetKey: String, alternateSnippet: String): SearchHit? {
    val url = item.string("url")?.trim().orEmpty()
    if (!url.startsWith("http://") && !url.startsWith("https://")) return null
    val snippet = item.string(snippetKey) ?: item.string(alternateSnippet) ?: ""
    return SearchHit(title = item.string("title").orEmpty(), url = url, snippet = snippet)
}

private fun JsonObject.string(key: String): String? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
