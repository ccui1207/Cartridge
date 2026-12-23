package dev.cartridge.engine

/**
 * JNI surface for the resident base model.
 *
 * The token callback runs on the caller thread. It may call [cancel].
 * It must not call [generateStream] again.
 */
object NativeEngine {
    init {
        System.loadLibrary("cartridge")
    }

    fun interface TokenCallback {
        /** @return false to stop generation. */
        fun onToken(piece: String): Boolean
    }

    interface MediaCallback {
        fun onEncodingImage()

        /** @return false to stop generation. */
        fun onToken(piece: String): Boolean
    }

    @JvmStatic
    external fun loadBaseModel(path: String, paged: Boolean)

    /**
     * An empty [loraPath] ejects the adapter. Changing only grammar keeps a clean
     * text prefix eligible for reuse within the same session.
     * @return switch wall time in milliseconds.
     */
    @JvmStatic
    external fun switchCartridge(loraPath: String, scale: Float, grammarPath: String): Long

    @JvmStatic
    external fun unloadLora(loraPath: String)

    @JvmStatic
    external fun applyChatTemplate(roles: Array<String>, contents: Array<String>): String

    @JvmStatic
    external fun generateStream(
        prompt: String,
        temperature: Float,
        topP: Float,
        topK: Int,
        maxTokens: Int,
        sessionId: Long,
        systemPrompt: String,
        callback: TokenCallback,
    )

    /** Optional vision projector. Text mode stays available after [unloadMmproj]. */
    @JvmStatic
    external fun loadMmproj(path: String)

    @JvmStatic
    external fun unloadMmproj()

    @JvmStatic
    external fun hasMmproj(): Boolean

    /** Marker replaced by the image chunk. Safe to call before a projector is loaded. */
    @JvmStatic
    external fun mediaMarker(): String

    /**
     * Same completion loop as [generateStream], after the image is encoded.
     * [MediaCallback.onEncodingImage] runs before the first token.
     */
    @JvmStatic
    external fun generateStreamWithImage(
        prompt: String,
        temperature: Float,
        topP: Float,
        topK: Int,
        maxTokens: Int,
        sessionId: Long,
        systemPrompt: String,
        imagePath: String,
        callback: MediaCallback,
    )

    @JvmStatic
    external fun cancel()

    @JvmStatic
    external fun releaseAll()

    @JvmStatic
    external fun release()

    @JvmStatic
    external fun lastSwitchMillis(): Long

    @JvmStatic
    external fun tokensPerSecond(): Float

    @JvmStatic
    external fun nativeMemoryMb(): Float

    /** Rebuilds the context when a base model is loaded. The mmap stays in place. */
    @JvmStatic
    external fun setThreads(count: Int)

    /** Rebuilds llama_context with a new window. Only call while idle. */
    @JvmStatic
    external fun setContextTokens(tokens: Int)

    @JvmStatic
    external fun threadCount(): Int

    /** Milliseconds from prefill start to the first sampled token. -1 if none yet. */
    @JvmStatic
    external fun lastTtftMillis(): Long

    /** True when this APK was built with CARTRIDGE_HAS_VULKAN. */
    @JvmStatic
    external fun hasVulkan(): Boolean

    /** 0 is CPU, 1 is Vulkan. Takes effect on the next [loadBaseModel]. */
    @JvmStatic
    external fun setInferenceBackend(backend: Int)

    @JvmStatic
    external fun vulkanDeviceInfo(): VulkanDeviceInfo

    @JvmStatic
    external fun onTrimMemory(level: Int)

    @JvmStatic
    external fun updateThermalState(status: Int, batteryTempC: Float)

    @JvmStatic
    external fun setExpertCacheEnabled(enabled: Boolean)

    @JvmStatic
    external fun runtimeTelemetry(): RuntimeTelemetrySnapshot
}

/** JNI constructs this from the ggml Vulkan device. [available] is false when the backend or GPU is missing. */
class VulkanDeviceInfo(
    @JvmField val available: Boolean,
    @JvmField val name: String,
    @JvmField val memory: String,
)

/** Live memory, expert-cache, and decode I/O snapshot exposed without extra UI configuration. */
class RuntimeTelemetrySnapshot(
    @JvmField val modelBytes: Long,
    @JvmField val rssMb: Float,
    @JvmField val anonMb: Float,
    @JvmField val fileMb: Float,
    @JvmField val cacheBudgetMb: Float,
    @JvmField val cacheUsedMb: Float,
    @JvmField val cacheHitRate: Float,
    @JvmField val flashMbPerTok: Float,
    @JvmField val ttftMs: Long,
    @JvmField val tokensPerSecond: Float,
    @JvmField val thermalStatus: Int,
    @JvmField val swapDeltaPages: Long,
    @JvmField val expertCacheActive: Boolean,
    @JvmField val hasArmI8mm: Boolean,
    @JvmField val backendLabel: String,
    @JvmField val loadMode: String,
)
