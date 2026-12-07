package dev.cartridge.data

import java.io.File
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal enum class CatalogKind {
    BASE,
    MMPROJ,
    CARTRIDGE,
}

internal data class CatalogEntry(
    val id: String,
    val name: String,
    val summary: String,
    val parameters: String,
    val quant: String,
    val bytes: Long,
    val memoryMb: Int,
    val url: String,
    val sha256: String,
    val fileName: String,
    val kind: CatalogKind,
    val baseSha256: String,
)

internal data class ResourceCatalog(
    val models: List<CatalogEntry>,
    val cartridges: List<CatalogEntry>,
) {
    val entries: List<CatalogEntry> = models + cartridges

    fun find(id: String): CatalogEntry? = entries.firstOrNull { it.id == id }
}

internal object CatalogRepository {
    val catalog: ResourceCatalog by lazy { parseCatalog(BUILTIN_JSON) }
}

internal fun parseCatalog(text: String): ResourceCatalog {
    val root = try {
        Json.parseToJsonElement(text).jsonObject
    } catch (_: Exception) {
        throw IllegalArgumentException("推荐目录不是合法 JSON")
    }
    val models = root.array("models").map { parseEntry(it, cartridge = false) }
    val cartridges = root.array("cartridges").map { parseEntry(it, cartridge = true) }
    val ids = (models + cartridges).map { it.id }
    if (ids.size != ids.distinct().size) throw IllegalArgumentException("推荐目录 id 重复")
    return ResourceCatalog(models, cartridges)
}

internal fun catalogDestination(filesRoot: File, entry: CatalogEntry): File {
    val folder = if (entry.kind == CatalogKind.CARTRIDGE) File(filesRoot, "downloads") else File(filesRoot, "models")
    return File(folder, entry.fileName)
}

internal fun installedCatalogIds(filesRoot: File, catalog: ResourceCatalog = CatalogRepository.catalog): Set<String> =
    catalog.entries.filter { catalogDestination(filesRoot, it).isFile }.map { it.id }.toSet()

internal fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "—"
    val gb = bytes / 1024.0 / 1024.0 / 1024.0
    if (gb >= 0.95) return String.format(Locale.US, "%.1f GB", gb)
    val mb = bytes / 1024.0 / 1024.0
    return String.format(Locale.US, "%.0f MB", mb)
}

internal fun formatMemory(memoryMb: Int): String {
    if (memoryMb <= 0) return ""
    if (memoryMb >= 1024) return String.format(Locale.US, "约 %.1f GB", memoryMb / 1024.0)
    return "约 $memoryMb MB"
}

/** Badge shown when this entry belongs to the model that is already loaded. */
internal fun catalogBadge(entry: CatalogEntry, loadedSha256: String): String? {
    if (loadedSha256.isBlank()) return null
    return when (entry.kind) {
        CatalogKind.BASE -> if (entry.sha256.equals(loadedSha256, ignoreCase = true)) "当前基座" else null
        CatalogKind.MMPROJ, CatalogKind.CARTRIDGE ->
            if (entry.baseSha256.equals(loadedSha256, ignoreCase = true)) "与当前基座匹配" else null
    }
}

private fun parseEntry(element: JsonObject, cartridge: Boolean): CatalogEntry {
    val id = element.required("id").also(::requireCatalogId)
    val kind = if (cartridge) {
        CatalogKind.CARTRIDGE
    } else {
        when (element.required("kind")) {
            "base" -> CatalogKind.BASE
            "mmproj" -> CatalogKind.MMPROJ
            else -> throw IllegalArgumentException("未知资源类型")
        }
    }
    val sha = element.required("sha256").lowercase()
    if (!sha.matches(SHA256)) throw IllegalArgumentException("sha256 必须是 64 位十六进制")
    val url = element.required("url")
    if (!url.startsWith("https://")) throw IllegalArgumentException("下载地址必须是 https")
    val fileName = element.required("file_name")
    if (!fileName.matches(FILE_NAME)) throw IllegalArgumentException("文件名不合法")
    val bytes = element.long("bytes")
    if (bytes < 0L) throw IllegalArgumentException("文件大小不合法")
    val baseSha = when (kind) {
        CatalogKind.BASE -> sha
        CatalogKind.MMPROJ, CatalogKind.CARTRIDGE -> {
            val value = element.required("base_sha256").lowercase()
            if (!value.matches(SHA256)) throw IllegalArgumentException("base_sha256 必须是 64 位十六进制")
            value
        }
    }
    return CatalogEntry(
        id = id,
        name = element.required("name"),
        summary = element.optional("summary").orEmpty(),
        parameters = element.optional("parameters").orEmpty(),
        quant = element.optional("quant").orEmpty(),
        bytes = bytes,
        memoryMb = element.int("memory_mb"),
        url = url,
        sha256 = sha,
        fileName = fileName,
        kind = kind,
        baseSha256 = baseSha,
    )
}

private fun requireCatalogId(id: String) {
    if (!id.matches(Regex("[A-Za-z0-9._-]{1,64}"))) {
        throw IllegalArgumentException("id 不合法")
    }
}

