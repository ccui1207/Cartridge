package dev.cartridge.data.voice

import android.speech.SpeechRecognizer
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AndroidRealtimeVoiceControllerTest {
    @get:Rule val language = dev.cartridge.ChineseLocaleRule()

    private val asr = FakeAsr()
    private val tts = FakeTts()
    private val llm = FakeLlm()
    private var permission = true
    private val controller = AndroidRealtimeVoiceController(asr, tts, { permission }, llm)

    @Test fun voiceTurnStartsPlaybackBeforeGenerationEndsAndThenListensAgain() {
        assertEquals(VoiceSessionState.READY, controller.session.value)
        controller.startListening()
        assertEquals(VoiceSessionState.LISTENING, controller.session.value)
        asr.current.onSource(SpeechSource.ON_DEVICE)
        asr.current.onPartial("你")
        asr.current.onRms(7f)
        assertEquals("你", controller.presentation.value.partial)
        assertEquals(7f, controller.presentation.value.rmsDb, 0f)
        asr.current.onFinal("你好")
        assertEquals(VoiceSessionState.THINKING, controller.session.value)
        assertEquals("你好", llm.prompt)

        llm.current.onToken("你好。尾巴")
        assertEquals(VoiceSessionState.SPEAKING, controller.session.value)
        assertEquals(listOf("你好。"), tts.spoken.values.toList())
        assertEquals("你好。尾巴", controller.presentation.value.reply)
        tts.finishFirst()
        assertEquals(VoiceSessionState.THINKING, controller.session.value)
        llm.current.onComplete()
        assertEquals(listOf("尾巴"), tts.spoken.values.toList())
        tts.finishFirst()
        assertEquals(VoiceSessionState.LISTENING, controller.session.value)
        assertEquals(2, asr.starts)
    }

    @Test fun interruptDuringThinkingCancelsModelAndRejectsItsLateTokens() {
        controller.startListening()
        asr.current.onFinal("first")
        val previous = llm.current
        controller.interrupt()
        assertTrue(llm.cancelled)
        assertTrue(tts.flushed)
        assertEquals(VoiceSessionState.LISTENING, controller.session.value)
        asr.current.onFinal("second")
        previous.onToken("stale!")
        previous.onComplete()
        assertTrue(tts.spoken.isEmpty())
        assertEquals(VoiceSessionState.THINKING, controller.session.value)
    }

    @Test fun interruptDuringSpeakingClearsQueueAndIgnoresLatePlaybackCallbacks() {
        controller.startListening()
        asr.current.onFinal("first")
        llm.current.onToken("一句。两句。")
        val previousId = tts.spoken.keys.first()
        assertFalse(tts.spoken.isEmpty())
        controller.interrupt()
        assertTrue(llm.cancelled)
        assertTrue(tts.spoken.isEmpty())
        tts.listener.onUtteranceDone(previousId)
        assertEquals(VoiceSessionState.LISTENING, controller.session.value)
    }

    @Test fun microphonePermissionDenialNeverStartsAudio() {
        permission = false
        controller.startListening()
        assertEquals(VoiceSessionState.READY, controller.session.value)
        assertEquals(0, asr.starts)
        assertNotNull(controller.presentation.value.error)
    }

    @Test fun asrErrorStopsSessionAndIgnoresItsLateResult() {
        controller.startListening()
        val previous = asr.current
        previous.onError(SpeechInputError("识别出错"))
        previous.onFinal("late")
        assertEquals(VoiceSessionState.READY, controller.session.value)
        assertEquals("识别出错", controller.presentation.value.error)
        assertEquals(null, llm.prompt)
    }

    @Test fun systemAsrUnavailableReturnsToReadyWithActionableGuidance() {
        for (code in listOf(
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
        )) {
            controller.startListening()
            asr.current.onSource(SpeechSource.SYSTEM)
            asr.current.onError(recognitionError(SpeechSource.SYSTEM, code))
            assertEquals(VoiceSessionState.READY, controller.session.value)
            assertEquals(SpeechSource.SYSTEM, controller.presentation.value.source)
            assertTrue(controller.presentation.value.actions.contains(VoiceAction.USE_ENGLISH))
            assertTrue(controller.presentation.value.actions.contains(VoiceAction.OPEN_VOICE_SETTINGS))
            assertTrue(tts.released)
            assertEquals(null, llm.prompt)
        }
        controller.startListening()
        assertTrue(controller.presentation.value.actions.isEmpty())
    }

    @Test fun onDeviceFailureDoesNotOfferSystemGuidance() {
        controller.startListening()
        asr.current.onSource(SpeechSource.ON_DEVICE)
        asr.current.onError(recognitionError(SpeechSource.ON_DEVICE, SpeechRecognizer.ERROR_NETWORK))
        assertEquals(VoiceSessionState.READY, controller.session.value)
        assertTrue(controller.presentation.value.actions.isEmpty())
    }

    @Test fun useEnglishRestartsListening() {
        controller.startListening()
        asr.current.onError(SpeechInputError("没有中文包", listOf(VoiceAction.USE_ENGLISH)))
        assertEquals(VoiceSessionState.READY, controller.session.value)
        val before = asr.starts

        assertTrue(controller.useEnglish())

        assertEquals(before + 1, asr.starts)
        assertEquals(VoiceSessionState.LISTENING, controller.session.value)
        assertEquals(null, controller.presentation.value.error)
    }

    @Test fun downloadLanguagePackExplainsWhatHappensNext() {
        assertTrue(controller.downloadLanguagePack())

        assertEquals("正在下载语音包，完成后重新点麦克风", controller.presentation.value.error)
        assertTrue(controller.presentation.value.actions.isEmpty())

        asr.downloadSupported = false
        assertFalse(controller.downloadLanguagePack())
        assertEquals(VoiceSessionState.READY, controller.session.value)
        assertTrue(controller.presentation.value.actions.contains(VoiceAction.OPEN_VOICE_SETTINGS))
    }

    @Test fun englishVoiceInstructionsFollowTheInterfaceLocale() {
        Locale.setDefault(Locale.US)
        permission = false
        controller.startListening()
        assertEquals("Allow microphone access to start listening.", controller.presentation.value.error)
        assertTrue(controller.downloadLanguagePack())
        assertEquals(
            "Downloading the speech pack. Tap the microphone again when it finishes.",
            controller.presentation.value.error,
        )
    }

    @Test fun playbackFailureOffersTtsSettings() {
        controller.startListening()
        asr.current.onFinal("first")
        llm.current.onToken("一句。")
        val utterance = tts.spoken.keys.first()

        tts.listener.onError(utterance, "请在系统文字转语音设置中安装中文语音包")

        assertEquals(VoiceSessionState.READY, controller.session.value)
        assertTrue(controller.presentation.value.actions.contains(VoiceAction.OPEN_TTS_SETTINGS))
    }

    @Test fun stoppingReleasesAudioAndDoesNotRestartAfterLateCallbacks() {
        controller.startListening()
        asr.current.onFinal("first")
        llm.current.onToken("一句。")
        controller.stop()
        llm.current.onComplete()
        assertEquals(VoiceSessionState.READY, controller.session.value)
        assertTrue(tts.released)
        assertEquals(1, asr.starts)
        assertEquals("", controller.presentation.value.transcript)
        assertEquals("", controller.presentation.value.reply)
    }

    private class FakeAsr : SpeechInputEngine {
        var starts = 0
        var downloadSupported = true
        lateinit var current: SpeechInputEngine.Listener
        override fun start(listener: SpeechInputEngine.Listener) {
            starts++
            current = listener
        }
        override fun stop() = Unit
        override fun useEnglish(): Boolean = true
        override fun downloadLanguagePack(): Boolean = downloadSupported
    }

    private class FakeTts : SpeechOutputEngine {
        var flushed = false
        var released = false
        val spoken = linkedMapOf<String, String>()
        lateinit var listener: SpeechOutputEngine.Listener
            private set
        override fun prepare(listener: SpeechOutputEngine.Listener) {
            this.listener = listener
        }
        override fun enqueue(utteranceId: String, text: String) {
            spoken[utteranceId] = text
        }
        fun finishFirst() {
            val id = spoken.keys.first()
            spoken.remove(id)
            listener.onUtteranceDone(id)
            if (spoken.isEmpty()) listener.onQueueDone()
        }
        override fun stopAndFlush() {
            flushed = true
            spoken.clear()
        }
        override fun shutdown() {
            released = true
            stopAndFlush()
        }
    }

    private class FakeLlm : VoiceLanguageModel {
        var prompt: String? = null
        var cancelled = false
        lateinit var current: VoiceLanguageModel.Listener
        override fun generate(text: String, listener: VoiceLanguageModel.Listener) {
            prompt = text
            current = listener
        }
        override fun cancel() {
            cancelled = true
        }
    }
}
