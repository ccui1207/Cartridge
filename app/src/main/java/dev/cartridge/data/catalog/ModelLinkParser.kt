package dev.cartridge.data.catalog

import java.net.URI

data class ParsedModelLink(
    val source: MirrorSource,
    val url: String,
    val fileName: String,
)

private val FILE_NAME = Regex("[A-Za-z0-9._-]{1,80}")

/** Accepts a ModelScope or Hugging Face file URL that points at a `.gguf`. */
fun parseModelLink(raw: String): ParsedModelLink? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val uri = try {
        URI(trimmed)
    } catch (_: Exception) {
        return null
    }
    if (!uri.scheme.equals("https", ignoreCase = true)) return null
    val host = uri.host?.lowercase() ?: return null
    val source = when {
        host == "huggingface.co" || host == "hf.co" || host.endsWith(".hf.co") -> MirrorSource.HUGGINGFACE
        host == "modelscope.cn" || host.endsWith(".modelscope.cn") -> MirrorSource.MODELSCOPE
        else -> return null
    }
    val path = uri.path ?: return null
    if (!path.contains("/resolve/")) return null
    val fileName = path.substringAfterLast('/').substringBefore('?')
    if (!fileName.endsWith(".gguf", ignoreCase = true) || !fileName.matches(FILE_NAME)) return null
    return ParsedModelLink(source, trimmed.substringBefore('#'), fileName)
}
