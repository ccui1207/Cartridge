package dev.cartridge.data

import java.io.File

/** `model-00001-of-00004.gguf`: the naming llama.cpp uses for sharded GGUFs. */
internal data class SplitGgufName(val index: Int, val total: Int) {
    val isFirst: Boolean get() = index == 1
}

internal val SPLIT_GGUF_PATTERN = Regex("""^(.*)-(\d{5})-of-(\d{5})\.gguf$""", RegexOption.IGNORE_CASE)

internal fun parseSplitGgufName(fileName: String): SplitGgufName? {
    val match = SPLIT_GGUF_PATTERN.matchEntire(fileName) ?: return null
    val index = match.groupValues[2].toIntOrNull() ?: return null
    val total = match.groupValues[3].toIntOrNull() ?: return null
    if (index < 1 || total < 1 || index > total || total > 99_999) return null
    return SplitGgufName(index, total)
}

internal fun isSplitGgufName(fileName: String): Boolean = parseSplitGgufName(fileName) != null

/** Common prefix shared by every shard of a group, e.g. `model`. */
internal fun splitGroupPrefix(fileName: String): String? =
    SPLIT_GGUF_PATTERN.matchEntire(fileName)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

/** Number of shards a name announces, or null when the name is not a shard. */
internal fun splitTotal(fileName: String): Int? = parseSplitGgufName(fileName)?.total

/**
 * Orders a complete shard set by index. Returns null unless the files are one group with
 * indices 1..total. A single file (non-sharded) returns null as well; callers treat it
 * as a plain model.
 */
internal fun completeSplitGroup(files: List<File>): List<File>? {
    if (files.size < 2) return null
    val parsed = files.map { file ->
        val name = parseSplitGgufName(file.name) ?: return null
        file to name
    }
    val total = parsed.first().second.total
    val prefix = splitGroupPrefix(parsed.first().first.name) ?: return null
    if (parsed.size != total) return null
    if (parsed.any { it.second.total != total }) return null
    if (parsed.any { splitGroupPrefix(it.first.name) != prefix }) return null
    val ordered = parsed.sortedBy { it.second.index }
    if (ordered.map { it.second.index } != (1..total).toList()) return null
    return ordered.map { it.first }
}

/** Same as [completeSplitGroup] but from display names, for the pre-import check. */
internal fun completeSplitGroupNames(names: List<String>): List<String>? {
    if (names.size < 2) return null
    val parsed = names.map { name ->
        val split = parseSplitGgufName(name) ?: return null
        name to split
    }
    val total = parsed.first().second.total
    val prefix = splitGroupPrefix(parsed.first().first) ?: return null
    if (parsed.size != total) return null
    if (parsed.any { it.second.total != total }) return null
    if (parsed.any { splitGroupPrefix(it.first) != prefix }) return null
    val ordered = parsed.sortedBy { it.second.index }
    if (ordered.map { it.second.index } != (1..total).toList()) return null
    return ordered.map { it.first }
}

/** All shard files that belong to [first] when they sit in the same directory. */
internal fun splitSiblings(first: File): List<File>? {
    val name = first.name
    val total = splitTotal(name) ?: return null
    val prefix = splitGroupPrefix(name) ?: return null
    val parent = first.parentFile ?: return null
    val siblings = (1..total).map { index ->
        File(parent, "$prefix-${index.toString().padStart(5, '0')}-of-${total.toString().padStart(5, '0')}.gguf")
    }
    return siblings.takeIf { candidates -> candidates.all { it.isFile } }
}
