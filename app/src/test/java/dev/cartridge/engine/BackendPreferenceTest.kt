package dev.cartridge.engine

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.cartridge.data.SessionPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BackendPreferenceTest {
    @Test
    fun backendPreferenceDefaultsToCpuAndRoundTrips() {
        val preferences = SessionPreferences(ApplicationProvider.getApplicationContext())

        assertEquals(InferenceBackend.CPU, preferences.readBackend())
        assertFalse(preferences.vulkanInitPending())

        preferences.saveBackend(InferenceBackend.VULKAN)
        preferences.markVulkanPending()

        assertEquals(InferenceBackend.VULKAN, preferences.readBackend())
        assertTrue(preferences.vulkanInitPending())

        preferences.clearVulkanPending()
        assertFalse(preferences.vulkanInitPending())
        assertEquals(InferenceBackend.VULKAN, preferences.readBackend())
    }

    @Test
    fun pendingVulkanBootFallsBackToCpuAndClearsTheFlag() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = SessionPreferences(context)
        preferences.saveBackend(InferenceBackend.VULKAN)
        preferences.markVulkanPending()

        val boot = bootInferenceBackend(preferences.readBackend(), preferences.vulkanInitPending())

        assertEquals(InferenceBackend.CPU, boot.backend)
        assertEquals(VulkanFallbackNotice, boot.notice)
        preferences.saveBackend(boot.backend)
        preferences.clearVulkanPending()
        assertEquals(InferenceBackend.CPU, preferences.readBackend())
        assertFalse(preferences.vulkanInitPending())
    }

    @Test
    fun savedVulkanStaysWhenThePreviousStartFinished() {
        val boot = bootInferenceBackend(InferenceBackend.VULKAN, vulkanInitPending = false)

        assertEquals(InferenceBackend.VULKAN, boot.backend)
        assertNull(boot.notice)
    }

    @Test
    fun vulkanOptionStaysDisabledWithoutABuildOrADevice() {
        assertFalse(vulkanOptionEnabled(buildHasVulkan = false, deviceAvailable = false))
        assertFalse(vulkanOptionEnabled(buildHasVulkan = true, deviceAvailable = false))
        assertFalse(vulkanOptionEnabled(buildHasVulkan = false, deviceAvailable = true))
        assertTrue(vulkanOptionEnabled(buildHasVulkan = true, deviceAvailable = true))
    }

    @Test
    fun unknownBackendWireFallsBackToCpu() {
        assertEquals(InferenceBackend.CPU, InferenceBackend.fromWire(null))
        assertEquals(InferenceBackend.CPU, InferenceBackend.fromWire("metal"))
        assertEquals(InferenceBackend.VULKAN, InferenceBackend.fromWire("vulkan"))
    }
}
