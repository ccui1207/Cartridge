package dev.cartridge.ui.chat

import dev.cartridge.cartridge.CartridgeManifest
import dev.cartridge.cartridge.InstalledCartridge
import dev.cartridge.cartridge.SamplingSpec
import dev.cartridge.data.download.DownloadStatus
import dev.cartridge.data.voice.VoiceSessionState
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.adaptive.ChatShell
import org.junit.Assert.*
import org.junit.Test

class HeaderEntryVisibilityTest {
    private val loaded = ChatUiState(modelReady = true, modelLabel = "Qwen2.5-3B-Instruct-Q4_K_M.gguf")

    private fun status(state: ChatUiState, voice: VoiceSessionState = VoiceSessionState.READY) =
        capsuleStatus(state, ChatShell.TEXT, voice)

    @Test fun modelLabelDropsFileDetailsOnlyInCapsule() {
        assertEquals("", status(ChatUiState()).model)
        assertEquals("Qwen2.5-3B", status(loaded).model)
        assertEquals("Qwen2.5-3B-Instruct", shortModelName(loaded.modelLabel))
        assertNull(status(loaded).detail)
    }

    @Test fun customCardNameOnlyAppearsWhileMounted() {
        val manifest = CartridgeManifest("card", "Name", "1", "sha", "file", 1f, "", SamplingSpec(0f, 1f), null)
        val state = loaded.copy(
            cartridges = listOf(InstalledCartridge(manifest, "adapter", null)), names = mapOf("card" to "Notes"),
        )
        assertNull(status(state).detail)
        assertEquals("Notes", status(state.copy(mountedId = "card")).detail)
    }

    @Test fun progressHandlesUnknownSizesAndGenerationTakesPriority() {
        fun download(total: Long) = loaded.copy(downloads = mapOf("file" to DownloadStatus.Downloading(64, total, 1)))
        assertNull(status(download(0)).percent)
        assertEquals(50, status(download(128)).percent)
        assertEquals(100, status(download(32)).percent)
        assertEquals(ActivitySignal.DOWNLOAD, status(download(128)).signal)
        assertEquals(ActivitySignal.GENERATING, status(download(128).copy(generating = true)).signal)
    }

    @Test fun voiceSignalsOnlyApplyOnVoicePage() {
        assertEquals(ActivitySignal.IDLE, status(loaded, VoiceSessionState.SPEAKING).signal)
        val live = capsuleStatus(loaded, ChatShell.REALTIME_VOICE, VoiceSessionState.LISTENING)
        assertEquals("LIVE", live.detail)
        assertEquals(ActivitySignal.LISTENING, live.signal)
    }
}
