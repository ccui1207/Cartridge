package dev.cartridge.data

import dev.cartridge.data.download.DownloadStatus
import dev.cartridge.data.download.DownloadStream
import dev.cartridge.data.download.DownloadTransport
import dev.cartridge.data.download.RawConnection
import dev.cartridge.data.download.openFollowingRedirects
import dev.cartridge.data.download.resolveRedirect
import dev.cartridge.data.download.runDownload
import dev.cartridge.data.download.totalFromContentRange
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogDownloadTest {
    @get:org.junit.Rule val language = dev.cartridge.ChineseLocaleRule()

    @Test
    fun parsesBuiltinCatalogAndRejectsABadHash() {
        val catalog = parseCatalog(sampleCatalog())
        assertEquals("Qwen2.5-3B-Instruct", catalog.models.first().name)
        assertEquals("Q4_K_M", catalog.models.first().quant)
        assertEquals(2104932768L, catalog.models.first().bytes)
        assertEquals("json-extractor", catalog.cartridges.single().id)
        assertEquals("与当前基座匹配", catalogBadge(catalog.cartridges.single(), catalog.models.first().sha256))
        assertEquals("当前基座", catalogBadge(catalog.models.first(), catalog.models.first().sha256))
        assertNull(catalogBadge(catalog.cartridges.single(), "ab".repeat(32)))
        assertEquals("2.0 GB", formatBytes(2104932768L))
        assertEquals("1.8 GB", formatBytes(1929901056L))

        val builtin = CatalogRepository.catalog
        assertEquals(4, builtin.models.size)
        assertEquals(0, builtin.cartridges.size)
        assertTrue(builtin.entries.none { it.url.contains("github.com") })
        assertTrue(builtin.entries.none { it.sha256.startsWith("00000000") })
        assertEquals(
            "626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d",
            builtin.models.first { it.id == "qwen25-3b-q4km" }.sha256,
        )
        assertEquals(
            "d02fe9b69ad8cadbbd228e387667af66612c44bed29ffc8eb1e7caf9ac486c12",
            builtin.find("qwen25-vl-3b-q4km")!!.sha256,
        )

        val broken = runCatching { parseCatalog(sampleCatalog().replace("626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d", "zz")) }
        assertTrue(broken.exceptionOrNull()!!.message!!.contains("sha256"))
    }

    @Test
    fun downloadReportsProgressThenVerifiesAndRenames() {
        val bytes = "cartridge-bytes".toByteArray()
        val root = File.createTempFile("catalog", "").apply { delete(); mkdirs() }
        val dest = File(root, "model.gguf")
        val seen = mutableListOf<DownloadStatus>()
        val status = runBlocking {
            runDownload(
                transport = MemoryTransport(bytes),
                destination = dest,
                url = "https://example.com/model.gguf",
                expectedSha256 = sha(bytes),
                fallbackTotal = bytes.size.toLong(),
                report = { seen += it },
            )
        }
        assertEquals(DownloadStatus.Completed, status)
        assertTrue(seen.any { it is DownloadStatus.Downloading })
        assertTrue(seen.contains(DownloadStatus.Verifying))
        assertEquals(DownloadStatus.Completed, seen.last())
        assertTrue(dest.isFile)
        assertFalse(File(root, "model.gguf.tmp").exists())
        assertEquals("cartridge-bytes", dest.readText())
        root.deleteRecursively()
    }

    @Test
    fun hashMismatchDeletesTheTempFile() {
        val root = File.createTempFile("catalog", "").apply { delete(); mkdirs() }
        val dest = File(root, "model.gguf")
        dest.writeText("old")
        val seen = mutableListOf<DownloadStatus>()
        val status = runBlocking {
            runDownload(
                transport = MemoryTransport("fresh".toByteArray()),
                destination = dest,
                url = "https://example.com/model.gguf",
                expectedSha256 = "ab".repeat(32),
                fallbackTotal = 5,
                report = { seen += it },
            )
        }
        assertTrue(status is DownloadStatus.Error)
        assertTrue((status as DownloadStatus.Error).message.contains("SHA-256"))
        assertTrue(seen.contains(DownloadStatus.Verifying))
        assertFalse(File(root, "model.gguf.tmp").exists())
        assertFalse(dest.exists())
        root.deleteRecursively()
    }

    @Test
    fun cancelKeepsThePartialFileAndTheNextCallResumes() {
        val payload = ByteArray(32) { it.toByte() }
        val root = File.createTempFile("catalog", "").apply { delete(); mkdirs() }
        val dest = File(root, "model.gguf")
        val transport = MemoryTransport(payload, chunk = 8)
        val cancelled = runCatching {
            runBlocking {
                var reads = 0
                runDownload(
                    transport = transport,
                    destination = dest,
                    url = "https://example.com/model.gguf",
                    expectedSha256 = sha(payload),
                    fallbackTotal = payload.size.toLong(),
                    report = {},
                    isCancelled = { reads++ >= 2 },
                )
            }
        }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
        val partial = File(root, "model.gguf.tmp")
        val kept = partial.length()
        assertTrue(partial.isFile)
        assertTrue(kept in 1 until payload.size.toLong())

        val status = runBlocking {
            runDownload(
                transport = transport,
                destination = dest,
                url = "https://example.com/model.gguf",
                expectedSha256 = sha(payload),
                fallbackTotal = payload.size.toLong(),
                report = {},
            )
        }
        assertEquals(DownloadStatus.Completed, status)
        assertEquals(kept, transport.lastOffset)
        assertTrue(transport.lastOffset > 0L)
        assertTrue(dest.readBytes().contentEquals(payload))
        assertFalse(partial.exists())
        root.deleteRecursively()
    }

    @Test
    fun httpFailureKeepsThePartialAndRedirectsPreserveRange() {
        val root = File.createTempFile("catalog", "").apply { delete(); mkdirs() }
        val dest = File(root, "model.gguf")
        File(root, "model.gguf.tmp").writeText("partial")
        val status = runBlocking {
            runDownload(
                transport = FixedCodeTransport(404),
                destination = dest,
                url = "https://example.com/model.gguf",
                expectedSha256 = "ab".repeat(32),
                fallbackTotal = 10,
                report = {},
            )
        }
        assertTrue(status is DownloadStatus.Error)
        assertTrue(File(root, "model.gguf.tmp").isFile)
        root.deleteRecursively()

        assertEquals(400L, totalFromContentRange("bytes 0-99/400"))
        assertEquals(-1L, totalFromContentRange("bytes 0-1/*"))
        val seen = mutableListOf<Pair<String, Long>>()
        val stream = openFollowingRedirects(
            connect = { url, offset ->
                seen += url to offset
                if (url.endsWith("/start")) {
                    RawConnection(302, "https://cdn.example/file.gguf", -1, null, ByteArrayInputStream(ByteArray(0))) {}
                } else {
                    RawConnection(200, null, 4, "bytes 8-11/12", ByteArrayInputStream("data".toByteArray())) {}
                }
            },
            startUrl = "https://example.com/start",
            offset = 8,
        )
        assertEquals(200, stream.code)
        assertEquals(12L, stream.totalLength)
        assertEquals(listOf("https://example.com/start" to 8L, "https://cdn.example/file.gguf" to 8L), seen)
        assertEquals("https://example.com/file", resolveRedirect("https://example.com/start", "/file"))
        stream.close()
    }

    private fun sampleCatalog(): String = """
        {
          "models": [{
            "id": "qwen25-3b-q4km",
            "name": "Qwen2.5-3B-Instruct",
            "quant": "Q4_K_M",
            "bytes": 2104932768,
            "memory_mb": 2865,
            "url": "https://example.com/q4km.gguf",
            "sha256": "626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d",
            "file_name": "q4km.gguf",
            "kind": "base"
          }],
          "cartridges": [{
            "id": "json-extractor",
            "name": "严格 JSON 提取器",
            "summary": "只输出 JSON",
            "bytes": 0,
            "url": "https://example.com/json.cartridge",
            "sha256": "0000000000000000000000000000000000000000000000000000000000000001",
            "file_name": "json.cartridge",
            "base_sha256": "626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d"
          }]
        }
    """.trimIndent()

    private fun sha(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

private class MemoryTransport(
    private val payload: ByteArray,
    private val chunk: Int = payload.size,
) : DownloadTransport {
    var lastOffset = 0L

    override fun open(url: String, offset: Long): DownloadStream {
        lastOffset = offset
        val start = offset.toInt().coerceIn(0, payload.size)
        val slice = payload.copyOfRange(start, payload.size)
        val code = if (offset > 0L) 206 else 200
        return DownloadStream(
            code = code,
            body = object : ByteArrayInputStream(slice) {
                override fun read(buffer: ByteArray, off: Int, len: Int): Int {
                    return super.read(buffer, off, minOf(len, chunk))
                }
            },
            contentLength = slice.size.toLong(),
            totalLength = payload.size.toLong(),
            release = {},
        )
    }
}

private class FixedCodeTransport(private val code: Int) : DownloadTransport {
    override fun open(url: String, offset: Long): DownloadStream =
        DownloadStream(code, ByteArrayInputStream(ByteArray(0)), -1, -1) {}
}
