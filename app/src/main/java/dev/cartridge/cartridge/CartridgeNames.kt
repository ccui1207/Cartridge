package dev.cartridge.cartridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

private val namesJson = Json { ignoreUnknownKeys = true }

internal fun decodeCartridgeNames(text: String): Map<String, String> {
    if (text.isBlank()) return emptyMap()
    val element = runCatching { namesJson.parseToJsonElement(text) }.getOrNull() ?: return emptyMap()
    val obj = element as? JsonObject ?: return emptyMap()
    return obj.mapNotNull { (id, value) ->
        val name = (value as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (!id.matches(CARTRIDGE_ID) || name.isEmpty()) null else id to name.take(MAX_CUSTOM_NAME)
    }.toMap()
}

internal fun encodeCartridgeNames(names: Map<String, String>): String = buildJsonObject {
    for ((id, name) in names) {
        val trimmed = name.trim().take(MAX_CUSTOM_NAME)
        if (id.matches(CARTRIDGE_ID) && trimmed.isNotEmpty()) put(id, JsonPrimitive(trimmed))
    }
}.toString()

internal fun displayName(custom: String?, fallback: String): String =
    custom?.trim()?.takeIf { it.isNotEmpty() } ?: fallback

/** Blank input restores the name stored in the cartridge package. */
internal fun normalizeCustomName(raw: String): String? =
    raw.trim().take(MAX_CUSTOM_NAME).ifEmpty { null }

private const val MAX_CUSTOM_NAME = 40
private val CARTRIDGE_ID = Regex("[A-Za-z0-9._-]{1,64}")
