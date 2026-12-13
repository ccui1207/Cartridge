package dev.cartridge.data

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * One base model that Cartridge loaded at least once. The GGUF stays on disk after a
 * switch, so the model hub can map it again without importing the file a second time.
 */
internal data class StoredModel(
    val sha256: String,
    val path: String,
    val label: String,
    val bytes: Long,
    val addedAt: Long,
    val lastUsedAt: Long,
    val lastCartridgeId: String? = null,
    val projectionPath: String? = null,
)

/** Most recently used first. Malformed records are dropped instead of failing the whole list. */
internal fun decodeModels(raw: String): List<StoredModel> {
    if (raw.isBlank()) return emptyList()
    val elements = runCatching { Json.parseToJsonElement(raw).jsonArray }.getOrNull() ?: return emptyList()
    val seen = HashSet<String>()
    return elements.mapNotNull { element ->
        val obj = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
        val sha = obj.text("sha256")?.lowercase()?.takeIf { SHA256_PATTERN.matches(it) } ?: return@mapNotNull null
        val path = obj.text("path")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        if (!seen.add(sha)) return@mapNotNull null
        StoredModel(
            sha256 = sha,
            path = path,
            label = obj.text("label")?.takeIf { it.isNotBlank() } ?: path.substringAfterLast('/'),
            bytes = obj.number("bytes") ?: 0L,
            addedAt = obj.number("addedAt") ?: 0L,
            lastUsedAt = obj.number("lastUsedAt") ?: 0L,
            lastCartridgeId = obj.text("lastCartridgeId")?.takeIf { it.isNotBlank() },
            projectionPath = obj.text("projectionPath")?.takeIf { it.isNotBlank() },
        )
    }.sortedByDescending { it.lastUsedAt }
}

internal fun encodeModels(models: List<StoredModel>): String = buildJsonArray {
    models.forEach { model ->
        add(
            buildJsonObject {
                put("sha256", model.sha256)
                put("path", model.path)
                put("label", model.label)
                put("bytes", model.bytes)
                put("addedAt", model.addedAt)
                put("lastUsedAt", model.lastUsedAt)
                put("lastCartridgeId", model.lastCartridgeId?.let(::JsonPrimitive) ?: JsonNull)
                put("projectionPath", model.projectionPath?.let(::JsonPrimitive) ?: JsonNull)
            },
        )
    }
}.toString()

/**
 * Adds [entry] or refreshes the record with the same SHA-256. The record keeps the
 * original `addedAt` and the previously mounted cartridge when the new entry has none.
 * A different model that pointed at the same path is dropped, because the file changed.
 */
internal fun upsertModel(models: List<StoredModel>, entry: StoredModel): List<StoredModel> {
    val sha = entry.sha256.lowercase()
    val existing = models.firstOrNull { it.sha256.equals(sha, ignoreCase = true) }
    val merged = entry.copy(
        sha256 = sha,
        addedAt = existing?.addedAt ?: entry.addedAt,
        lastCartridgeId = entry.lastCartridgeId ?: existing?.lastCartridgeId,
    )
    return (models.filterNot { it.sha256.equals(sha, ignoreCase = true) || it.path == entry.path } + merged)
        .sortedByDescending { it.lastUsedAt }
}

internal fun withCartridge(models: List<StoredModel>, sha256: String, cartridgeId: String?): List<StoredModel> =
    models.map { model ->
        if (model.sha256.equals(sha256, ignoreCase = true)) model.copy(lastCartridgeId = cartridgeId) else model
    }

internal fun withProjection(models: List<StoredModel>, sha256: String, path: String?): List<StoredModel> =
    models.map { model ->
        if (model.sha256.equals(sha256, ignoreCase = true)) model.copy(projectionPath = path) else model
    }

internal fun dropModel(models: List<StoredModel>, sha256: String): List<StoredModel> =
    models.filterNot { it.sha256.equals(sha256, ignoreCase = true) }

/** Library models whose file still exists, keeping the most-recently-used order. */
internal fun availableModels(models: List<StoredModel>, exists: (String) -> Boolean): List<StoredModel> =
    models.filter { exists(it.path) }

/** Shared preferences backing for the model library. */
internal class ModelLibraryStore(context: Context) {
    private val preferences = context.getSharedPreferences("cartridge_models", Context.MODE_PRIVATE)

    fun read(): List<StoredModel> = decodeModels(preferences.getString(KEY, "").orEmpty())

    fun write(models: List<StoredModel>) {
        preferences.edit().putString(KEY, encodeModels(models)).apply()
    }

    /** True once the one-time scan for models left on disk by older builds has finished. */
    var scanDone: Boolean
        get() = preferences.getBoolean(SCAN_KEY, false)
        set(value) {
            preferences.edit().putBoolean(SCAN_KEY, value).apply()
        }

    private companion object {
        const val KEY = "models"
        const val SCAN_KEY = "scan_done"
    }
}

private val SHA256_PATTERN = Regex("[a-f0-9]{64}")

private fun JsonObject.text(name: String): String? =
    (this[name] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.number(name: String): Long? =
    (this[name] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
