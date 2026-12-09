package dev.cartridge.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelDefaultsTest {
    @Test
    fun samplerDefaultsFollowTheModelFamily() {
        assertEquals(SamplingDefaults(1.0f, 0.95f, 64), samplingDefaults("gemma3", "gemma-3-4b"))
        assertEquals(SamplingDefaults(0.6f, 0.95f, 0), samplingDefaults("deepseek2", "deepseek-r1"))
        assertEquals(SamplingDefaults(0.7f, 0.8f, 20), samplingDefaults("qwen2", "Qwen2.5-3B"))
        assertEquals(SamplingDefaults(0.6f, 0.9f, 40), samplingDefaults("llama", "Llama-3.2-3B"))
        assertEquals(SamplingDefaults(0.7f, 0.9f, 40), samplingDefaults("mistral", "Mistral-7B"))
        assertEquals(SamplingDefaults(0.8f, 0.9f, 40), samplingDefaults(null, "unknown"))
    }

    @Test
    fun autoContextUsesTheTrainingWindowWithinTheDeviceBudget() {
        assertEquals(2048, autoContextTokens(null, 0L))
        assertEquals(2048, autoContextTokens(2048, 500L * 1024 * 1024))
        assertEquals(8192, autoContextTokens(32768, 1L * 1024 * 1024 * 1024))
        assertEquals(4096, autoContextTokens(32768, 2L * 1024 * 1024 * 1024))
        assertEquals(2048, autoContextTokens(32768, 5L * 1024 * 1024 * 1024))
        assertEquals(512, autoContextTokens(256, 1L * 1024 * 1024 * 1024))
    }

    @Test
    fun promptBudgetGrowsWithTheContextWindow() {
        assertEquals(2560, promptBudgetChars(2048, 512))
        assertEquals(6656, promptBudgetChars(4096, 512))
        assertEquals(256 * 2, promptBudgetChars(256, 512))
    }
}
