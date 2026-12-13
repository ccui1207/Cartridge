package dev.cartridge.data.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import dev.cartridge.localized
import java.util.Locale

class AndroidTtsOutputEngine(context: Context) : SpeechOutputEngine {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val waiting = ArrayDeque<Pair<String, String>>()
    private val playing = linkedSetOf<String>()
    private var engine: TextToSpeech? = null
    private var listener: SpeechOutputEngine.Listener? = null
    private var engineId = 0L
    private var focusId = 0L
    private var focusRequest: AudioFocusRequest? = null
    private var initStatus: Int? = null
    private var voices = emptyList<Voice>()
    private var lastLanguage: Locale? = null

    override fun prepare(listener: SpeechOutputEngine.Listener) {
        this.listener = listener
        if (engine != null || initStatus != null) return
        val id = ++engineId
        engine = runCatching {
            TextToSpeech(context) { status ->
                // Initialization may be reported before the constructor returns.
                main.post { onEngineInitialized(id, status) }
            }
        }.getOrElse {
            initStatus = TextToSpeech.ERROR
            null
        }
    }

    override fun enqueue(utteranceId: String, text: String) {
        waiting.addLast(utteranceId to text)
        drainWaiting()
    }

    override fun stopAndFlush() {
        waiting.clear()
        playing.clear()
        runCatching { engine?.stop() }
        releaseFocus()
    }

    override fun shutdown() {
        engineId++
        stopAndFlush()
        runCatching { engine?.shutdown() }
        engine = null
        listener = null
        initStatus = null
        voices = emptyList()
        lastLanguage = null
    }

    private fun onEngineInitialized(id: Long, status: Int) {
        if (id != engineId || engine == null) return
        initStatus = status
        if (status == TextToSpeech.SUCCESS) {
            val readyEngine = checkNotNull(engine)
            readyEngine.setAudioAttributes(attributes)
            voices = readyEngine.voices.orEmpty().toList()
            readyEngine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String) = Unit

                override fun onDone(utteranceId: String) {
                    main.post { if (id == engineId) completeUtterance(utteranceId) }
                }

                @Deprecated("Required by UtteranceProgressListener")
                override fun onError(utteranceId: String) {
                    postPlaybackFailure(id, utteranceId, playbackFailureMessage())
                }

                override fun onStop(utteranceId: String, interrupted: Boolean) {
                    postPlaybackFailure(id, utteranceId, localized("系统语音播报已停止，请重新聆听", "Playback stopped. Tap the microphone to listen again."))
                }
            })
        }
        drainWaiting()
    }

    private fun drainWaiting() {
        val status = initStatus ?: return
        while (waiting.isNotEmpty()) {
            val (id, text) = waiting.removeFirst()
            val current = engine
            if (status != TextToSpeech.SUCCESS || current == null) {
                failPlayback(id, localized("设备未提供可用的文字转语音服务", "No text-to-speech service is available on this device."))
                return
            }
            if (!requestFocus()) {
                failPlayback(id, localized("暂时无法获取音频焦点，请重试", "Audio is busy. Try again."))
                return
            }
            val language = if (hanCharacter.containsMatchIn(text)) Locale.SIMPLIFIED_CHINESE else Locale.US
            if (!selectLanguage(current, language)) {
                val label = languageLabel(language.toLanguageTag())
                failPlayback(id, localized("请在系统文字转语音设置中安装${label}语音包", "Install the $label voice in system text-to-speech settings."))
                return
            }
            playing.add(id)
            if (current.speak(text, TextToSpeech.QUEUE_ADD, null, id) != TextToSpeech.SUCCESS) {
                failPlayback(id, playbackFailureMessage())
                return
            }
        }
    }

    private fun selectLanguage(current: TextToSpeech, language: Locale): Boolean {
        if (lastLanguage == language) return true
        val localVoice = voices.asSequence()
            .filter { it.isInstalledLocalVoice() && it.locale.language == language.language }
            .maxWithOrNull(compareBy<Voice> { it.locale.country == language.country }.thenBy { it.quality })
        val selected = (localVoice != null && current.setVoice(localVoice) == TextToSpeech.SUCCESS) ||
            (current.setLanguage(language) >= TextToSpeech.LANG_AVAILABLE &&
                current.voice?.isInstalledLocalVoice() == true)
        if (selected) lastLanguage = language
        return selected
    }

    private fun Voice.isInstalledLocalVoice(): Boolean = !isNetworkConnectionRequired &&
        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features.orEmpty()

    private fun completeUtterance(id: String) {
        if (!playing.remove(id)) return
        val queueDone = playing.isEmpty() && waiting.isEmpty()
        if (queueDone) releaseFocus()
        listener?.onUtteranceDone(id)
        if (queueDone && playing.isEmpty() && waiting.isEmpty()) listener?.onQueueDone()
    }

    private fun requestFocus(): Boolean {
        if (focusRequest != null) return true
        val id = ++focusId
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change ->
                if (id == focusId && change < 0) {
                    playing.firstOrNull()?.let {
                        failPlayback(
                            it,
                            localized(
                                "音频焦点已切换，请重新聆听",
                                "Another app took over the audio. Tap the microphone to listen again.",
                            ),
                        )
                    }
                }
            }, main)
            .build()
        if (audioManager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        focusRequest = request
        return true
    }

    private fun releaseFocus() {
        focusId++
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
    }

    private fun playbackFailureMessage(): String =
        localized("语音播报失败，请检查系统文字转语音设置", "Playback failed. Check the system text-to-speech settings.")

    private fun failPlayback(utteranceId: String, message: String) {
        stopAndFlush()
        listener?.onError(utteranceId, message)
    }

    private fun postPlaybackFailure(id: Long, utteranceId: String, message: String) {
        main.post {
            if (id == engineId && utteranceId in playing) failPlayback(utteranceId, message)
        }
    }

    private companion object {
        val hanCharacter = Regex("\\p{IsHan}")
    }
}
