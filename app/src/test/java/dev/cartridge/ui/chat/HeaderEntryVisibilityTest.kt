package dev.cartridge.ui.chat

import dev.cartridge.data.catalog.Artifact
import dev.cartridge.data.catalog.ArtifactType
import dev.cartridge.data.catalog.Capability
import dev.cartridge.data.catalog.CapabilityInstallStatus
import dev.cartridge.data.catalog.DependencyPlan
import dev.cartridge.data.catalog.MirrorSource
import dev.cartridge.data.modality.ModelModality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeaderEntryVisibilityTest {
    @Test
    fun cartridgeBarStaysHiddenUntilABaseIsLoaded() {
        val hidden = cartridgeBar(modelReady = false, mountedName = "hello")
        assertFalse(hidden.visible)
        assertEquals("", hidden.label)
    }

    @Test
    fun loadedBaseShowsImportOrMountedName() {
        val empty = cartridgeBar(modelReady = true, mountedName = null)
        assertTrue(empty.visible)
        assertEquals("+ 加载卡带", empty.label)

        val mounted = cartridgeBar(modelReady = true, mountedName = "hello")
        assertEquals("CARTRIDGE · hello", mounted.label)
    }

    @Test
    fun capsuleAsksToImportUntilABaseExists() {
        assertEquals("导入模型", modelCapsuleLabel(modelReady = false, modelLabel = ""))
        assertEquals("qwen2.5-3b-instruct", modelCapsuleLabel(modelReady = true, modelLabel = "qwen2.5-3b-instruct-Q4_K_M.gguf"))
    }

    @Test
    fun micImportsAVoiceModelUnlessTheLoadedModelIsAlreadyLive() {
        assertEquals(MicRoute.ENTER_STAGE, micRoute(modelReady = true, modality = ModelModality.REALTIME_VOICE))
        assertEquals(MicRoute.IMPORT_VOICE_MODEL, micRoute(modelReady = true, modality = ModelModality.TEXT))
        assertEquals(MicRoute.IMPORT_VOICE_MODEL, micRoute(modelReady = true, modality = ModelModality.MULTIMODAL_VISION))
        assertEquals(MicRoute.IMPORT_VOICE_MODEL, micRoute(modelReady = false, modality = ModelModality.REALTIME_VOICE))
    }

    @Test
    fun switcherListsOnlyInstalledRealtimeModels() {
        val voice = capability("live", ModelModality.REALTIME_VOICE)
        val text = capability("chat", ModelModality.TEXT)
        val plans = mapOf(
            "live" to plan(CapabilityInstallStatus.INSTALLED),
            "chat" to plan(CapabilityInstallStatus.INSTALLED),
            "pending" to plan(CapabilityInstallStatus.NOT_INSTALLED),
        )
        val pending = capability("pending", ModelModality.REALTIME_VOICE)
        val found = installedVoiceModels(listOf(text, pending, voice), plans)
        assertEquals(listOf("live"), found.map { it.id })
    }

    private fun capability(id: String, modality: ModelModality) = Capability(
        id = id,
        title = id,
        subtitle = "",
        category = "preview",
        baseArtifactId = "base",
        modality = modality,
    )

    private fun plan(status: CapabilityInstallStatus) = DependencyPlan(
        requiredArtifacts = listOf(
            Artifact(
                id = "base",
                type = ArtifactType.BASE_MODEL,
                displayName = "base",
                fileName = "base.gguf",
                sizeBytes = 1L,
                sha256 = "ab".repeat(32),
                quantization = null,
                mirrors = listOf(dev.cartridge.data.catalog.DownloadMirror(MirrorSource.HUGGINGFACE, "https://example.invalid/base.gguf")),
            ),
        ),
        reusedArtifacts = emptyList(),
        missingArtifacts = emptyList(),
        totalDownloadBytes = 0L,
        status = status,
    )
}
