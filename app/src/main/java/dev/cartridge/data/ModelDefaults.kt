package dev.cartridge.data

/** Sampler values recommended for a model family. */
internal data class SamplingDefaults(
    val temperature: Float,
    val topP: Float,
    val topK: Int,
    val maxTokens: Int = 512,
)

/**
 * Per-family sampler defaults, used when neither the user nor the cartridge picked values.
 * Families differ enough (Gemma wants a high temperature, DeepSeek disables top-k) that a
 * single global default visibly changes reply quality.
 */
internal fun samplingDefaults(architecture: String?, modelName: String): SamplingDefaults {
    val arch = architecture.orEmpty().lowercase()
    val name = modelName.lowercase()
    fun has(vararg tokens: String): Boolean = tokens.any { arch.contains(it) || name.contains(it) }

    return when {
        has("gemma") -> SamplingDefaults(temperature = 1.0f, topP = 0.95f, topK = 64)
        has("deepseek") -> SamplingDefaults(temperature = 0.6f, topP = 0.95f, topK = 0)
        has("qwen") -> SamplingDefaults(temperature = 0.7f, topP = 0.8f, topK = 20)
        has("llama") -> SamplingDefaults(temperature = 0.6f, topP = 0.9f, topK = 40)
        has("mistral", "mixtral") -> SamplingDefaults(temperature = 0.7f, topP = 0.9f, topK = 40)
        has("phi") -> SamplingDefaults(temperature = 0.7f, topP = 0.9f, topK = 20)
        else -> SamplingDefaults(temperature = 0.8f, topP = 0.9f, topK = 40)
    }
}

/**
 * Context window for a phone. Uses the model's own training window as the ceiling and
 * shrinks it for large weights, because the KV cache competes with the mmap for RAM.
 */
internal fun autoContextTokens(contextLength: Int?, modelBytes: Long): Int {
    if (contextLength == null || contextLength <= 0) return 2048
    val cap = when {
        modelBytes >= 4L * 1024 * 1024 * 1024 -> 2048
        modelBytes >= 2L * 1024 * 1024 * 1024 -> 4096
        else -> 8192
    }
    return contextLength.coerceAtMost(cap).coerceAtLeast(512)
}

/**
 * Conversation characters that fit beside the system prompt and the reply. Two bytes per
 * token is a deliberate under-estimate: the renderer trims by characters before tokenizing.
 */
internal fun promptBudgetChars(contextTokens: Int, maxTokens: Int): Int =
    ((contextTokens - maxTokens - 256).coerceAtLeast(256)) * 2
