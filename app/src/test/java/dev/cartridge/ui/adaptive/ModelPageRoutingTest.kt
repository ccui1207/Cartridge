package dev.cartridge.ui.adaptive

import dev.cartridge.cartridge.CartridgeManifest
import dev.cartridge.cartridge.InstalledCartridge
import dev.cartridge.cartridge.SamplingSpec
import dev.cartridge.data.modality.GgufHeader
import dev.cartridge.data.modality.ModelModality
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.runtime.RuntimeModel
import dev.cartridge.runtime.detectProfile
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.canAttachImage
import dev.cartridge.ui.shell
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelPageRoutingTest {
    @get:Rule val folder = TemporaryFolder()
    private val base = RuntimeModel(File("audio-notes.gguf"), "a".repeat(64), InferenceBackend.CPU, 4, 2048)
    private val header = GgufHeader(valid = true, architecture = "qwen2", name = "Qwen2.5-Math")

    @Test
    fun everyModalityHasAPageWithoutACartridge() {
        for (type in ModelModality.entries) {
            val page = chatShell(type)
            assertEquals(type, page.modality)
            assertEquals(page, chatShell(ChatUiState().modelProfile.copy(modality = type), null))
        }
    }

    @Test
    fun mountingAndEjectingAlsoChangesTheTurnPolicy() {
        val manifest = CartridgeManifest(
            "router", "Router", "1", base.sha256, "model.gguf", 1f, "", SamplingSpec(0f, 1f),
            "labels.gbnf", "classification", 1, listOf("yes", "no"),
        )
        val state = ChatUiState(
            modelReady = true, modelProfile = base.detectProfile(header), mountedId = manifest.id,
            cartridges = listOf(InstalledCartridge(manifest, "adapter", "labels.gbnf")),
        )
        assertEquals(ChatShell.CLASSIFICATION, state.shell)
        assertFalse(state.shell.allowsSearch)
        assertEquals(1, state.shell.historyLimit)
        val ejected = state.copy(mountedId = null)
        assertEquals(ChatShell.MATH, ejected.shell)
        assertTrue(ejected.shell.allowsSearch)
        assertEquals(6, ejected.shell.historyLimit)
        assertEquals(ChatShell.MATH, state.copy(cartridges = emptyList()).shell)
    }

    @Test
    fun replacingAProjectorAtTheSamePathChangesPageAndControls() {
        val projector = folder.newFile("same.gguf")
        val model = base.copy(projector = projector)
        fun bind(kind: String): ChatUiState {
            val key = "clip.has_${kind}_encoder".toByteArray()
            val bytes = ByteBuffer.allocate(37 + key.size).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0x46554747).putInt(3).putLong(0).putLong(1)
                .putLong(key.size.toLong()).put(key).putInt(7).put(1).array()
            projector.writeBytes(bytes)
            return ChatUiState(modelReady = true, mmprojReady = true, modelProfile = model.detectProfile(header))
        }
        val vision = bind("vision")
        assertEquals(ChatShell.MULTIMODAL_VISION, vision.shell)
        assertTrue(vision.canAttachImage)
        assertFalse(vision.copy(mmprojReady = false).canAttachImage)
        val audio = bind("audio")
        assertEquals(ChatShell.REALTIME_VOICE, audio.shell)
        assertFalse(audio.canAttachImage)
        assertNull(audio.shell.prompt)
        assertEquals(ChatShell.MATH, chatShell(base.detectProfile(header), null))
    }
}
