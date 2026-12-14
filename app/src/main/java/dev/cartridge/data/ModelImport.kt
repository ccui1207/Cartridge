package dev.cartridge.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import dev.cartridge.data.modality.GgufHeaderInspector
import dev.cartridge.data.modality.ModelImportReport
import dev.cartridge.data.modality.buildImportReport

/** Preview and copy must refer to the same documents in the same shard order. */
internal data class ModelImport(val files: List<ModelDocument>, val report: ModelImportReport)

internal data class ModelDocument(val uri: Uri, val name: String, val bytes: Long)

internal fun ContentResolver.prepareModelImport(uris: List<Uri>, invalidSelection: String): ModelImport {
    require(uris.isNotEmpty())
    val documents = uris.map { document(it) }
    val names = completeSplitGroupNames(documents.map { it.name })
    val ordered = if (names == null) documents else {
        val byName = documents.associateBy { it.name }
        names.map(byName::getValue)
    }
    val first = ordered.first()
    val header = openInputStream(first.uri)?.use { GgufHeaderInspector.inspect(it) }
    val report = buildImportReport(first.name, ordered.sumOf { it.bytes }, header, names?.size)
    return ModelImport(
        files = ordered,
        report = if (names == null && ordered.size > 1) report.copy(blocker = invalidSelection) else report,
    )
}

private fun ContentResolver.document(uri: Uri): ModelDocument {
    var name = uri.lastPathSegment ?: "model.gguf"
    var bytes = 0L
    val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
    query(uri, columns, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val label = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val size = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (label >= 0) cursor.getString(label)?.takeIf { it.isNotBlank() }?.let { name = it }
            if (size >= 0 && !cursor.isNull(size)) bytes = cursor.getLong(size).coerceAtLeast(0L)
        }
    }
    return ModelDocument(uri, name, bytes)
}

/** Limit the local filename, preserving the suffix llama.cpp uses to find sibling shards. */
internal fun importFileName(displayName: String): String {
    val name = displayName.replace('\\', '/').substringAfterLast('/')
        .takeUnless { it.isBlank() || it == "." || it == ".." } ?: return "base.gguf"
    val prefix = splitGroupPrefix(name)
    val suffix = when {
        prefix != null -> name.substring(prefix.length).lowercase()
        name.endsWith(".gguf", ignoreCase = true) -> ".gguf"
        else -> ""
    }
    return name.dropLast(suffix.length).take(80 - suffix.length) + suffix
}
