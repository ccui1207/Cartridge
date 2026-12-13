package dev.cartridge.data.catalog

import dev.cartridge.localized
import dev.cartridge.data.modality.ModelModality
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

data class RemoteRepoResult(
    val source: MirrorSource,
    val title: String,
    val isDirectLink: Boolean,
    val models: List<RemoteModelOption>,
) {
    val onlySplitShards: Boolean
        get() = models.isNotEmpty() && models.all { it.isSplitShard }
}

data class RemoteModelOption(val model: Artifact, val mmproj: Artifact? = null) {
    val isSplitShard: Boolean
        get() = isSplitGguf(model.fileName)

    val modality: ModelModality
        get() = if (mmproj == null) ModelModality.TEXT else ModelModality.MULTIMODAL_VISION
}

internal data class RemoteRepoResponse(
    val code: Int,
    val headers: Map<String, String> = emptyMap(),
    val body: String = "",
) {
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

internal class RemoteRepoResolver(
    private val request: (method: String, url: String) -> RemoteRepoResponse = ::requestRemoteRepo,
) {
    suspend fun resolve(raw: String): RemoteRepoResult = runInterruptible(Dispatchers.IO) {
        val link = parseRemoteLocation(raw)
        if (link.filePath == null) resolveRepository(link) else resolveDirectLink(link)
    }

    private fun resolveRepository(link: RemoteLocation): RemoteRepoResult {
        val response = fetch(link, "GET", link.apiUrl())
        checkResponse(link.source, response.code)
        val json = try {
            Json.parseToJsonElement(response.body) as? JsonObject
        } catch (e: SerializationException) {
            throw IOException(localized("无法读取${mirrorLabel(link.source)}的仓库文件列表。", "Could not read files from ${mirrorLabel(link.source)}."), e)
        } ?: throw IOException(localized("无法读取${mirrorLabel(link.source)}的仓库文件列表。", "Could not read files from ${mirrorLabel(link.source)}."))

        val files = when (link.source) {
            MirrorSource.HUGGINGFACE -> json["siblings"] as? JsonArray
            MirrorSource.MODELSCOPE -> if (json.primitive("Success")?.booleanOrNull != false) {
                (json["Data"] as? JsonObject)?.get("Files") as? JsonArray
            } else {
                null
            }
        } ?: throw IOException(localized("无法获取${mirrorLabel(link.source)}的仓库文件列表，请检查仓库是否公开。", "Check that the repository on ${mirrorLabel(link.source)} is public."))

        // Keep the Hugging Face download URL tied to the metadata's commit when available.
        val downloadLink = if (link.source == MirrorSource.HUGGINGFACE) {
            link.copy(revision = json.text("sha")?.takeIf(COMMIT_ID::matches) ?: link.revision)
        } else {
            link
        }
        val artifacts = files.mapNotNull { file ->
            (file as? JsonObject)?.let { repositoryArtifact(downloadLink, it) }
        }.distinctBy { it.id }
        val (projectors, bases) = artifacts.partition { it.type == ArtifactType.MMPROJ }
        val availableProjectors = projectors.filterNot { isSplitGguf(it.fileName) }
        val options = bases.map { base ->
            val companion = if (isSplitGguf(base.fileName)) null else companionFor(base, availableProjectors)
            RemoteModelOption(base, companion)
        }
        if (options.isEmpty()) throw IOException(localized("仓库里没有找到可导入的 GGUF 主模型。", "No supported GGUF models found."))

        return RemoteRepoResult(link.source, link.repo, isDirectLink = false, models = options)
    }

    private fun resolveDirectLink(link: RemoteLocation): RemoteRepoResult {
        val path = checkNotNull(link.filePath)
        val name = path.substringAfterLast('/')
        val url = link.fileUrl(path)
        val metadata = if (isSplitGguf(name)) FileMetadata(0L, "") else probeFile(link, url)
        val artifact = createArtifact(link.source, path, url, metadata.sizeBytes, metadata.sha256)
        return RemoteRepoResult(link.source, name, isDirectLink = true, models = listOf(RemoteModelOption(artifact)))
    }

    private fun probeFile(link: RemoteLocation, initialUrl: String): FileMetadata {
        var url = initialUrl
        var size = 0L
        var sha = ""
        repeat(MAX_REDIRECTS + 1) {
            val response = fetch(link, "HEAD", url)
            val linkedSize = response.header("X-Linked-Size").positiveBytes()
            size = linkedSize.takeIf { it > 0L } ?: size
            sha = sha.ifEmpty {
                val linkedEtag = response.header("X-Linked-Etag").takeIf { link.source == MirrorSource.HUGGINGFACE }
                sequenceOf(response.header("X-Checksum-Sha256"), response.header("X-Sha256"), linkedEtag)
                    .map(::normalizedSha).firstOrNull(String::isNotEmpty).orEmpty()
            }
            if (response.code !in REDIRECT_CODES) {
                // Some file hosts support GET but do not implement HEAD.
                if (response.code == 405 || response.code == 501) return FileMetadata(size, sha)
                checkResponse(link.source, response.code)
                if (size == 0L) size = response.header("Content-Length").positiveBytes()
                return FileMetadata(size, sha)
            }
            val target = redirectTarget(url, response.header("Location"), link.source)
            if (size > 0L) return FileMetadata(size, sha)
            url = target
        }
        throw IOException(localized("文件链接重定向次数过多。", "Too many redirects."))
    }

    private fun fetch(link: RemoteLocation, method: String, url: String): RemoteRepoResponse = try {
        request(method, url)
    } catch (e: IOException) {
        val message = when (link.source) {
            MirrorSource.HUGGINGFACE -> localized("无法连接 Hugging Face，请检查当前网络，或改用魔搭（ModelScope）仓库链接导入。", "Cannot reach Hugging Face. Check your network or try a ModelScope link.")
            MirrorSource.MODELSCOPE -> localized("无法连接魔搭，请检查网络后重试。", "Cannot reach ModelScope. Check your network and retry.")
        }
        throw IOException(message, e)
    }

    private fun checkResponse(source: MirrorSource, code: Int) {
        if (code !in 200..299) {
            throw IOException(localized("${mirrorLabel(source)}返回 HTTP $code，请检查链接和公开访问权限。", "${mirrorLabel(source)} returned HTTP $code. Check the URL and public access."))
        }
    }
}

private data class FileMetadata(val sizeBytes: Long, val sha256: String)

private data class RemoteLocation(
    val source: MirrorSource,
    val repo: String,
    val revision: String,
    val filePath: String? = null,
    val rawQuery: String? = null,
) {
    fun apiUrl(): String = when (source) {
        MirrorSource.HUGGINGFACE -> {
            val revisionSuffix = if (revision == "main") "" else "/revision/${escapePath(revision)}"
            "https://huggingface.co/api/models/$repo$revisionSuffix?blobs=true"
        }
        MirrorSource.MODELSCOPE ->
            "https://modelscope.cn/api/v1/models/$repo/repo/files?Revision=master&Recursive=True"
    }

    fun fileUrl(path: String): String {
        val origin = when (source) {
            MirrorSource.HUGGINGFACE -> "https://huggingface.co"
            MirrorSource.MODELSCOPE -> "https://modelscope.cn/models"
        }
        val querySuffix = rawQuery?.let { "?$it" }.orEmpty()
        return "$origin/$repo/resolve/${escapePath(revision)}/${escapePath(path)}$querySuffix"
    }
}

private fun parseRemoteLocation(raw: String): RemoteLocation {
    val input = raw.trim()
    val shortcut = input.split('/')
    if (shortcut.size == 2 && shortcut.all(REPO_SEGMENT::matches)) {
        return RemoteLocation(MirrorSource.HUGGINGFACE, input, "main")
    }

    val uri = runCatching { URI(input) }.getOrNull()
    require(uri != null && uri.isAbsolute) { localized("请输入魔搭或 Hugging Face 仓库链接、GGUF 直链或 owner/repo。", "Enter a ModelScope or Hugging Face link, a GGUF download URL or owner/repo.") }
    val source = when (uri.host?.lowercase()) {
        "huggingface.co" -> MirrorSource.HUGGINGFACE
        "modelscope.cn", "www.modelscope.cn" -> MirrorSource.MODELSCOPE
        else -> throw IllegalArgumentException(localized("不支持该域名，仅接受 modelscope.cn、www.modelscope.cn 和 huggingface.co。", "Unsupported domain. Use modelscope.cn, www.modelscope.cn or huggingface.co."))
    }
    require(isSafeHttps(uri)) { localized("请使用标准 HTTPS 链接。", "Use a standard HTTPS link.") }

    val segments = uri.rawPath.orEmpty().trim('/').split('/').map { URI("/$it").path.removePrefix("/") }
    require(segments.all(::isSafePathSegment)) { localized("链接包含无效的路径。", "Invalid URL path.") }
    val ids = when (source) {
        MirrorSource.HUGGINGFACE -> segments
        MirrorSource.MODELSCOPE -> {
            require(segments.firstOrNull() == "models") { localized("魔搭模型链接应以 /models/ 开头。", "ModelScope paths must begin with /models/.") }
            segments.drop(1)
        }
    }
    require(ids.size >= 2 && ids.take(2).all(REPO_SEGMENT::matches)) { localized("链接缺少有效的 owner/repo。", "Invalid or missing owner/repo.") }
    val repo = ids.take(2).joinToString("/")
    val route = ids.drop(2)
    val defaultRevision = if (source == MirrorSource.HUGGINGFACE) "main" else "master"
    if (route.isEmpty() || (source == MirrorSource.MODELSCOPE && route == listOf("files"))) {
        return RemoteLocation(source, repo, defaultRevision)
    }
    if (source == MirrorSource.HUGGINGFACE && route.size == 2 && route[0] == "tree") {
        return RemoteLocation(source, repo, route[1])
    }
    val filePrefixSize = when {
        route[0] == "resolve" -> 1
        source == MirrorSource.HUGGINGFACE && route[0] == "blob" -> 1
        source == MirrorSource.MODELSCOPE && route.take(2) == listOf("file", "view") -> 2
        else -> 0
    }
    require(filePrefixSize > 0 && route.size >= filePrefixSize + 2 && route.last().endsWith(".gguf", ignoreCase = true)) {
        localized("请输入有效的模型仓库链接或 .gguf 文件直链。", "Enter a valid repository or .gguf URL.")
    }
    return RemoteLocation(source, repo, route[filePrefixSize], route.drop(filePrefixSize + 1).joinToString("/"), uri.rawQuery)
}

private fun repositoryArtifact(link: RemoteLocation, file: JsonObject): Artifact? {
    val lfs = file["lfs"] as? JsonObject
    val path = when (link.source) {
        MirrorSource.HUGGINGFACE -> file.text("rfilename")
        MirrorSource.MODELSCOPE -> {
            if (file.text("Type").equals("tree", ignoreCase = true)) return null
            file.text("Path") ?: file.text("Name")
        }
    } ?: return null
    if (!path.endsWith(".gguf", ignoreCase = true) || !path.split('/').all(::isSafePathSegment)) return null

    val (sizeBytes, sha256) = when (link.source) {
        MirrorSource.HUGGINGFACE -> (lfs?.bytes("size") ?: file.bytes("size")) to normalizedSha(lfs?.text("sha256"))
        MirrorSource.MODELSCOPE -> file.bytes("Size") to normalizedSha(file.text("Sha256"))
    }
    return createArtifact(link.source, path, link.fileUrl(path), sizeBytes ?: 0L, sha256)
}

private fun createArtifact(source: MirrorSource, path: String, url: String, size: Long, sha: String): Artifact {
    val fileName = path.substringAfterLast('/')
    val id = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    return Artifact(
        id = "remote-$id",
        type = if (isProjector(fileName)) ArtifactType.MMPROJ else ArtifactType.BASE_MODEL,
        displayName = path,
        fileName = fileName,
        sizeBytes = size,
        sha256 = sha,
        quantization = QUANTIZATION.find(fileName)?.value?.uppercase(),
        mirrors = listOf(DownloadMirror(source, url)),
    )
}

private fun companionFor(base: Artifact, projectors: List<Artifact>): Artifact? {
    val directory = base.displayName.substringBeforeLast('/', "")
    val baseName = modelNameKey(base.fileName)
    return projectors.map { projector ->
        val name = modelNameKey(projector.fileName)
        val nameMatch = if (name.isNotEmpty() && baseName.isNotEmpty() &&
            (baseName.startsWith(name) || name.startsWith(baseName))
        ) minOf(baseName.length, name.length) else 0
        projector to nameMatch
    }.minWithOrNull(compareBy<Pair<Artifact, Int>>(
        { it.first.displayName.substringBeforeLast('/', "") != directory },
        { -it.second },
        { base.quantization == null || it.first.quantization != base.quantization },
        { it.first.displayName },
    ))?.first
}

private fun modelNameKey(fileName: String): String = fileName.dropLast(".gguf".length).lowercase()
    .replace(PROJECTOR, "").replace(QUANTIZATION, "").filter(Char::isLetterOrDigit)

private fun redirectTarget(current: String, location: String?, source: MirrorSource): String {
    val uri = location?.let { runCatching { URI(current).resolve(it) }.getOrNull() }
    val host = uri?.host?.lowercase().orEmpty()
    val trustedHost = when (source) {
        MirrorSource.HUGGINGFACE -> host == "huggingface.co" || host.endsWith(".huggingface.co") || host.endsWith(".hf.co")
        MirrorSource.MODELSCOPE -> host == "modelscope.cn" || host.endsWith(".modelscope.cn") || MODELSCOPE_STORAGE.matches(host)
    }
    if (uri == null || !isSafeHttps(uri) || !trustedHost) throw IOException(localized("文件链接重定向到了不受支持的地址。", "The download redirected to an unsupported address."))
    return uri.toASCIIString()
}

private fun requestRemoteRepo(method: String, url: String): RemoteRepoResponse {
    val connection = URI(url).toURL().openConnection() as HttpURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.requestMethod = method
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.setRequestProperty("Accept", if (method == "GET") "application/json" else "*/*")
        val code = connection.responseCode
        val headers = connection.headerFields.mapNotNull { (key, values) ->
            key?.let { values.firstOrNull()?.let { value -> key to value } }
        }.toMap()
        val body = if (method == "GET" && code in 200..299) {
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } else {
            ""
        }
        return RemoteRepoResponse(code, headers, body)
    } finally {
        connection.disconnect()
    }
}

