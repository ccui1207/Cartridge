package dev.cartridge.runtime

import dev.cartridge.engine.InferenceBackend.CPU
import dev.cartridge.engine.InferenceBackend.VULKAN
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelLoadModeTest {
    @get:Rule val folder = TemporaryFolder()
    private val gib = 1L shl 30

    @Test fun cpuUsesTheLowerOfOneThirdOfRamAndThreeGiB() {
        assertEquals(ModelLoadMode.CPU, modelLoadMode(2_104_932_768L, CPU, 8 * gib))
        assertEquals(ModelLoadMode.PAGED_CPU, modelLoadMode(2 * gib, CPU, 6 * gib))
        assertEquals(ModelLoadMode.CPU, modelLoadMode(3 * gib - 1, CPU, 12 * gib))
        assertEquals(ModelLoadMode.PAGED_CPU, modelLoadMode(3 * gib, CPU, 12 * gib))
        assertEquals(ModelLoadMode.PAGED_CPU, modelLoadMode(4 * gib, CPU, 0))
    }

    @Test fun countsEveryShardAndIgnoresUnrelatedFiles() {
        val first = folder.newFile("example-00001-of-00002.gguf").apply { writeBytes(ByteArray(6)) }
        folder.newFile("example-00002-of-00002.gguf").writeBytes(ByteArray(4))
        folder.newFile("other.gguf").writeBytes(ByteArray(50))
        assertEquals(ModelLoadMode.CPU, modelLoadMode(first, CPU, 33))
        assertEquals(ModelLoadMode.PAGED_CPU, modelLoadMode(first, CPU, 30))
    }

    @Test fun keepsVulkanForModelsThatFit() {
        assertEquals(ModelLoadMode.VULKAN, modelLoadMode(4 * gib, VULKAN, 12 * gib))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFullOffloadAtRamLimitSoRuntimeCanRetryOnCpu() {
        modelLoadMode(8 * gib, VULKAN, 8 * gib)
    }
}
