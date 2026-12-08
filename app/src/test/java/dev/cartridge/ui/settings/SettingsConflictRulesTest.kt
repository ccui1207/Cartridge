package dev.cartridge.ui.settings

import dev.cartridge.data.catalog.MirrorPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsConflictRulesTest {
    @Test
    fun generatingLocksBackendAndThreads() {
        val state = controls(isGenerating = true, vulkanAvailable = true)
        assertFalse(state.backendEnabled)
        assertFalse(state.threadsEnabled)
        assertFalse(state.vulkanSegmentEnabled)
        assertEquals("生成或切换完成后可调整", state.lockCaption)
    }

    @Test
    fun reloadingLocksBackendAndThreads() {
        val state = controls(isReloading = true, vulkanAvailable = true)
        assertFalse(state.backendEnabled)
        assertFalse(state.threadsEnabled)
        assertEquals("生成或切换完成后可调整", state.lockCaption)
    }

    @Test
    fun vulkanUnavailableDisablesOnlyThatSegment() {
        val state = controls(vulkanAvailable = false)
        assertTrue(state.backendEnabled)
        assertTrue(state.threadsEnabled)
        assertFalse(state.vulkanSegmentEnabled)
        assertNull(state.lockCaption)
    }

    @Test
    fun webSearchAndMirrorDoNotChangeEachOther() {
        val searchOn = controls(webSearch = true, mirror = MirrorPreference.MODELSCOPE_FIRST)
        val searchOff = controls(webSearch = false, mirror = MirrorPreference.MODELSCOPE_FIRST)
        assertEquals(searchOn.mirror, searchOff.mirror)
        assertEquals(MirrorPreference.MODELSCOPE_FIRST, searchOff.mirror)
        assertTrue(searchOn.webSearch)
        assertFalse(searchOff.webSearch)

        val huggingFace = controls(webSearch = true, mirror = MirrorPreference.HUGGINGFACE_FIRST)
        assertTrue(huggingFace.webSearch)
        assertEquals(searchOn.webSearch, huggingFace.webSearch)
        assertEquals(MirrorPreference.HUGGINGFACE_FIRST, huggingFace.mirror)
    }

    private fun controls(
        isGenerating: Boolean = false,
        isReloading: Boolean = false,
        vulkanAvailable: Boolean = true,
        webSearch: Boolean = false,
        mirror: MirrorPreference = MirrorPreference.AUTO,
    ) = resolveSettingsControlsState(
        isGenerating = isGenerating,
        isReloading = isReloading,
        vulkanAvailable = vulkanAvailable,
        webSearch = webSearch,
        mirror = mirror,
    )
}
