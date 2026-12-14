package dev.cartridge.ui

import dev.cartridge.context.PromptPlan
import dev.cartridge.context.PromptTemplate
import dev.cartridge.context.PromptTurn
import dev.cartridge.context.StreamStopFilter
import dev.cartridge.context.guessPromptTemplate
import dev.cartridge.context.promptStopStrings
import dev.cartridge.context.renderPromptTemplate
import dev.cartridge.engine.NativeEngine
import dev.cartridge.search.SearchDigest
import dev.cartridge.search.assembleSearchTurn

internal data class RenderedPrompt(val text: String, val template: PromptTemplate)

/** Search context and the native media marker belong only to the latest user turn. */
internal fun PromptPlan.promptTurns(
    digest: SearchDigest?,
    describeImage: () -> String,
    mediaMarker: () -> String = { NativeEngine.mediaMarker() },
): List<PromptTurn> {
    val lastUser = turns.indexOfLast { it.role == "user" }
    return turns.mapIndexed { index, turn ->
        var content = turn.content
        if (index == lastUser) {
            if (digest != null) {
                content = assembleSearchTurn(
                    content.ifBlank { describeImage() },
                    digest,
                    java.time.LocalDate.now().toString(),
                )
            } else if (!turn.imagePath.isNullOrBlank()) {
                content = content.ifBlank { describeImage() }
            }
            if (!turn.imagePath.isNullOrBlank()) {
                content = "${mediaMarker()}\n$content"
            }
        }
        PromptTurn(turn.role, content)
    }
}

/** Prefer a manual template, then the GGUF template, then a family-specific fallback. */
internal fun ChatUiState.renderPrompt(
    turns: List<PromptTurn>,
    system: String,
    applyTemplate: (Array<String>, Array<String>) -> String = { roles, contents ->
        NativeEngine.applyChatTemplate(roles, contents)
    },
): RenderedPrompt {
    if (promptTemplate != PromptTemplate.AUTO) {
        return RenderedPrompt(renderPromptTemplate(promptTemplate, system, turns), promptTemplate)
    }
    val roles = ArrayList<String>(turns.size + 1)
    val contents = ArrayList<String>(turns.size + 1)
    if (system.isNotBlank()) {
        roles += "system"
        contents += system
    }
    for (turn in turns) {
        roles += turn.role
        contents += turn.content
    }
    val native = runCatching {
        applyTemplate(roles.toTypedArray(), contents.toTypedArray())
    }.getOrNull()
    if (!native.isNullOrBlank()) return RenderedPrompt(native, PromptTemplate.AUTO)
    val guessed = guessPromptTemplate(modelProfile.architecture, modelLabel)
    return RenderedPrompt(renderPromptTemplate(guessed, system, turns), guessed)
}

/** Both native entry points use the same sampler snapshot and stop-sequence filter. */
internal fun streamReply(
    state: ChatUiState,
    plan: PromptPlan,
    sessionId: Long,
    rendered: RenderedPrompt,
    onEncoding: () -> Unit,
    token: (String) -> Boolean,
) {
    val prompt = rendered.text
    val stopFilter = StreamStopFilter(promptStopStrings(rendered.template))
    fun tokenWithStops(piece: String): Boolean {
        val safe = stopFilter.push(piece)
        if (safe.isNotEmpty() && !token(safe)) return false
        return !stopFilter.stopped
    }
    if (plan.imagePath != null) {
        NativeEngine.generateStreamWithImage(
            prompt,
            state.temperature,
            state.topP,
            state.topK,
            state.maxTokens,
            sessionId,
            plan.system,
            plan.imagePath,
            object : NativeEngine.MediaCallback {
                override fun onEncodingImage() {
                    onEncoding()
                }

                override fun onToken(piece: String): Boolean = tokenWithStops(piece)
            },
        )
    } else {
        NativeEngine.generateStream(
            prompt, state.temperature, state.topP, state.topK, state.maxTokens, sessionId, plan.system,
        ) { tokenWithStops(it) }
    }
    val tail = stopFilter.flush()
    if (tail.isNotEmpty()) token(tail)
}
