package dev.cartridge.runtime

import dev.cartridge.cartridge.InstalledCartridge
import dev.cartridge.data.SessionPreferences
import dev.cartridge.data.splitSiblings
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.engine.NativeEngine
import dev.cartridge.engine.VulkanDeviceInfo
import java.io.File

/** The native operations that change what is resident. The caller holds the engine gate. */
internal interface ModelEngine {
    fun load(model: RuntimeModel)
    fun mount(card: InstalledCartridge?): Long
    fun project(file: File?)
    fun threads(count: Int)
    fun context(tokens: Int)
    fun clearAdapters()
    fun release()
}

internal enum class ModelLoadMode { CPU, PAGED_CPU, VULKAN }

internal fun modelLoadMode(base: File, backend: InferenceBackend, totalRam: Long): ModelLoadMode {
    val bytes = splitSiblings(base)?.sumOf { it.length() } ?: base.length()
    return modelLoadMode(bytes, backend, totalRam)
}

internal fun modelLoadMode(bytes: Long, backend: InferenceBackend, totalRam: Long): ModelLoadMode {
    if (backend == InferenceBackend.VULKAN) {
        // ModelRuntime retries on CPU before the driver attempts a full offload.
        require(totalRam <= 0 || bytes < totalRam) { "Model exceeds device RAM for Vulkan offload" }
        return ModelLoadMode.VULKAN
    }
    // A full repack can add nearly another copy of the weights. Leave room for
    // Android, KV and compute buffers, and cap the cutoff even on large devices.
    val cap = 3L shl 30
    val limit = if (totalRam > 0) minOf(totalRam / 3, cap) else cap
    return if (bytes >= limit) ModelLoadMode.PAGED_CPU else ModelLoadMode.CPU
}

internal class NativeModelEngine(
    private val sessions: SessionPreferences,
    private val totalRam: Long,
) : ModelEngine {
    /** A process death inside the driver leaves the flag set for the next cold start. */
    private inline fun <T> withVulkanGuard(block: () -> T): T {
        sessions.markVulkanPending()
        return try {
            block()
        } finally {
            sessions.clearVulkanPending()
        }
    }

    /** null means this binary does not contain Vulkan. */
    fun probeVulkan(): VulkanDeviceInfo? {
        if (!runCatching { NativeEngine.hasVulkan() }.getOrDefault(false)) return null
        return runCatching { withVulkanGuard { NativeEngine.vulkanDeviceInfo() } }
            .getOrElse { VulkanDeviceInfo(false, "", "") }
    }

    override fun load(model: RuntimeModel) {
        val mode = modelLoadMode(model.base, model.backend, totalRam)
        NativeEngine.setThreads(model.threads)
        NativeEngine.setInferenceBackend(model.backend.nativeId)
        NativeEngine.setContextTokens(model.contextTokens)
        if (mode == ModelLoadMode.VULKAN) {
            withVulkanGuard { NativeEngine.loadBaseModel(model.base.absolutePath, paged = false) }
        } else {
            NativeEngine.loadBaseModel(model.base.absolutePath, paged = mode == ModelLoadMode.PAGED_CPU)
        }
    }

    override fun mount(card: InstalledCartridge?): Long = NativeEngine.switchCartridge(
        card?.adapterPath.orEmpty(),
        card?.manifest?.scale ?: 1f,
        card?.grammarPath.orEmpty(),
    )

    override fun project(file: File?) {
        if (file == null) NativeEngine.unloadMmproj() else NativeEngine.loadMmproj(file.absolutePath)
    }

    override fun clearAdapters() = NativeEngine.releaseAll()
    override fun threads(count: Int) = NativeEngine.setThreads(count)
    override fun context(tokens: Int) = NativeEngine.setContextTokens(tokens)
    override fun release() = NativeEngine.release()
}
