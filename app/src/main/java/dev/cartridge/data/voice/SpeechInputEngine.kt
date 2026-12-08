package dev.cartridge.data.voice

enum class SpeechSource(val label: String) {
    ON_DEVICE("ON-DEVICE"),
    SYSTEM("SYSTEM ASR"),
}

data class SpeechInputError(val message: String, val showOfflinePackGuide: Boolean = false)

/** One microphone turn. Calls and callbacks are serialized on the Android main thread. */
interface SpeechInputEngine {
    fun start(listener: Listener)
    fun stop()

    interface Listener {
        fun onSource(source: SpeechSource)
        fun onPartial(text: String)
        fun onFinal(text: String)
        fun onRms(rmsDb: Float)
        fun onError(error: SpeechInputError)
    }
}
