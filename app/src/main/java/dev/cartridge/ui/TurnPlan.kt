package dev.cartridge.ui

import dev.cartridge.context.ContextMessage
import dev.cartridge.context.PromptPlan
import dev.cartridge.context.planPrompt
import dev.cartridge.ui.adaptive.ChatShell

/** Keep saved examples visible but independent. The native session keeps its reusable prompt prefix. */
internal fun planTurn(shell: ChatShell, history: List<ChatMessage>, system: String, maxChars: Int): PromptPlan {
    val limit = shell.historyLimit
    return planPrompt(
        history.takeLast(limit).map { ContextMessage(it.role, it.text, it.imagePath) },
        system,
        maxChars = maxChars,
        maxMessages = limit,
    )
}
