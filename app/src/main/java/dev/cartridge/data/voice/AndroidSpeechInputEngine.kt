package dev.cartridge.data.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

class AndroidSpeechInputEngine(context: Context) : SpeechInputEngine {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null

    override fun start(listener: SpeechInputEngine.Listener) = onMain {
        val onDeviceAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        startRecognition(listener, onDeviceAvailable)
    }

    override fun stop() = onMain { releaseRecognizer() }

    private fun startRecognition(listener: SpeechInputEngine.Listener, onDevice: Boolean) {
        releaseRecognizer()
        val source = if (onDevice) SpeechSource.ON_DEVICE else SpeechSource.SYSTEM
        try {
            val current = if (onDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                    listener.onError(SpeechInputError("设备未提供可用的语音识别服务"))
                    return
                }
                SpeechRecognizer.createSpeechRecognizer(context)
            }
            recognizer = current
            current.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit

                override fun onRmsChanged(rmsdB: Float) {
                    if (current === recognizer) listener.onRms(rmsdB)
                }

                override fun onResults(results: Bundle?) {
                    if (current === recognizer) listener.onFinal(results.firstTranscript())
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (current === recognizer) listener.onPartial(partialResults.firstTranscript())
                }

                override fun onError(error: Int) {
                    if (current !== recognizer) return
                    if (onDevice && error in offlineUnavailableErrors) {
                        startRecognition(listener, onDevice = false)
                    } else {
                        listener.onError(recognitionError(source, error))
                    }
                }
            })
            val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                if (onDevice) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            listener.onSource(source)
            current.startListening(request)
        } catch (_: SecurityException) {
            releaseRecognizer()
            listener.onError(SpeechInputError("请授权麦克风后开始聆听"))
        } catch (_: RuntimeException) {
            releaseRecognizer()
            if (onDevice) startRecognition(listener, onDevice = false)
            else listener.onError(SpeechInputError("无法启动系统语音识别，请重试"))
        }
    }

    private fun releaseRecognizer() {
        val previous = recognizer ?: return
        recognizer = null
        runCatching { previous.cancel() }
        runCatching { previous.destroy() }
    }

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post { action() }
    }

    private fun Bundle?.firstTranscript(): String =
        this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    private companion object {
        val offlineUnavailableErrors = setOf(
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
        )
    }
}

internal fun recognitionError(source: SpeechSource, error: Int): SpeechInputError {
    val message = when (error) {
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "请授权麦克风后开始聆听"
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "未听清，请重试"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "语音识别网络不可用，请重试"
        SpeechRecognizer.ERROR_SERVER -> "语音识别服务暂不可用"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "当前语言的语音识别不可用"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "语音识别服务正忙，请重试"
        else -> "语音识别失败，请重试（$error）"
    }
    val showOfflinePackGuide = source == SpeechSource.SYSTEM && when (error) {
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> true
        else -> false
    }
    return SpeechInputError(message, showOfflinePackGuide)
}
