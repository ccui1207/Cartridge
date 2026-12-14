package dev.cartridge.runtime

import dev.cartridge.cartridge.InstalledCartridge
import dev.cartridge.data.SessionPreferences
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

internal class NativeModelEngine(private val sessions: SessionPreferences) : ModelEngine {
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
        NativeEngine.setThreads(model.threads)
        NativeEngine.setInferenceBackend(model.backend.nativeId)
        NativeEngine.setContextTokens(model.contextTokens)
        if (model.backend == InferenceBackend.VULKAN) {
            withVulkanGuard { NativeEngine.loadBaseModel(model.base.absolutePath) }
        } else {
            NativeEngine.loadBaseModel(model.base.absolutePath)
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
