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
    external fun loadBaseModel(path: String)

    /** @return switch wall time in milliseconds. Empty [loraPath] ejects the cartridge. */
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
        maxTokens: Int,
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
        maxTokens: Int,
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
}
