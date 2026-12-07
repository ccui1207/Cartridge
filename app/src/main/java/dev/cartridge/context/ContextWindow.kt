package dev.cartridge.context

internal data class ContextMessage(
    val role: String,
    val content: String,
    val imagePath: String? = null,
)

internal data class PromptPlan(
    val system: String,
    val turns: List<ContextMessage>,
    val imagePath: String?,
)

/**
 * Keeps [systemPrompt] whole, then keeps the newest rounds that fit both caps.
 * The window always starts with a user turn when any user turn exists.
 * Only the newest user image is returned for encoding. Older images become `[Image]`.
 */
internal fun planPrompt(
    history: List<ContextMessage>,
    systemPrompt: String,
    maxChars: Int = 3000,
    maxRounds: Int = 6,
): PromptPlan {
    val rounds = mutableListOf<MutableList<ContextMessage>>()
    for (message in history) {
        if (message.role == "user" || rounds.isEmpty()) {
            rounds += mutableListOf(message)
        } else {
            rounds.last() += message
        }
    }
    var kept = rounds.filter { it.first().role == "user" }.takeLast(maxRounds.coerceAtLeast(1))
    while (kept.size > 1 && renderedLength(kept) > maxChars) {
        kept = kept.drop(1)
    }
    val flat = kept.flatten()
    val lastUser = flat.indexOfLast { it.role == "user" }
    val turns = flat.mapIndexed { index, message ->
        val historicalImage = !message.imagePath.isNullOrBlank() && index != lastUser
        if (!historicalImage) {
            message
        } else {
            val body = message.content.trim()
            message.copy(
                content = if (body.isEmpty()) "[Image]" else "[Image]\n$body",
                imagePath = null,
            )
        }
    }
    val image = if (lastUser >= 0) turns[lastUser].imagePath?.takeIf { it.isNotBlank() } else null
    return PromptPlan(systemPrompt.trim(), turns, image)
}

private fun renderedLength(rounds: List<List<ContextMessage>>): Int {
    val flat = rounds.flatten()
    val lastUser = flat.indexOfLast { it.role == "user" }
    return flat.foldIndexed(0) { index, total, message ->
        val historicalImage = !message.imagePath.isNullOrBlank() && index != lastUser
        val text = if (!historicalImage) {
            message.content
        } else {
            val body = message.content.trim()
            if (body.isEmpty()) "[Image]" else "[Image]\n$body"
        }
        total + text.length
    }
}
