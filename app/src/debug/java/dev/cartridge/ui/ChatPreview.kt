package dev.cartridge.ui

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import dev.cartridge.data.modality.DetectedModelProfile
import dev.cartridge.data.modality.ModelModality
import dev.cartridge.data.voice.UnboundRealtimeVoiceController
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.ui.settings.ModelTuningActions

@Preview(name = "Empty Light", showBackground = true, widthDp = 390, heightDp = 760)
@Preview(name = "Empty Dark", showBackground = true, widthDp = 390, heightDp = 760, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun EmptyChatPreview() {
    PreviewHost(
        ChatUiState(
            modelReady = true,
            modelLabel = "Qwen2.5-3B-Instruct-Q4_K_M.gguf",
            backend = InferenceBackend.VULKAN,
            telemetry = Telemetry(backendLabel = "VK"),
        ),
    )
}

@Preview(name = "Text Light", showBackground = true, widthDp = 390, heightDp = 760)
@Preview(name = "Text Dark", showBackground = true, widthDp = 390, heightDp = 760, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TextChatPreview() {
    PreviewHost(
        ChatUiState(
            modelReady = true,
            modelLabel = "Qwen2.5-3B-Instruct-Q4_K_M.gguf",
            modelSha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            messages = listOf(
                ChatMessage("user", "用 JSON 列出两座城市"),
                ChatMessage(
                    "assistant",
                    """
                    # 两座城市

                    - 杭州
                    - 京都

                    ```json
                    { "cities": ["杭州", "京都"] }
                    ```
                    """.trimIndent(),
                ),
            ),
            telemetry = Telemetry("JSON", 18, 42, 22.4f, 2310f, "CPU"),
            nThreads = 4,
        ),
    )
}

@Preview(name = "Vision Light", showBackground = true, widthDp = 390, heightDp = 760)
@Preview(name = "Vision Dark", showBackground = true, widthDp = 390, heightDp = 760, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun VisionChatPreview() {
    PreviewHost(
        ChatUiState(
            modelReady = true,
            modelLabel = "Qwen2-VL-2B-Instruct-Q4_K_M.gguf",
            mmprojReady = true,
            mmprojLabel = "mmproj-Qwen2-VL.gguf",
            pendingImage = "/preview/pending.jpg",
            modelProfile = DetectedModelProfile(
                modality = ModelModality.MULTIMODAL_VISION,
                architecture = "qwen2vl",
                requiresCompanionMmproj = true,
                hasCompanionMmproj = true,
                detectionSource = "preview",
            ),
            messages = listOf(ChatMessage("user", "描述这张图", imagePath = "/preview/shot.jpg")),
        ),
    )
}

@Composable
private fun PreviewHost(state: ChatUiState) {
    ChatScreen(
        state = state,
        voice = UnboundRealtimeVoiceController(),
        actions = ChatActions(
            messages = MessageActions(
                onDraft = {},
                onSend = {},
                onStop = {},
                onPickImage = {},
                onClearImage = {},
                onRequestListening = {},
            ),
            conversations = ConversationActions(
                onNewConversation = {},
                onOpenConversation = {},
                onDeleteConversation = {},
            ),
            models = ModelActions(
                onBeginTrial = {},
                onPickModel = {},
                onConfirmImport = {},
                onCancelImport = {},
                onPickMmproj = {},
                onUnloadMmproj = {},
                onActivateCapability = {},
                onInstallCapability = {},
                onCancelCapabilityInstall = {},
                onSelectMirror = {},
                onResolveModelLink = {},
                onDownloadResolvedModel = { _, _ -> },
                onSwitchModel = {},
                onRemoveModel = {},
            ),
            cartridges = CartridgeActions(
                onImportCartridge = {},
                onMount = {},
                onEject = {},
                onDeleteCartridge = {},
                onRename = { _, _ -> },
            ),
            settings = SettingsActions(
                onToggleSearch = { false },
                onSaveSearch = { _, _, _ -> },
                onSelectThreads = {},
                onSelectBackend = {},
                onProbeVulkan = {},
                tuning = ModelTuningActions({}, {}, {}, {}, {}, {}, {}),
            ),
        ),
    )
}
