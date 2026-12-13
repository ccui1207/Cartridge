package dev.cartridge.data.voice

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SpeechLanguageTest {
    @get:Rule val language = dev.cartridge.ChineseLocaleRule()

    @Test
    fun englishInterfaceNamesTheRequestedRecognitionLanguage() {
        Locale.setDefault(Locale.US)
        assertEquals("Chinese", languageLabel("zh-Hans-CN"))
        assertEquals("English", languageLabel("en-US"))
        val guidance = languagePackGuidance(
            language = "zh-CN",
            error = android.speech.SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
            networkAvailable = false,
        )
        assertEquals("Download the speech pack for Chinese to use recognition offline.", guidance?.message)
        assertTrue(guidance!!.actions.contains(VoiceAction.DOWNLOAD_LANGUAGE_PACK))
        assertEquals("Speech recognition failed (999). Try again.", recognitionError(SpeechSource.SYSTEM, 999).message)
    }

    @Test
    fun unsupportedChineseAsksForEnglishInsteadOfADoomedNetworkAttempt() {
        val guidance = languagePackGuidance(
            language = "zh-Hans-CN",
            error = android.speech.SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            networkAvailable = true,
        )

        assertTrue(guidance != null)
        assertTrue(guidance!!.message.contains("中文"))
        assertTrue(guidance.actions.contains(VoiceAction.USE_ENGLISH))
        assertTrue(guidance.actions.contains(VoiceAction.OPEN_VOICE_SETTINGS))
    }

    @Test
    fun missingPackOffersADownload() {
        val guidance = languagePackGuidance(
            language = "zh-CN",
            error = android.speech.SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
            networkAvailable = false,
        )

        assertTrue(guidance != null)
        assertTrue(guidance!!.actions.contains(VoiceAction.DOWNLOAD_LANGUAGE_PACK))
    }

    @Test
    fun englishFallsBackToTheNetworkRecognizerOnlyWhenOnline() {
        assertNull(
            languagePackGuidance(
                language = "en-US",
                error = android.speech.SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                networkAvailable = true,
            ),
        )
        val offline = languagePackGuidance(
            language = "en-US",
            error = android.speech.SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            networkAvailable = false,
        )
        assertEquals(listOf(VoiceAction.OPEN_VOICE_SETTINGS), offline?.actions)
    }

    @Test
    fun unrelatedErrorsKeepTheGenericPath() {
        assertNull(
            languagePackGuidance(
                language = "zh-CN",
                error = android.speech.SpeechRecognizer.ERROR_NETWORK,
                networkAvailable = true,
            ),
        )
    }

    @Test
    fun languageLabelsAreHumanReadable() {
        assertEquals("中文", languageLabel("zh-Hans-CN"))
        assertEquals("英文", languageLabel("en-US"))
        assertEquals("当前语言", languageLabel("fr-FR"))
        assertTrue(isEnglishTag("en_US"))
        assertTrue(!isEnglishTag("zh-CN"))
    }
}
