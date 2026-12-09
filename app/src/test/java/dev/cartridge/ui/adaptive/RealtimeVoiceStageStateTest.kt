package dev.cartridge.ui.adaptive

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
        assertEquals("下载语音包", voiceActionLabel(VoiceAction.DOWNLOAD_LANGUAGE_PACK))
        assertEquals("改用英文识别", voiceActionLabel(VoiceAction.USE_ENGLISH))
        assertEquals("系统语音设置", voiceActionLabel(VoiceAction.OPEN_VOICE_SETTINGS))
        assertEquals("系统播报设置", voiceActionLabel(VoiceAction.OPEN_TTS_SETTINGS))
    }

    @Test
    fun sourceLabelStaysHonestAndCaptionsDoNotInventPartials() {
        assertEquals("未接入", voiceSourceLabel(null, audioAttached = false))
        assertEquals("", voiceSourceLabel(null, audioAttached = true))
        assertEquals("ON-DEVICE", voiceSourceLabel("ON-DEVICE", audioAttached = true))
        assertEquals("SYSTEM ASR", voiceSourceLabel("SYSTEM ASR", audioAttached = false))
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
