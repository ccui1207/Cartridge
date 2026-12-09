package dev.cartridge.data

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Per-model prompt tuning. Null means "automatic": the template chain probes the GGUF, the
 * context comes from `n_ctx_train` and sampling falls back to the architecture defaults.
 */
internal data class ModelTuning(
    val template: String? = null,
    val contextTokens: Int? = null,
    val temperature: Float? = null,
    val topP: Float? = null,
    val topK: Int? = null,
    val maxTokens: Int? = null,
    val stop: List<String> = emptyList(),
) {
    fun isEmpty(): Boolean =
        template == null && contextTokens == null && temperature == null && topP == null &&
            topK == null && maxTokens == null && stop.isEmpty()
}

internal fun decodeTunings(raw: String): Map<String, ModelTuning> {
    if (raw.isBlank()) return emptyMap()
    val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyMap()
    return root.mapNotNull { (sha, element) ->
        val key = sha.lowercase().takeIf { SHA256.matches(it) } ?: return@mapNotNull null
        val obj = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
        key to obj.toTuning()
    }.toMap()
}

internal fun encodeTunings(tunings: Map<String, ModelTuning>): String = buildJsonObject {
    for ((sha, tuning) in tunings) {
        if (tuning.isEmpty()) continue
        put(
            sha.lowercase(),
            buildJsonObject {
                tuning.template?.takeIf { it.isNotBlank() }?.let { put("template", it) }
                tuning.contextTokens?.takeIf { it >= MIN_CONTEXT }?.let { put("context", it) }
                tuning.temperature?.takeIf { it in 0f..MAX_TEMPERATURE }?.let { put("temperature", it) }
                tuning.topP?.takeIf { it > 0f && it <= 1f }?.let { put("topP", it) }
                tuning.topK?.takeIf { it >= 0 }?.let { put("topK", it) }
                tuning.maxTokens?.takeIf { it >= 1 }?.let { put("maxTokens", it) }
                if (tuning.stop.isNotEmpty()) put("stop", buildJsonArray { tuning.stop.forEach { add(it) } })
            },
        )
    }
}.toString()

/** Applies [transform] to one model and removes the entry when it becomes all-automatic. */
internal fun updateTuning(
    tunings: Map<String, ModelTuning>,
    sha256: String,
    transform: (ModelTuning) -> ModelTuning,
): Map<String, ModelTuning> {
    val key = sha256.lowercase()
    if (!SHA256.matches(key)) return tunings
    val updated = transform(tunings[key] ?: ModelTuning())
    val result = tunings.toMutableMap()
    if (updated.isEmpty()) result.remove(key) else result[key] = updated
    return result
}

internal class ModelTuningStore(context: Context) {
    private val preferences = context.getSharedPreferences("cartridge_tuning", Context.MODE_PRIVATE)

    fun read(): Map<String, ModelTuning> = decodeTunings(preferences.getString(KEY, "").orEmpty())

    fun write(tunings: Map<String, ModelTuning>) {
        preferences.edit().putString(KEY, encodeTunings(tunings)).apply()
    }

    private companion object {
        const val KEY = "tuning"
    }
}

private fun JsonObject.toTuning(): ModelTuning = ModelTuning(
    template = text("template")?.takeIf { it.isNotBlank() },
    contextTokens = number("context")?.toInt()?.takeIf { it >= MIN_CONTEXT },
    temperature = number("temperature")?.toFloat()?.takeIf { it in 0f..MAX_TEMPERATURE },
    topP = number("topP")?.toFloat()?.takeIf { it > 0f && it <= 1f },
    topK = number("topK")?.toInt()?.takeIf { it >= 0 },
    maxTokens = number("maxTokens")?.toInt()?.takeIf { it >= 1 },
    stop = (this["stop"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
        .orEmpty(),
)

private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.number(name: String): Double? = (this[name] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()

private val SHA256 = Regex("[a-f0-9]{64}")
private const val MIN_CONTEXT = 256
private const val MAX_TEMPERATURE = 5f
