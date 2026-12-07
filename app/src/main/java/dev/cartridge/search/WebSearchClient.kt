package dev.cartridge.search

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException

internal class WebSearchClient(
    private val connectTimeoutMs: Int = 5_000,
    private val readTimeoutMs: Int = 8_000,
) {
    @Volatile
    var cancelled: Boolean = false
        private set

    @Volatile
    private var active: HttpURLConnection? = null

    fun begin() {
        cancelled = false
    }

    fun cancel() {
        cancelled = true
        active?.disconnect()
    }

    fun fetch(config: SearchConfig, query: String): String {
        if (cancelled) throw CancellationException("search cancelled")
        if (!config.ready) throw IOException("search is not configured")
        val connection = open(config, query)
        active = connection
        try {
            if (cancelled) throw CancellationException("search cancelled")
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (cancelled) throw CancellationException("search cancelled")
            if (code !in 200..299) throw IOException("search http $code")
            return if (text.length > MAX_BODY) text.take(MAX_BODY) else text
        } finally {
            connection.disconnect()
            if (active === connection) active = null
        }
    }

    private fun open(config: SearchConfig, query: String): HttpURLConnection {
        val connection = when (config.provider) {
            SearchProvider.TAVILY -> {
                (URL("https://api.tavily.com/search").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            SearchProvider.SEARXNG -> {
                (URL(searxngUrl(config.searxngUrl, query)).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                }
            }
        }
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("User-Agent", "Cartridge")
        connection.instanceFollowRedirects = true
        if (config.provider == SearchProvider.TAVILY) {
            val bytes = tavilyBody(config.tavilyKey, query).toByteArray(Charsets.UTF_8)
            connection.outputStream.use { it.write(bytes) }
        }
        return connection
    }

    private companion object {
        const val MAX_BODY = 256 * 1024
    }
}
