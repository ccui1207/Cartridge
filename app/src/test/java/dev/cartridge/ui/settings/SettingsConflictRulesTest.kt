package dev.cartridge.ui.settings

import dev.cartridge.data.catalog.MirrorPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class SettingsConflictRulesTest {
    @Test
    fun generatingLocksBackendAndThreads() {
        assertLocked { controls(isGenerating = true, vulkanAvailable = true) }
    }

    @Test
    fun reloadingLocksBackendAndThreads() {
        assertLocked { controls(isReloading = true, vulkanAvailable = true) }
    }

    private fun assertLocked(resolve: () -> SettingsControlsState) {
        val original = Locale.getDefault()
        try {
            for ((locale, expected) in listOf(
                Locale.CHINA to "生成或切换完成后可调整",
                Locale.US to "Wait for generation or switching to finish",
            )) {
                Locale.setDefault(locale)
                val state = resolve()
                assertFalse(state.backendEnabled)
                assertFalse(state.threadsEnabled)
                assertFalse(state.vulkanSegmentEnabled)
                assertEquals(expected, state.lockCaption)
            }
        } finally {
            Locale.setDefault(original)
        }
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
