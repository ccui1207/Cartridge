package dev.cartridge.ui

import dev.cartridge.cartridge.CartridgeManifest
import dev.cartridge.cartridge.InstalledCartridge
import dev.cartridge.cartridge.SamplingSpec
import dev.cartridge.context.PromptTemplate
import dev.cartridge.data.ModelTuning
import dev.cartridge.data.modality.GgufHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelTuningControllerTest {
    private val header = GgufHeader(valid = true, name = "Qwen2.5", contextLength = 32768)
    private val card = InstalledCartridge(
        manifest = CartridgeManifest(
            id = "demo", name = "Demo", version = "1", baseModelSha256 = "a".repeat(64),
            adapterFile = "weights.gguf", scale = 1f, systemPrompt = "",
            sampling = SamplingSpec(temperature = 0.3f, topP = 0.75f), grammarFile = null,
        ),
        adapterPath = "weights.gguf", grammarPath = null,
    )
    private val state = ChatUiState(modelLabel = "custom.gguf", cartridges = listOf(card), mountedId = "demo")

    @Test
    fun userOverridesTakePriorityAndOtherSettingsFollowTheCardAndModel() {
        val tuned = state.withModelTuning(
            ModelTuning(template = PromptTemplate.CHATML.id, contextTokens = 1536, temperature = 0.2f, maxTokens = 80),
            header, 0L,
        )
        assertEquals(PromptTemplate.CHATML, tuned.promptTemplate)
        assertFalse(tuned.contextAuto)
        assertEquals(1536, tuned.contextTokens)
        assertEquals(0.2f, tuned.temperature, 0f)
        assertEquals(0.75f, tuned.topP, 0f)
        assertEquals(20, tuned.topK)
        assertEquals(80, tuned.maxTokens)
    }

    @Test
    fun ejectRestoresDefaultsFromTheHeaderEvenWhenTheFileWasRenamed() {
        val mounted = state.withModelTuning(ModelTuning(), header, 0L)
        assertEquals(0.3f, mounted.temperature, 0f)
        val base = mounted.copy(mountedId = null).withModelTuning(ModelTuning(), header, 3L shl 30)
        assertTrue(base.contextAuto)
        assertEquals(4096, base.contextTokens)
        assertEquals(0.7f, base.temperature, 0f)
        assertEquals(0.8f, base.topP, 0f)
        assertEquals(20, base.topK)
    }
}
