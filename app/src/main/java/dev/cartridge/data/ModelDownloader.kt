package dev.cartridge.data

import dev.cartridge.cartridge.sha256
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

sealed interface DownloadStatus {
    data object Idle : DownloadStatus

    data class Downloading(
        val downloaded: Long,
        val total: Long,
        val bytesPerSecond: Long,
    ) : DownloadStatus

    data object Verifying : DownloadStatus

    data object Completed : DownloadStatus

    data class Error(val message: String) : DownloadStatus
}

internal class DownloadStream(
    val code: Int,
    val body: InputStream,
    val contentLength: Long,
    val totalLength: Long,
    private val release: () -> Unit,
) : AutoCloseable {
    override fun close() {
        runCatching { body.close() }
        release()
    }
}

internal interface DownloadTransport {
    fun open(url: String, offset: Long): DownloadStream
}

internal class RawConnection(
    val code: Int,
    val location: String?,
    val contentLength: Long,
    val contentRange: String?,
    val body: InputStream,
    val release: () -> Unit,
)

internal fun resolveRedirect(current: String, location: String?): String? {
    val target = location?.trim().orEmpty()
    if (target.isEmpty()) return null
    return if (target.startsWith("https://") || target.startsWith("http://")) {
        target
    } else {
        URL(URL(current), target).toString()
    }
}

internal fun totalFromContentRange(header: String?): Long {
    val total = header?.substringAfter('/', "")?.trim().orEmpty()
    return total.toLongOrNull() ?: -1L
}

internal fun openFollowingRedirects(
    connect: (url: String, offset: Long) -> RawConnection,
    startUrl: String,
    offset: Long,
    limit: Int = 5,
): DownloadStream {
    var url = startUrl
    var hops = 0
    while (true) {
        val raw = connect(url, offset)
        if (raw.code == 301 || raw.code == 302 || raw.code == 303 || raw.code == 307 || raw.code == 308) {
            val next = resolveRedirect(url, raw.location)
            raw.release()
            runCatching { raw.body.close() }
            if (next == null || hops >= limit) throw IOException("重定向过多")
            hops += 1
            url = next
            continue
        }
        return DownloadStream(
            code = raw.code,
            body = raw.body,
            contentLength = raw.contentLength,
            totalLength = totalFromContentRange(raw.contentRange),
            release = raw.release,
        )
    }
}

internal class HttpDownloadTransport : DownloadTransport {
    override fun open(url: String, offset: Long): DownloadStream =
        openFollowingRedirects(::connect, url, offset)

    private fun connect(url: String, offset: Long): RawConnection {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "Cartridge")
            setRequestProperty("Accept", "*/*")
            if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
        }
        val code = connection.responseCode
        val stream = try {
            if (code in 200..299) connection.inputStream else connection.errorStream ?: InputStream.nullInputStream()
        } catch (ex: IOException) {
            connection.disconnect()
            throw ex
        }
        return RawConnection(
            code = code,
            location = connection.getHeaderField("Location"),
            contentLength = connection.contentLengthLong.takeIf { it >= 0L } ?: -1L,
            contentRange = connection.getHeaderField("Content-Range"),
            body = stream,
            release = connection::disconnect,
        )
    }
}

/**
 * Downloads [url] into [destination]. A sibling `.tmp` file keeps a partial body so the
 * next call can send `Range`. A SHA-256 mismatch deletes the temp file and any previous
 * destination. Cancellation leaves the temp file in place.
 */
internal suspend fun runDownload(
    transport: DownloadTransport,
    destination: File,
    url: String,
    expectedSha256: String,
    fallbackTotal: Long,
    report: (DownloadStatus) -> Unit,
    isCancelled: () -> Boolean = { false },
    verifySha: Boolean = true,
): DownloadStatus {
    destination.parentFile?.mkdirs()
    val tmp = File(destination.parentFile, destination.name + ".tmp")
    var offset = if (tmp.isFile) tmp.length() else 0L
    val startedAt = System.nanoTime()
    try {
        if (isCancelled() || !currentCoroutineContext().isActive) throw CancellationException()
        transport.open(url, offset).use { stream ->
            if (stream.code == 416) {
                if (!tmp.isFile) return failed(report, "远端不接受续传")
            } else if (stream.code != 200 && stream.code != 206) {
                return failed(report, "下载失败 HTTP ${stream.code}")
            } else {
                if (stream.code == 200 && offset > 0L) {
                    tmp.delete()
                    offset = 0L
                }
                val total = when {
                    stream.totalLength > 0L -> stream.totalLength
                    stream.contentLength > 0L && stream.code == 206 -> offset + stream.contentLength
                    stream.contentLength > 0L -> stream.contentLength
                    fallbackTotal > 0L -> fallbackTotal
                    else -> -1L
                }
                var downloaded = offset
                val append = stream.code == 206 && offset > 0L
                FileOutputStream(tmp, append).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled() || !currentCoroutineContext().isActive) throw CancellationException()
                        val count = stream.body.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        val elapsed = (System.nanoTime() - startedAt) / 1_000_000_000.0
                        val speed = if (elapsed > 0.05) ((downloaded - offset) / elapsed).toLong() else 0L
                        val knownTotal = if (total > 0L) total else downloaded
                        report(DownloadStatus.Downloading(downloaded, knownTotal, speed))
                    }
                }
            }
        }
        report(DownloadStatus.Verifying)
        if (!tmp.isFile) return failed(report, "下载内容为空")
        if (verifySha) {
            val actual = sha256(tmp)
            if (!actual.equals(expectedSha256, ignoreCase = true)) {
                tmp.delete()
                destination.delete()
                val error = DownloadStatus.Error("SHA-256 不匹配，已删除损坏文件")
                report(error)
                return error
            }
        }
        if (destination.exists() && !destination.delete()) {
            return failed(report, "无法替换已有文件")
        }
        if (!tmp.renameTo(destination)) {
            tmp.delete()
            return failed(report, "无法保存文件")
        }
        val done = DownloadStatus.Completed
        report(done)
        return done
    } catch (ex: CancellationException) {
        throw ex
    } catch (ex: Exception) {
        return failed(report, ex.message ?: "下载失败")
    }
}