private fun JsonObject.array(name: String): List<JsonObject> {
    val value = this[name] as? JsonArray ?: throw IllegalArgumentException("目录缺少 $name")
    return value.map { it.jsonObject }
}

private fun JsonObject.required(name: String): String =
    optional(name) ?: throw IllegalArgumentException("目录缺少 $name")

private fun JsonObject.optional(name: String): String? {
    val value = this[name] ?: return null
    return value.jsonPrimitive.contentOrNull?.trim()?.ifEmpty { null }
}

private fun JsonObject.long(name: String): Long {
    val primitive = this[name] as? JsonPrimitive ?: return 0L
    return primitive.content.toLongOrNull() ?: throw IllegalArgumentException("$name 不是整数")
}

private fun JsonObject.int(name: String): Int {
    val primitive = this[name] as? JsonPrimitive ?: return 0
    return primitive.content.toIntOrNull() ?: throw IllegalArgumentException("$name 不是整数")
}

private val SHA256 = Regex("[a-f0-9]{64}")
private val FILE_NAME = Regex("[A-Za-z0-9._-]{1,80}")

private const val Q4KM_SHA = "626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d"
private const val VL_SHA = "d02fe9b69ad8cadbbd228e387667af66612c44bed29ffc8eb1e7caf9ac486c12"

/**
 * Official Qwen / ggml-org LFS hashes. Starter cartridges point at the GitHub
 * release; those assets are not published yet, so their checksums stay placeholders
 * and a mismatched body is deleted.
 */
private val BUILTIN_JSON = """
{
  "models": [
    {
      "id": "qwen25-3b-q4km",
      "name": "Qwen2.5-3B-Instruct",
      "summary": "通用对话基座",
      "parameters": "3B",
      "quant": "Q4_K_M",
      "bytes": 2104932768,
      "memory_mb": 2865,
      "url": "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf",
      "sha256": "$Q4KM_SHA",
      "file_name": "qwen2.5-3b-instruct-q4_k_m.gguf",
      "kind": "base"
    },
    {
      "id": "qwen25-3b-q4_0",
      "name": "Qwen2.5-3B-Instruct",
      "summary": "更小的通用对话基座",
      "parameters": "3B",
      "quant": "Q4_0",
      "bytes": 1997879712,
      "memory_mb": 2700,
      "url": "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_0.gguf",
      "sha256": "670d82d0fbee6289b661eb323612c65bd2e97ec8c65cdbd9131aa44d30e9816a",
      "file_name": "qwen2.5-3b-instruct-q4_0.gguf",
      "kind": "base"
    },
    {
      "id": "qwen25-vl-3b-q4km",
      "name": "Qwen2.5-VL-3B-Instruct",
      "summary": "可看图的语言基座，需再挂载配套投影",
      "parameters": "3B",
      "quant": "Q4_K_M",
      "bytes": 1929901056,
      "memory_mb": 2600,
      "url": "https://huggingface.co/ggml-org/Qwen2.5-VL-3B-Instruct-GGUF/resolve/main/Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf",
      "sha256": "$VL_SHA",
      "file_name": "Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf",
      "kind": "base"
    },
    {
      "id": "qwen25-vl-3b-mmproj",
      "name": "Qwen2.5-VL-3B mmproj",
      "summary": "配套视觉投影",
      "parameters": "3B",
      "quant": "Q8_0",
      "bytes": 844757728,
      "memory_mb": 806,
      "url": "https://huggingface.co/ggml-org/Qwen2.5-VL-3B-Instruct-GGUF/resolve/main/mmproj-Qwen2.5-VL-3B-Instruct-Q8_0.gguf",
      "sha256": "980c9b2f78c04e6cff93d277ada09e768394f112d75db3b4e9dea8a69f9fb904",
      "file_name": "mmproj-Qwen2.5-VL-3B-Instruct-Q8_0.gguf",
      "kind": "mmproj",
      "base_sha256": "$VL_SHA"
    }
  ],
  "cartridges": [
    {
      "id": "json-extractor",
      "name": "严格 JSON 提取器",
      "summary": "示例包发布后可下载。只输出 JSON，适配 Qwen2.5-3B Q4_K_M。",
      "quant": "LoRA",
      "bytes": 0,
      "url": "https://github.com/ccui1207/Cartridge/releases/download/v0.3.0/json-extractor.cartridge",
      "sha256": "0000000000000000000000000000000000000000000000000000000000000001",
      "file_name": "json-extractor.cartridge",
      "base_sha256": "$Q4KM_SHA"
    },
    {
      "id": "brief-zh",
      "name": "简短中文回答",
      "summary": "示例包发布后可下载。回答保持简短，适配 Qwen2.5-3B Q4_K_M。",
      "quant": "LoRA",
      "bytes": 0,
      "url": "https://github.com/ccui1207/Cartridge/releases/download/v0.3.0/brief-zh.cartridge",
      "sha256": "0000000000000000000000000000000000000000000000000000000000000002",
      "file_name": "brief-zh.cartridge",
      "base_sha256": "$Q4KM_SHA"
    }
  ]
}
"""
