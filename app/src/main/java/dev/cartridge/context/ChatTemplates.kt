package dev.cartridge.context

/**
 * Prompt formats used when a GGUF has no chat template that llama.cpp can render.
 * [AUTO] means "use the model template, then fall back to a guess"; it is never rendered directly.
 */
enum class PromptTemplate(val id: String, val label: String) {
    AUTO("auto", "自动"),
    CHATML("chatml", "ChatML"),
    LLAMA3("llama3", "Llama 3"),
    GEMMA("gemma", "Gemma"),
    MISTRAL("mistral", "Mistral"),
    PHI3("phi3", "Phi-3"),
    ALPACA("alpaca", "Alpaca"),
    PLAIN("plain", "纯文本"),
    ;

    companion object {
        fun fromId(id: String?): PromptTemplate =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AUTO
    }
}

internal data class PromptTurn(val role: String, val content: String)

/** Renders turns with a known template. The prompt ends with the assistant prefix. */
internal fun renderPromptTemplate(
    template: PromptTemplate,
    system: String,
    turns: List<PromptTurn>,
): String = when (template) {
    PromptTemplate.LLAMA3 -> renderLlama3(system, turns)
    PromptTemplate.GEMMA -> renderGemma(system, turns)
    PromptTemplate.MISTRAL -> renderMistral(system, turns)
    PromptTemplate.PHI3 -> renderPhi3(system, turns)
    PromptTemplate.ALPACA -> renderAlpaca(system, turns)
    PromptTemplate.PLAIN -> renderPlain(system, turns)
    PromptTemplate.AUTO, PromptTemplate.CHATML -> renderChatml(system, turns)
}

private fun renderChatml(system: String, turns: List<PromptTurn>): String = buildString {
    if (system.isNotBlank()) {
        append("<|im_start|>system\n").append(system.trim()).append("<|im_end|>\n")
    }
    for (turn in turns) {
        append("<|im_start|>").append(turn.role).append('\n')
        append(turn.content.trim()).append("<|im_end|>\n")
    }
    append("<|im_start|>assistant\n")
}

private fun renderLlama3(system: String, turns: List<PromptTurn>): String = buildString {
    fun header(role: String) {
        append("<|start_header_id|>").append(role).append("<|end_header_id|>\n\n")
    }
    if (system.isNotBlank()) {
        header("system")
        append(system.trim()).append("<|eot_id|>")
    }
    for (turn in turns) {
        header(turn.role)
        append(turn.content.trim()).append("<|eot_id|>")
    }
    header("assistant")
}

private fun renderGemma(system: String, turns: List<PromptTurn>): String = buildString {
    var pendingSystem = system.trim()
    for ((index, turn) in turns.withIndex()) {
        val role = if (turn.role == "assistant") "model" else "user"
        append("<start_of_turn>").append(role).append('\n')
        if (index == 0 && pendingSystem.isNotEmpty() && role == "user") {
            append(pendingSystem).append("\n\n")
            pendingSystem = ""
        }
        append(turn.content.trim()).append("<end_of_turn>\n")
    }
    append("<start_of_turn>model\n")
}

private fun renderMistral(system: String, turns: List<PromptTurn>): String = buildString {
    var pendingSystem = system.trim()
    for (turn in turns) {
        if (turn.role == "assistant") {
            append(' ').append(turn.content.trim()).append("</s>")
        } else {
            append("<s>[INST] ")
            if (pendingSystem.isNotEmpty()) {
                append(pendingSystem).append("\n\n")
                pendingSystem = ""
            }
            append(turn.content.trim()).append(" [/INST]")
        }
    }
    if (pendingSystem.isNotEmpty()) {
        append("<s>[INST] ").append(pendingSystem).append(" [/INST]")
    }
}

private fun renderPhi3(system: String, turns: List<PromptTurn>): String = buildString {
    if (system.isNotBlank()) {
        append("<|system|>\n").append(system.trim()).append("<|end|>\n")
    }
    for (turn in turns) {
        val role = if (turn.role == "assistant") "assistant" else "user"
        append("<|").append(role).append("|>\n")
        append(turn.content.trim()).append("<|end|>\n")
    }
    append("<|assistant|>\n")
}

