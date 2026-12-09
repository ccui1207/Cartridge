package dev.cartridge.data.voice

enum class SpeechSource(val label: String) {
    ON_DEVICE("ON-DEVICE"),
    SYSTEM("SYSTEM ASR"),
}

/** Follow-up actions the voice stage can offer next to an input or playback error. */
enum class VoiceAction {
    DOWNLOAD_LANGUAGE_PACK,
    USE_ENGLISH,
    OPEN_VOICE_SETTINGS,
    OPEN_TTS_SETTINGS,
}

data class SpeechInputError(
    val message: String,
    val actions: List<VoiceAction> = emptyList(),
)

/** One microphone turn. Calls and callbacks are serialized on the Android main thread. */
interface SpeechInputEngine {
    fun start(listener: Listener)
    fun stop()

    /** Switch later turns to English. False when the engine cannot change its language. */
    fun useEnglish(): Boolean = false

    /** Ask the system to fetch the offline language pack for the current language. */
    fun downloadLanguagePack(): Boolean = false

    interface Listener {
        fun onSource(source: SpeechSource)
        fun onPartial(text: String)
        fun onFinal(text: String)
        fun onRms(rmsDb: Float)
        fun onError(error: SpeechInputError)
    }
}