private fun isSafeHttps(uri: URI): Boolean =
    uri.scheme.equals("https", ignoreCase = true) && uri.rawUserInfo == null && uri.port in listOf(-1, 443)

private fun isSafePathSegment(value: String): Boolean =
    value.isNotEmpty() && value != "." && value != ".." && value.none { it == '/' || it == '\\' || it.isISOControl() }

private fun escapePath(value: String): String = URI(null, null, "/$value", null).toASCIIString().removePrefix("/")

private fun isProjector(fileName: String): Boolean = PROJECTOR.containsMatchIn(fileName)
private fun isSplitGguf(fileName: String): Boolean = SPLIT_GGUF.containsMatchIn(fileName)

private fun JsonObject.primitive(key: String): JsonPrimitive? = this[key] as? JsonPrimitive
private fun JsonObject.text(key: String): String? = primitive(key)?.contentOrNull?.takeIf(String::isNotBlank)
private fun JsonObject.bytes(key: String): Long? = primitive(key)?.longOrNull?.takeIf { it > 0L }
private fun String?.positiveBytes(): Long = this?.trim()?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
private fun normalizedSha(value: String?): String = value?.trim()?.removeSurrounding("\"")?.lowercase()
    ?.takeIf(SHA256::matches).orEmpty()

private const val MAX_REDIRECTS = 5
private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
private val REPO_SEGMENT = Regex("[A-Za-z0-9_][A-Za-z0-9._-]*")
private val SHA256 = Regex("[a-f0-9]{64}")
private val COMMIT_ID = Regex("[a-f0-9]{40}", RegexOption.IGNORE_CASE)
private val MODELSCOPE_STORAGE = Regex("modelscope[a-z0-9-]*\\.oss[a-z0-9-]*\\.aliyuncs\\.com")
private val PROJECTOR = Regex("mmproj|projector", RegexOption.IGNORE_CASE)
private val SPLIT_GGUF = Regex("-\\d{5}-of-\\d{5}\\.gguf$", RegexOption.IGNORE_CASE)
private val QUANTIZATION = Regex(
    "(?<![A-Za-z0-9])(?:IQ[1-4]_(?:XXS|XS|NL|S|M|L)|Q[2-8]_(?:K(?:_XXL|_XL|_[SML])?|0(?:_[48]_[48])?|1)|" +
        "TQ[12]_0|BF16|F32|F16|MXFP4)(?![A-Za-z0-9])",
    RegexOption.IGNORE_CASE,
)