internal fun mirrorFailureCanRetry(status: DownloadStatus): Boolean {
    val message = (status as? DownloadStatus.Error)?.message.orEmpty()
    if (message.isEmpty()) return false
    return message.contains("HTTP") ||
        message.contains("SHA-256") ||
        message.contains("超时") ||
        message.contains("timed out", ignoreCase = true) ||
        message.contains("timeout", ignoreCase = true) ||
        message.contains("UnknownHost") ||
        message.contains("下载失败") ||
        message.contains("连接")
}

/**
 * Tries [mirrors] in preference order. A timeout, DNS failure, non-success HTTP status,
 * or SHA-256 mismatch moves to the next mirror. A bad checksum already deletes `.tmp`.
 */
internal suspend fun runMirroredDownload(
    transport: DownloadTransport,
    destination: File,
    mirrors: List<dev.cartridge.data.catalog.DownloadMirror>,
    preference: dev.cartridge.data.catalog.MirrorPreference,
    expectedSha256: String,
    fallbackTotal: Long,
    report: (DownloadStatus) -> Unit,
    onMirror: (dev.cartridge.data.catalog.DownloadMirror) -> Unit = {},
    isCancelled: () -> Boolean = { false },
    verifySha: Boolean = true,
): DownloadStatus {
    val ordered = dev.cartridge.data.catalog.orderMirrors(mirrors, preference)
    if (ordered.isEmpty()) return failed(report, "没有可用的下载源")
    var last: DownloadStatus = DownloadStatus.Error("没有可用的下载源")
    val tmp = File(destination.parentFile, destination.name + ".tmp")
    for ((index, mirror) in ordered.withIndex()) {
        if (index > 0 && tmp.isFile) {
            val expected = fallbackTotal
            if (expected > 0L && tmp.length() > expected) tmp.delete()
        }
        onMirror(mirror)
        val status = runDownload(
            transport = transport,
            destination = destination,
            url = mirror.url,
            expectedSha256 = expectedSha256,
            fallbackTotal = fallbackTotal,
            report = report,
            isCancelled = isCancelled,
            verifySha = verifySha,
        )
        if (status is DownloadStatus.Completed) return status
        last = status
        if (index == ordered.lastIndex || !mirrorFailureCanRetry(status)) return status
    }
    return last
}

private fun failed(report: (DownloadStatus) -> Unit, message: String): DownloadStatus {
    val error = DownloadStatus.Error(message)
    report(error)
    return error
}

internal class ModelDownloader(
    private val transport: DownloadTransport,
    private val scope: CoroutineScope,
) {
    private val jobs = mutableMapOf<String, Job>()
    private val _states = MutableStateFlow<Map<String, DownloadStatus>>(emptyMap())
    val states: StateFlow<Map<String, DownloadStatus>> = _states.asStateFlow()

    fun download(id: String, destination: File, url: String, sha256: String, bytes: Long) {
        synchronized(jobs) {
            jobs[id]?.cancel()
            jobs[id] = scope.launch(Dispatchers.IO) {
                val self = coroutineContext.job
                try {
                    runDownload(transport, destination, url, sha256, bytes, { status ->
                        _states.update { it + (id to status) }
                    })
                } catch (_: CancellationException) {
                    synchronized(jobs) {
                        if (jobs[id] === self) {
                            _states.update { it + (id to DownloadStatus.Idle) }
                        }
                    }
                }
            }
        }
    }

    fun cancel(id: String) {
        synchronized(jobs) {
            jobs.remove(id)?.cancel()
        }
        _states.update { it + (id to DownloadStatus.Idle) }
    }
}
