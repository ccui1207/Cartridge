package dev.cartridge.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import dev.cartridge.data.voice.RealtimeVoiceController
import dev.cartridge.data.voice.SpeechSource
import dev.cartridge.data.voice.UnboundRealtimeVoiceController
import dev.cartridge.data.voice.VoiceAction
import dev.cartridge.data.voice.VoicePresentation
import dev.cartridge.data.voice.VoiceSessionState
import dev.cartridge.ui.adaptive.RealtimeVoiceStage
import dev.cartridge.ui.theme.CartridgeTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Preview(name = "Voice Ready Light", showBackground = true, widthDp = 390, heightDp = 760)
@Preview(name = "Voice Ready Dark", showBackground = true, widthDp = 390, heightDp = 760, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun VoiceReadyPreview() {
    VoiceFrame(VoiceSessionState.READY)
}

@Preview(name = "Voice Listening Light", showBackground = true, widthDp = 390, heightDp = 760)
@Preview(name = "Voice Listening Dark", showBackground = true, widthDp = 390, heightDp = 760, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun VoiceListeningPreview() {
    VoiceFrame(
        VoiceSessionState.LISTENING,
        VoicePresentation(source = SpeechSource.ON_DEVICE, partial = "今天天气", rmsDb = 6f),
    )
}

@Preview(name = "Voice Thinking Light", showBackground = true, widthDp = 390, heightDp = 760)
@Preview(name = "Voice Thinking Dark", showBackground = true, widthDp = 390, heightDp = 760, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun VoiceThinkingPreview() {
    VoiceFrame(
        VoiceSessionState.THINKING,
        VoicePresentation(source = SpeechSource.SYSTEM, transcript = "今天天气怎么样", rmsDb = -2f),
    )
}

@Preview(name = "Voice Speaking Light", showBackground = true, widthDp = 390, heightDp = 760)
@Preview(name = "Voice Speaking Dark", showBackground = true, widthDp = 390, heightDp = 760, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun VoiceSpeakingPreview() {
    VoiceFrame(
        VoiceSessionState.SPEAKING,
        VoicePresentation(source = SpeechSource.ON_DEVICE, transcript = "今天天气怎么样", reply = "先看实时天气。", rmsDb = -2f),
    )
}

@Preview(name = "Voice Captions Light", showBackground = true, widthDp = 390, heightDp = 760)
@Preview(name = "Voice Captions Dark", showBackground = true, widthDp = 390, heightDp = 760, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun VoiceCaptionsPreview() {
    VoiceFrame(
        session = VoiceSessionState.LISTENING,
        presentation = VoicePresentation(source = SpeechSource.SYSTEM, partial = "明天呢", rmsDb = 4f),
        messages = listOf(
            ChatMessage("user", "今天天气怎么样"),
            ChatMessage("assistant", "我先看一下实时天气。"),
        ),
        captions = true,
    )
}

@Preview(name = "Voice Guidance Light", showBackground = true, widthDp = 390, heightDp = 760)
@Preview(name = "Voice Guidance Dark", showBackground = true, widthDp = 390, heightDp = 760, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun VoiceGuidancePreview() {
    VoiceFrame(
        VoiceSessionState.READY,
        VoicePresentation(
            source = SpeechSource.SYSTEM,
            error = "当前语言未检测到可用的离线语音包，网络识别也不可用。可以改用英文识别。",
            actions = listOf(VoiceAction.USE_ENGLISH, VoiceAction.OPEN_VOICE_SETTINGS),
        ),
    )
}

@Preview(name = "Voice Unbound Light", showBackground = true, widthDp = 390, heightDp = 760)
@Preview(name = "Voice Unbound Dark", showBackground = true, widthDp = 390, heightDp = 760, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun VoiceUnboundPreview() {
    CartridgeTheme {
        Box(Modifier.fillMaxSize()) {
            RealtimeVoiceStage(
                controller = UnboundRealtimeVoiceController(),
                modelLabel = "Qwen2.5-3B-Instruct-Q4_K_M.gguf",
                messages = emptyList(),
                onRequestListening = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun VoiceFrame(
    session: VoiceSessionState,
    presentation: VoicePresentation = VoicePresentation(source = SpeechSource.ON_DEVICE, rmsDb = -2f),
    messages: List<ChatMessage> = emptyList(),
    captions: Boolean = false,
) {
    CartridgeTheme {
        Box(Modifier.fillMaxSize()) {
            RealtimeVoiceStage(
                controller = PreviewVoiceController(session, presentation),
                modelLabel = "Qwen2.5-3B-Instruct-Q4_K_M.gguf",
                messages = messages,
                onRequestListening = {},
                modifier = Modifier.fillMaxSize(),
                initialCaptionsOpen = captions,
            )
        }
    }
}

private class PreviewVoiceController(
    session: VoiceSessionState,
    presentation: VoicePresentation,
) : RealtimeVoiceController {
    override val session: StateFlow<VoiceSessionState> = MutableStateFlow(session).asStateFlow()
    override val presentation: StateFlow<VoicePresentation> = MutableStateFlow(presentation).asStateFlow()
    override val audioAttached: Boolean = true
    override fun startListening() = Unit
    override fun interrupt() = Unit
    override fun stop() = Unit
}