private fun renderAlpaca(system: String, turns: List<PromptTurn>): String = buildString {
    if (system.isNotBlank()) {
        append("### System:\n").append(system.trim()).append("\n\n")
    }
    for (turn in turns) {
        if (turn.role == "assistant") {
            append("### Response:\n").append(turn.content.trim()).append("\n\n")
        } else {
            append("### Instruction:\n").append(turn.content.trim()).append("\n\n")
        }
    }
    append("### Response:\n")
}

private fun renderPlain(system: String, turns: List<PromptTurn>): String = buildString {
    if (system.isNotBlank()) {
        append("System: ").append(system.trim()).append("\n\n")
    }
    for (turn in turns) {
        val role = if (turn.role == "assistant") "Assistant" else "User"
        append(role).append(": ").append(turn.content.trim()).append('\n')
    }
    append("Assistant: ")
}

/** Best-effort family guess for a model whose own template cannot be rendered. */
internal fun guessPromptTemplate(architecture: String?, modelName: String): PromptTemplate {
    val arch = architecture.orEmpty().lowercase()
    val name = modelName.lowercase()
    fun contains(vararg tokens: String): Boolean =
        tokens.any { arch.contains(it) || name.contains(it) }

    return when {
        contains("gemma") -> PromptTemplate.GEMMA
        contains("phi-3", "phi3", "phi-4", "phi4") -> PromptTemplate.PHI3
        contains("llama-3", "llama3", "llama 3") -> PromptTemplate.LLAMA3
        contains("llama-2", "llama2") -> PromptTemplate.MISTRAL
        contains("mistral", "mixtral") -> PromptTemplate.MISTRAL
        contains("alpaca") -> PromptTemplate.ALPACA
        else -> PromptTemplate.CHATML
    }
}

private val genericStops = listOf(
    "<|im_end|>",
    "<|im_start|>",
    "<|eot_id|>",
    "<|start_header_id|>",
    "<end_of_turn>",
    "<start_of_turn>",
    "<|end|>",
    "<|eot|>",
    "</s>",
)

/**
 * Stop strings that should not reach the UI. [PromptTemplate.AUTO] is used when the model's
 * own template rendered successfully, so a generic list covers the common families.
 */
internal fun promptStopStrings(template: PromptTemplate, extra: List<String> = emptyList()): List<String> {
    val base = when (template) {
        PromptTemplate.CHATML -> listOf("<|im_end|>", "<|im_start|>")
        PromptTemplate.LLAMA3 -> listOf("<|eot_id|>", "<|start_header_id|>")
        PromptTemplate.GEMMA -> listOf("<end_of_turn>", "<start_of_turn>")
        PromptTemplate.MISTRAL -> listOf("</s>", "[INST]")
        PromptTemplate.PHI3 -> listOf("<|end|>", "<|user|>", "<|system|>")
        PromptTemplate.ALPACA -> listOf("### Instruction:", "### Response:")
        PromptTemplate.PLAIN -> listOf("\nUser:", "\nSystem:")
        PromptTemplate.AUTO -> genericStops
    }
    return (base + extra).filter { it.isNotEmpty() }.distinct()
}

/**
 * Drops stop strings from a token stream, holding back a partial stop prefix so it is never
 * shown. [push] returns the safe text to emit; [stopped] tells the caller to stop generating.
 */
internal class StreamStopFilter(stops: List<String>) {
    private val stops = stops.filter { it.isNotEmpty() }.distinct()
    private val maxStop = this.stops.maxOfOrNull { it.length } ?: 0
    private val pending = StringBuilder()

    var stopped = false
        private set

    fun push(piece: String): String {
        if (stopped || piece.isEmpty()) return ""
        pending.append(piece)
        val text = pending.toString()
        var hit = -1
        for (stop in stops) {
            val index = text.indexOf(stop)
            if (index >= 0 && (hit < 0 || index < hit)) hit = index
        }
        if (hit >= 0) {
            stopped = true
            val output = text.substring(0, hit)
            pending.setLength(0)
            return output
        }
        var hold = 0
        if (maxStop > 1) {
            for (length in minOf(maxStop - 1, text.length) downTo 1) {
                if (stops.any { it.regionMatches(0, text, text.length - length, length) }) {
                    hold = length
                    break
                }
            }
        }
        val emit = text.length - hold
        if (emit <= 0) return ""
        val output = text.substring(0, emit)
        pending.delete(0, emit)
        return output
    }

    fun flush(): String {
        if (stopped) return ""
        val output = pending.toString()
        pending.setLength(0)
        return output
    }
}
