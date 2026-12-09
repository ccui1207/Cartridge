package dev.cartridge.data.voice

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import java.util.Locale

class AndroidSpeechInputEngine(context: Context) : SpeechInputEngine {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    // Session-scoped: an English fallback must not silently persist across restarts.
    private var languageOverride: String? = null
    private var recognizer: SpeechRecognizer? = null
    private var downloader: SpeechRecognizer? = null

    override fun start(listener: SpeechInputEngine.Listener) = onMain { begin(listener) }

    override fun stop() = onMain { releaseRecognizer() }

    override fun useEnglish(): Boolean {
        languageOverride = Locale.US.toLanguageTag()
        return true
    }

    override fun downloadLanguagePack(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) startPackDownload() else false

    private fun begin(listener: SpeechInputEngine.Listener) {
        releaseRecognizer()
        val language = preferredLanguage()
        val onDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        if (!onDevice && !hasNetwork(context)) {
            listener.onError(offlineUnavailableError(language, englishLikelyMissing = false))
            return
        }
        startRecognition(listener, language, onDevice)
    }

    private fun startRecognition(
        listener: SpeechInputEngine.Listener,
        language: String,
        onDevice: Boolean,
    ) {
        releaseRecognizer()
        val source = if (onDevice) SpeechSource.ON_DEVICE else SpeechSource.SYSTEM
        try {
            val current = if (onDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                    listener.onError(
                        SpeechInputError("设备未提供可用的语音识别服务", listOf(VoiceAction.OPEN_VOICE_SETTINGS)),
                    )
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

                override fun onRmsChanged(rmsDb: Float) {
                    if (current === recognizer) listener.onRms(rmsDb)
                }

                override fun onResults(results: Bundle?) {
                    if (current === recognizer) listener.onFinal(results.firstTranscript())
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (current === recognizer) listener.onPartial(partialResults.firstTranscript())
                }

                override fun onError(error: Int) {
                    if (current !== recognizer) return
                    val guidance = if (onDevice) {
                        languagePackGuidance(language, error, hasNetwork(context))
                    } else {
                        null
                    }
                    when {
                        guidance != null -> listener.onError(guidance)
                        onDevice && error in offlineUnavailableErrors && hasNetwork(context) ->
                            // The on-device model cannot handle this language; the online
                            // recognizer is the only remaining option when a network exists.
                            startRecognition(listener, language, onDevice = false)
                        onDevice && error in offlineUnavailableErrors ->
                            listener.onError(offlineUnavailableError(language, englishLikelyMissing = true))
                        else -> listener.onError(recognitionError(source, error))
                    }
                }
            })
            listener.onSource(source)
            current.startListening(request(language, onDevice))
        } catch (_: SecurityException) {
            releaseRecognizer()
            listener.onError(SpeechInputError("请授权麦克风后开始聆听"))
        } catch (_: RuntimeException) {
            releaseRecognizer()
            if (onDevice && hasNetwork(context)) {
                startRecognition(listener, language, onDevice = false)
            } else if (!onDevice) {
                listener.onError(SpeechInputError("无法启动系统语音识别，请重试"))
            } else {
                listener.onError(
                    SpeechInputError(
                        "无法启动离线语音识别。可以改用英文识别，或在系统语音设置中检查语音包。",
                        listOf(VoiceAction.USE_ENGLISH, VoiceAction.OPEN_VOICE_SETTINGS),
                    ),
                )
            }
        }
    }

    private fun offlineUnavailableError(language: String, englishLikelyMissing: Boolean): SpeechInputError =
        SpeechInputError(
            "系统没有${languageLabel(language)}离线语音包，网络识别也不可用。" +
                if (englishLikelyMissing) {
                    "可以改用英文识别，或在系统语音设置中检查语音包。"
                } else {
                    "请在系统语音设置中检查语言包。"
                },
            if (englishLikelyMissing) {
                listOf(VoiceAction.USE_ENGLISH, VoiceAction.OPEN_VOICE_SETTINGS)
            } else {
                listOf(VoiceAction.OPEN_VOICE_SETTINGS)
            },
        )

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun startPackDownload(): Boolean {
        if (downloader != null) return true
        val current = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull() ?: return false
        downloader = current
        val listener = object : ModelDownloadListener {
            override fun onProgress(percent: Int) = Unit
            override fun onSuccess() = releaseDownloader()
            override fun onScheduled() = releaseDownloader()
            override fun onError(error: Int) = releaseDownloader()
        }
        return try {
            current.triggerModelDownload(request(preferredLanguage(), onDevice = true), context.mainExecutor, listener)
            true
        } catch (_: RuntimeException) {
            releaseDownloader()
            false
        }
    }

    private fun request(language: String, onDevice: Boolean): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            if (onDevice) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }

    private fun preferredLanguage(): String = languageOverride ?: Locale.getDefault().toLanguageTag()

    private fun releaseRecognizer() {
        val previous = recognizer ?: return
        recognizer = null
        runCatching { previous.cancel() }
        runCatching { previous.destroy() }
    }

    private fun releaseDownloader() {
        val previous = downloader ?: return
        downloader = null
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

/**
 * Maps an on-device language failure to the next step the voice stage should offer.
 * Null means "let the caller fall back to the online recognizer or a generic error".
 */
internal fun languagePackGuidance(
    language: String,
    error: Int,
    networkAvailable: Boolean,
): SpeechInputError? = when (error) {
    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> SpeechInputError(
        "${languageLabel(language)}离线语音包还没下载，下载后即可离线识别。",
        listOf(VoiceAction.DOWNLOAD_LANGUAGE_PACK, VoiceAction.OPEN_VOICE_SETTINGS),
    )
    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
    SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> when {
        !isEnglishTag(language) -> SpeechInputError(
            "系统没有${languageLabel(language)}离线语音包。" +
                "可以改用英文识别，或在系统语音设置中检查语音包。",
            listOf(VoiceAction.USE_ENGLISH, VoiceAction.OPEN_VOICE_SETTINGS),
        )
        networkAvailable -> null
        else -> SpeechInputError(
            "当前没有可用的语音识别，网络也不可用。请在系统语音设置中检查语言包，或改用文字输入。",
            listOf(VoiceAction.OPEN_VOICE_SETTINGS),
        )
    }
    else -> null
}

internal fun isEnglishTag(tag: String): Boolean = primarySubtag(tag) == "en"

internal fun languageLabel(tag: String): String = when {
    isEnglishTag(tag) -> "英文"
    primarySubtag(tag) == "zh" -> "中文"
    else -> "当前语言"
}

private fun primarySubtag(tag: String): String =
    tag.trim().replace('_', '-').substringBefore('-').lowercase()

internal fun hasNetwork(context: Context): Boolean {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
    val network = manager.activeNetwork ?: return false
    val capabilities = manager.getNetworkCapabilities(network) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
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
    val actions = when (error) {
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
            if (source == SpeechSource.SYSTEM) {
                listOf(VoiceAction.USE_ENGLISH, VoiceAction.OPEN_VOICE_SETTINGS)
            } else {
                emptyList()
            }
        else -> emptyList()
    }
    return SpeechInputError(message, actions)
}
