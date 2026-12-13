package dev.cartridge.ui.adaptive

import dev.cartridge.R
import dev.cartridge.data.voice.SpeechSource
import dev.cartridge.data.voice.VoiceAction
import dev.cartridge.data.voice.VoiceSessionState
import dev.cartridge.ui.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RealtimeVoiceStageStateTest {
    @Test
    fun leftButtonMapsTheFourSessions() {
        assertEquals(VoicePrimaryAction.START, voicePrimaryAction(VoiceSessionState.READY))
        assertEquals(VoicePrimaryAction.STOP, voicePrimaryAction(VoiceSessionState.LISTENING))
        assertEquals(VoicePrimaryAction.INTERRUPT, voicePrimaryAction(VoiceSessionState.THINKING))
        assertEquals(VoicePrimaryAction.INTERRUPT, voicePrimaryAction(VoiceSessionState.SPEAKING))
    }

    @Test
    fun guidanceOutranksOpenCaptions() {
        assertEquals(VoiceStageFocus.GUIDANCE, voiceStageFocus(captionsOpen = true, guidanceVisible = true))
        assertEquals(VoiceStageFocus.CAPTIONS, voiceStageFocus(captionsOpen = true, guidanceVisible = false))
        assertEquals(VoiceStageFocus.STAGE, voiceStageFocus(captionsOpen = false, guidanceVisible = false))
        assertTrue(voiceGuidanceVisible(audioAttached = false, actions = emptyList()))
        assertTrue(
            voiceGuidanceVisible(
                audioAttached = true,
                actions = listOf(VoiceAction.OPEN_VOICE_SETTINGS),
            ),
        )
        assertTrue(!voiceGuidanceVisible(audioAttached = true, actions = emptyList()))
    }

    @Test
    fun everyGuidanceActionHasALabel() {
        assertEquals(R.string.ui_voice_download, voiceActionLabel(VoiceAction.DOWNLOAD_LANGUAGE_PACK))
        assertEquals(R.string.ui_voice_english, voiceActionLabel(VoiceAction.USE_ENGLISH))
        assertEquals(R.string.ui_voice_input_settings, voiceActionLabel(VoiceAction.OPEN_VOICE_SETTINGS))
        assertEquals(R.string.ui_voice_tts_settings, voiceActionLabel(VoiceAction.OPEN_TTS_SETTINGS))
    }

    @Test
    fun sourceLabelStaysHonestAndCaptionsDoNotInventPartials() {
        assertEquals(R.string.ui_voice_unavailable, voiceSourceLabel(null, audioAttached = false))
        assertEquals(null, voiceSourceLabel(null, audioAttached = true))
        assertEquals(R.string.ui_voice_local, voiceSourceLabel(SpeechSource.ON_DEVICE, audioAttached = true))
        assertEquals(R.string.ui_voice_system, voiceSourceLabel(SpeechSource.SYSTEM, audioAttached = false))
        val lines = voiceCaptionLines(
            listOf(ChatMessage("user", "你好"), ChatMessage("assistant", "在")),
            partial = "   ",
        )
        assertEquals(listOf("你好", "在"), lines.map { it.text })
        val withPartial = voiceCaptionLines(
            listOf(ChatMessage("user", "你好")),
            partial = "下一段",
        )
        assertEquals(listOf("你好", "下一段"), withPartial.map { it.text })
        assertTrue(withPartial.last().user)
        assertEquals(emptyList<String>(), fadedVoiceLines("", "", ""))
        assertEquals(listOf("在听", "在说"), fadedVoiceLines("在听", "旧稿", "在说"))
    }
}
