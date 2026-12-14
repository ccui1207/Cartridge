package dev.cartridge.ui.adaptive

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.cartridge.R
import dev.cartridge.data.catalog.ArtifactType
import dev.cartridge.data.voice.RealtimeVoiceController
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.MessageActions
import dev.cartridge.ui.ModelActions
import dev.cartridge.ui.chat.ClassificationPanel
import dev.cartridge.ui.chat.Composer
import dev.cartridge.ui.chat.ModelGate
import dev.cartridge.ui.chat.StartupLoading
import dev.cartridge.ui.chat.Transcript
import dev.cartridge.ui.canAttachImage
import dev.cartridge.ui.mountedCard

@Composable
internal fun ColumnScope.ModelContent(
    state: ChatUiState,
    shell: ChatShell,
    voice: RealtimeVoiceController,
    models: ModelActions,
    messages: MessageActions,
) {
    val body = Modifier.weight(1f)
    if (!state.modelReady) {
        if (state.restoringBase) StartupLoading(state.status, body)
        else ModelGate(state, body, models.onPickModel, models.onBeginTrial, models.onCancelCapabilityInstall)
        return
    }
    // Keep the control center outside this key. Page-local state belongs to this model and card.
    key(state.modelSha256, state.mountedId, shell) {
        shell.render(PageContent(state, voice, models, messages, body))
        shell.prompt?.let { prompt ->
            val images = state.canAttachImage
            Composer(
                state = state,
                onDraft = messages.onDraft,
                onSend = messages.onSend,
                onStop = messages.onStop,
                onPickImage = messages.onPickImage,
                onClearImage = messages.onClearImage,
                placeholder = stringResource(if (images) R.string.ui_ask_image else prompt),
                imageEnabled = images,
            )
        }
    }
}

internal class PageContent(
    private val state: ChatUiState,
    private val voice: RealtimeVoiceController,
    private val models: ModelActions,
    private val messages: MessageActions,
    private val body: Modifier,
) {
    @Composable
    fun Chat() = Transcript(state, body, messages.onDraft)

    @Composable
    fun Math() = Transcript(
        state, body, messages.onDraft,
        title = R.string.ui_math,
        examples = listOf(R.string.ui_math_quadratic, R.string.ui_math_proof),
    )

    @Composable
    fun Classification() {
        val manifest = requireNotNull(state.mountedCard).manifest
        ClassificationPanel(state, manifest, messages.onDraft, body)
    }

    @Composable
    fun Vision() {
        if (showsMmprojGuide(state.modelProfile)) {
            val vision = state.capabilityPlans["vision"]
            MmprojGuide(
                offerDownload = vision?.reusedArtifacts?.any { it.type == ArtifactType.BASE_MODEL } == true &&
                    vision.missingArtifacts.any { it.type == ArtifactType.MMPROJ },
                onDownload = { models.onInstallCapability("vision") },
                onBind = models.onPickMmproj,
            )
        }
        val ready = state.canAttachImage
        Transcript(
            state, body, messages.onDraft,
            title = if (ready) R.string.ui_vision else null,
            examples = if (ready && state.pendingImage != null) {
                listOf(R.string.ui_image_describe, R.string.ui_image_text)
            } else emptyList(),
        )
    }

    @Composable
    fun Voice() {
        DisposableEffect(voice) { onDispose { voice.stop() } }
        RealtimeVoiceStage(
            controller = voice,
            messages = state.messages,
            onRequestListening = messages.onRequestListening,
            modifier = body,
        )
    }
}
