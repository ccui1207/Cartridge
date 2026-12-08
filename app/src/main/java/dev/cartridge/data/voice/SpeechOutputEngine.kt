package dev.cartridge.data.voice

/** Calls and callbacks are serialized on the Android main thread. */
interface SpeechOutputEngine {
    fun prepare(listener: Listener)
    fun enqueue(utteranceId: String, text: String)
    fun stopAndFlush()

    /** Releases the engine. Prepare again when a new session starts. */
    fun shutdown()

    interface Listener {
        fun onUtteranceDone(utteranceId: String)
        fun onQueueDone()
        fun onError(utteranceId: String, message: String)
    }
}
