package dev.cartridge.runtime

import dev.cartridge.cartridge.CartridgeManifest
import dev.cartridge.cartridge.InstalledCartridge
import dev.cartridge.cartridge.SamplingSpec
import dev.cartridge.engine.InferenceBackend.CPU
import dev.cartridge.engine.InferenceBackend.VULKAN
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ModelRuntimeTest {
    private val engine = FakeEngine()
    private val runtime = ModelRuntime(engine)
    private val hash = "a".repeat(64)
    private val initial = RuntimeModel(File("a.gguf"), hash, CPU, 4, 2048, File("a.mmproj"), card("first"))
    private val other = RuntimeModel(File("b.gguf"), "b".repeat(64), CPU, 4, 2048)
    private val failure = RuntimeException("engine failure")

    @Test
    fun successfulLoadCommitsTheMountedModelAndReleaseClearsIt() = runBlocking {
        var committed: LoadedModel? = null
        val result = runtime.switchTo(initial) { committed = it }
        assertEquals(result, committed)
        assertEquals(initial, result.model)
        assertEquals(17L, result.switchMs)
        assertFalse(result.fellBack)
        assertMounted(initial)
        runtime.release()
        assertNull(runtime.active)
        assertNull(engine.loaded)
    }

    @Test
    fun switchingCartridgesReusesTheBase() = runBlocking {
        runtime.switchTo(initial)
        val next = card("next")
        assertEquals(17L, runtime.switchCartridge(next))
        assertMounted(initial.copy(cartridge = next))
        assertEquals(1, engine.loads.size)
    }

    @Test
    fun failedSwitchRemountsThePreviousAdapterAfterTheEngineClearsIt() = runBlocking {
        runtime.switchTo(initial)
        val next = card("next")
        engine.onMount = { if (it == next) throw failure }
        assertSame(failure, runCatching { runtime.switchCartridge(next) }.exceptionOrNull())
        assertMounted(initial)
    }

    @Test
    fun failedLoadRestoresBaseProjectorAndAdapter() = runBlocking {
        runtime.switchTo(initial)
        engine.onLoad = { if (it.base == other.base) throw failure }
        assertSame(failure, runCatching { runtime.switchTo(other) }.exceptionOrNull())
        assertMounted(initial)
    }

    @Test
    fun failedRollbackClearsActiveAndPreservesTheOriginalError() = runBlocking {
        runtime.switchTo(initial)
        engine.onLoad = { if (it.base == other.base) throw failure else error("rollback failed") }
        assertSame(failure, runCatching { runtime.switchTo(other) }.exceptionOrNull())
        assertNull(runtime.active)
    }

    @Test
    fun vulkanLoadFailureRetriesOnCpuAndReportsTheActualBackend() = runBlocking {
        engine.onLoad = { if (it.backend == VULKAN) throw failure }
        val result = runtime.switchTo(initial.copy(backend = VULKAN))
        assertEquals(listOf(VULKAN, CPU), engine.loads.map { it.backend })
        assertTrue(result.fellBack)
        assertEquals(initial, result.model)
        assertMounted(initial)
    }

    @Test
    fun failedCommitRestoresThePreviousModel() = runBlocking {
        runtime.switchTo(initial)
        val error = runCatching { runtime.switchTo(other) { throw failure } }.exceptionOrNull()
        assertSame(failure, error)
        assertMounted(initial)
    }

    @Test
    fun strictBackendSwitchRestoresCpuWhenTheVulkanMountFails() = runBlocking {
        runtime.switchTo(initial)
        engine.onMount = { if (it != null && engine.loaded?.backend == VULKAN) throw failure }
        val error = runCatching { runtime.switchTo(initial.copy(backend = VULKAN), strict = true) }.exceptionOrNull()
        assertSame(failure, error)
        assertMounted(initial)
    }

    @Test
    fun suspendedAdapterCanBeMountedAgainWithoutReloadingTheBase() = runBlocking {
        runtime.switchTo(initial)
        runtime.suspendAdapters()
        assertNull(engine.mounted)
        runtime.switchCartridge(initial.cartridge)
        assertMounted(initial)
        assertEquals(1, engine.loads.size)
    }

    @Test
    fun sameIdUpdateMountsNewPathWithoutReloadingBase() = runBlocking {
        runtime.switchTo(initial)
        val updated = requireNotNull(initial.cartridge).copy(adapterPath = "adapter-new.gguf")
        runtime.switchCartridge(updated)
        assertMounted(initial.copy(cartridge = updated))
        assertEquals(1, engine.loads.size)
    }

    @Test
    fun promotionFailureRestoresOldProjectorWithoutReloadingBase() = runBlocking {
        runtime.switchTo(initial)
        val error = runCatching { runtime.switchProjector(File("new.partial")) { throw failure } }.exceptionOrNull()
        assertSame(failure, error)
        assertMounted(initial)
        assertEquals(1, engine.loads.size)
    }

    @Test
    fun optionalAccessoriesCanFailAtStartupWithoutLosingTheBase() = runBlocking {
        engine.onProject = { if (it != null) throw failure }
        engine.onMount = { if (it != null) throw failure }
        val result = runtime.switchTo(initial)
        assertTrue(result.projectorFailed)
        assertNull(result.switchMs)
        assertMounted(initial.copy(cartridge = null, projector = null))
    }

    @Test
    fun requiredProjectorFailureRestoresTheEntirePreviousModel() = runBlocking {
        runtime.switchTo(initial)
        val invalid = File("bad.mmproj")
        engine.onProject = { if (it == invalid) throw failure }
        val error = runCatching { runtime.switchTo(other.copy(projector = invalid), strict = true) }.exceptionOrNull()
        assertSame(failure, error)
        assertMounted(initial)
    }

    @Test
    fun reselectingTheActiveModelDoesNotTouchTheNativeMapping() = runBlocking {
        runtime.switchTo(initial)
        engine.onMount = { error("unexpected remount") }
        engine.onProject = { error("unexpected projector change") }
        runtime.switchTo(initial)
        assertMounted(initial)
        assertEquals(1, engine.loads.size)
    }

    private fun assertMounted(model: RuntimeModel) {
        assertEquals(model, runtime.active)
        assertEquals(model.base, engine.loaded?.base)
        assertEquals(model.backend, engine.loaded?.backend)
        assertEquals(model.projector, engine.projector)
        assertEquals(model.cartridge, engine.mounted)
    }

    private fun card(id: String) = InstalledCartridge(
        CartridgeManifest(id, id, "1", hash, "$id.gguf", 1f, "", SamplingSpec(0.7f, 0.9f), null),
        "$id.gguf",
        null,
    )

    private class FakeEngine : ModelEngine {
        override fun threads(count: Int) = Unit
        override fun context(tokens: Int) = Unit
        val loads = mutableListOf<RuntimeModel>()
        var loaded: RuntimeModel? = null
        var mounted: InstalledCartridge? = null
        var projector: File? = null
        var onLoad: (RuntimeModel) -> Unit = {}
        var onMount: (InstalledCartridge?) -> Unit = {}
        var onProject: (File?) -> Unit = {}

        override fun load(model: RuntimeModel) {
            release()
            loads += model
            onLoad(model)
            loaded = model
        }

        override fun mount(card: InstalledCartridge?): Long {
            mounted = null
            onMount(card)
            mounted = card
            return 17L
        }

        override fun project(file: File?) {
            projector = null
            onProject(file)
            projector = file
        }

        override fun clearAdapters() {
            mounted = null
        }

        override fun release() {
            loaded = null
            mounted = null
            projector = null
        }
    }
}
