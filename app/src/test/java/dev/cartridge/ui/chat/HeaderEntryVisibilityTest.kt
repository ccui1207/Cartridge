package dev.cartridge.ui.chat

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
        assertEquals("Cartridges", empty.label)
        assertEquals("卡带", cartridgeBar(true, null, "卡带").label)

        val mounted = cartridgeBar(modelReady = true, mountedName = "hello")
        assertEquals("hello", mounted.label)
    }

    @Test
    fun capsuleAsksToImportUntilABaseExists() {
        assertEquals("Models", modelCapsuleLabel(modelReady = false, modelLabel = ""))
        assertEquals("模型", modelCapsuleLabel(false, "", "模型"))
        assertEquals("qwen2.5-3b-instruct", modelCapsuleLabel(modelReady = true, modelLabel = "qwen2.5-3b-instruct-Q4_K_M.gguf"))
    }
}
