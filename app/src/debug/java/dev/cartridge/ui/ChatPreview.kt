package dev.cartridge.ui

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import dev.cartridge.data.voice.UnboundRealtimeVoiceController

@Preview(name = "Light", showBackground = true, widthDp = 390, heightDp = 760)
@Preview(name = "Dark", showBackground = true, widthDp = 390, heightDp = 760, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ChatPreview() {
    ChatScreen(
        state = ChatUiState(
            modelReady = true,
            modelLabel = "Qwen2.5-3B-Instruct-Q4_K_M.gguf",
            modelSha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            messages = listOf(
                ChatMessage("user", "用 JSON 列出两座城市"),
                ChatMessage("assistant", "{ \"cities\": [\"杭州\", \"京都\"] }"),
            ),
            telemetry = Telemetry("JSON", 18, 42, 22.4f, 2310f),
            nThreads = 4,
        ),
        voice = UnboundRealtimeVoiceController(),
        onRequestListening = {},
        onPickModel = {},
        onImportCartridge = {},
        onMount = {},
        onEject = {},
        onDraft = {},
        onSend = {},
        onStop = {},
        onRename = { _, _ -> },
        onPickImage = {},
        onClearImage = {},
        onPickMmproj = {},
        onUnloadMmproj = {},
        onNewConversation = {},
        onOpenConversation = {},
        onDeleteConversation = {},
        onToggleSearch = { false },
        onSaveSearch = { _, _, _ -> },
        onSelectThreads = {},
        onSelectBackend = {},
        onProbeVulkan = {},
        onDownloadCatalog = {},
        onCancelCatalog = {},
        onMountCatalog = {},
        onInstallCapability = {},
        onActivateCapability = {},
        onCancelCapabilityInstall = {},
        onSelectMirror = {},
        onResolveModelLink = {},
        onDownloadResolvedModel = { _, _ -> },
    )
}
