package dev.cartridge.search

import kotlinx.coroutines.CancellationException

internal class WebSearchRepository {
    private val client = WebSearchClient()

    fun cancel() = client.cancel()

    fun lookup(query: String, config: () -> SearchConfig, alive: () -> Boolean): SearchOutcome {
        client.begin()
        val body = try {
            client.fetch(config(), query)
        } catch (ex: Exception) {
            if (ex is CancellationException || client.cancelled || !alive()) throw CancellationException()
            return SearchOutcome(null, offline = true)
        }
        if (client.cancelled || !alive()) throw CancellationException()
        return resolveSearch(Result.success(body)) {
            if (config().provider == SearchProvider.SEARXNG) parseSearxng(it) else parseTavily(it)
        }
    }
}
