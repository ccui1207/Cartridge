package dev.cartridge.data.voice

import dev.cartridge.localized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class VoiceSessionState {
    READY,
    LISTENING,
    THINKING,
    SPEAKING,
}

data class VoicePresentation(
    val source: SpeechSource? = null,
    val partial: String = "",
    val transcript: String = "",
    val reply: String = "",
    val rmsDb: Float = -2f,
    val error: String? = null,
    val actions: List<VoiceAction> = emptyList(),
)

/** Session actions and engine callbacks are serialized on the main thread. */
interface RealtimeVoiceController {
    val session: StateFlow<VoiceSessionState>
    val presentation: StateFlow<VoicePresentation>
    val audioAttached: Boolean
    fun startListening()
    fun interrupt()
    fun stop()

    /** Ask the input engine for the offline language pack. False when unsupported. */
    fun downloadLanguagePack(): Boolean = false

    /** Switch to English recognition and start listening again. */
    fun useEnglish(): Boolean = false
}

/** Ready-only controller for callers that have no audio backend attached. */
class UnboundRealtimeVoiceController : RealtimeVoiceController {
    override val session: StateFlow<VoiceSessionState> = MutableStateFlow(VoiceSessionState.READY).asStateFlow()
    override val presentation: StateFlow<VoicePresentation> = MutableStateFlow(VoicePresentation()).asStateFlow()
    override val audioAttached: Boolean = false

    override fun startListening() = Unit
    override fun interrupt() = Unit
    override fun stop() = Unit
}

/** Adapter to the active chat session and its streaming model. */
interface VoiceLanguageModel {
    fun generate(text: String, listener: Listener)
    fun cancel()

    interface Listener {
        fun onToken(token: String)
        fun onComplete()
        fun onError(message: String)
    }
}

class AndroidRealtimeVoiceController(
    private val input: SpeechInputEngine,
    private val output: SpeechOutputEngine,
    private val hasRecordPermission: () -> Boolean,
    private val languageModel: VoiceLanguageModel,
) : RealtimeVoiceController {
    private val _session = MutableStateFlow(VoiceSessionState.READY)
    override val session: StateFlow<VoiceSessionState> = _session.asStateFlow()
    private val _presentation = MutableStateFlow(VoicePresentation())
    override val presentation: StateFlow<VoicePresentation> = _presentation.asStateFlow()
    override val audioAttached: Boolean = true

    private val chunker = SentenceStreamChunker()
    private val pendingSpeech = mutableSetOf<String>()
    private var turnId = 0L
    private var utteranceId = 0L
    private var generating = false
    private var closed = false

    private val playbackListener = object : SpeechOutputEngine.Listener {
        override fun onUtteranceDone(utteranceId: String) {
            if (pendingSpeech.remove(utteranceId)) advanceAfterPlayback()
        }

        override fun onQueueDone() = Unit

        override fun onError(utteranceId: String, message: String) {
            if (utteranceId in pendingSpeech) {
                resetToReady(message, listOf(VoiceAction.OPEN_TTS_SETTINGS))
            }
        }
    }

    override fun startListening() {
        if (_session.value == VoiceSessionState.READY) listen()
    }

    override fun downloadLanguagePack(): Boolean {
        val started = input.downloadLanguagePack()
        _presentation.update {
            it.copy(
                error = if (started) {
                    localized(
                        "正在下载语音包，完成后重新点麦克风",
                        "Downloading the speech pack. Tap the microphone again when it finishes.",
                    )
                } else {
                    localized("无法自动下载语音包，请在系统语音设置中手动下载", "Download the speech pack manually in system voice settings.")
                },
                actions = if (started) emptyList() else listOf(VoiceAction.OPEN_VOICE_SETTINGS),
            )
        }
        return started
    }

    override fun useEnglish(): Boolean {
        if (!input.useEnglish()) return false
        if (_session.value == VoiceSessionState.READY) listen()
        return true
    }

    override fun interrupt() {
        when (_session.value) {
            VoiceSessionState.READY -> listen()
            VoiceSessionState.LISTENING -> Unit
            VoiceSessionState.THINKING, VoiceSessionState.SPEAKING -> {
                discardTurn()
                output.stopAndFlush()
                listen()
            }
        }
    }

    override fun stop() = resetToReady()

    fun shutdown() {
        closed = true
        stop()
    }

    private fun listen() {
        if (closed) return
        if (!hasRecordPermission()) {
            resetToReady(microphonePermissionMessage())
            return
        }
        val id = ++turnId
        _presentation.update {
            it.copy(source = null, partial = "", rmsDb = -2f, error = null, actions = emptyList())
        }
        _session.value = VoiceSessionState.LISTENING
        output.prepare(playbackListener)
        input.start(object : SpeechInputEngine.Listener {
            private fun isCurrent() = id == turnId && _session.value == VoiceSessionState.LISTENING

            override fun onSource(source: SpeechSource) {
                if (isCurrent()) _presentation.update { it.copy(source = source) }
            }

            override fun onPartial(text: String) {
                if (isCurrent()) _presentation.update { it.copy(partial = text) }
            }

            override fun onFinal(text: String) {
                if (!isCurrent()) return
                val transcript = text.trim()
                if (transcript.isEmpty()) {
                    resetToReady(unclearSpeechMessage())
                } else {
                    beginGeneration(id, transcript)
                }
            }

            override fun onRms(rmsDb: Float) {
                if (isCurrent() && rmsDb.isFinite()) _presentation.update { it.copy(rmsDb = rmsDb) }
            }

            override fun onError(error: SpeechInputError) {
                if (isCurrent()) resetToReady(error.message, error.actions)
            }
        })
    }

    private fun beginGeneration(id: Long, transcript: String) {
        _session.value = VoiceSessionState.THINKING
        _presentation.update { it.copy(partial = "", transcript = transcript, reply = "", rmsDb = -2f) }
        input.stop()
        generating = true
        languageModel.generate(transcript, object : VoiceLanguageModel.Listener {
            private fun isCurrent() = id == turnId && generating

            override fun onToken(token: String) {
                if (!isCurrent()) return
                _presentation.update { it.copy(reply = it.reply + token) }
                enqueueSentences(id, chunker.append(token))
            }

            override fun onComplete() {
                if (!isCurrent()) return
                enqueueSentences(id, chunker.flush())
                if (!isCurrent()) return
                generating = false
                advanceAfterPlayback()
            }

            override fun onError(message: String) {
                if (!isCurrent()) return
                generating = false
                resetToReady(message)
            }
        })
    }

    private fun enqueueSentences(id: Long, sentences: List<String>) {
        for (sentence in sentences) {
            if (id != turnId) return
            val utterance = "voice-${++utteranceId}"
            pendingSpeech.add(utterance)
            _session.value = VoiceSessionState.SPEAKING
            output.enqueue(utterance, sentence)
        }
    }

    private fun advanceAfterPlayback() {
        if (pendingSpeech.isNotEmpty()) return
        if (generating) _session.value = VoiceSessionState.THINKING else listen()
    }

    private fun discardTurn() {
        turnId++
        pendingSpeech.clear()
        chunker.reset()
        val cancelGeneration = generating
        generating = false
        if (cancelGeneration) languageModel.cancel()
    }

    private fun resetToReady(error: String? = null, actions: List<VoiceAction> = emptyList()) {
        discardTurn()
        input.stop()
        output.shutdown()
        _presentation.update {
            if (error == null) VoicePresentation()
            else it.copy(partial = "", rmsDb = -2f, error = error, actions = actions)
        }
        _session.value = VoiceSessionState.READY
    }
}
