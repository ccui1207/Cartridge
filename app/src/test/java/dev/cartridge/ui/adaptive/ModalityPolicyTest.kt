package dev.cartridge.ui.adaptive

import dev.cartridge.data.voice.UnboundRealtimeVoiceController
import dev.cartridge.data.voice.VoiceSessionState

import dev.cartridge.data.modality.DetectedModelProfile
import dev.cartridge.data.modality.ModelModality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModalityPolicyTest {
    @Test
    fun shellsHideVisionAndVoiceControlsUntilTheModalityAsksForThem() {
        val text = profile(ModelModality.TEXT)
        assertEquals(ChatShell.TEXT, chatShell(text.modality))
        assertEquals("TEXT", modalityBadge(text.modality))
        assertFalse(showsImageCapture(text))
        assertFalse(showsMmprojGuide(text))
        assertFalse(showsVoiceStage(text))
        assertTrue(showsTextComposer(text))

        val vision = profile(ModelModality.MULTIMODAL_VISION, requires = true)
        assertEquals(ChatShell.MULTIMODAL_VISION, chatShell(vision.modality))
        assertEquals("VISION", modalityBadge(vision.modality))
        assertFalse(showsImageCapture(vision))
        assertTrue(showsMmprojGuide(vision))
        assertFalse(showsVoiceStage(vision))

        val ready = profile(ModelModality.MULTIMODAL_VISION, has = true)
        assertTrue(showsImageCapture(ready))
        assertFalse(showsMmprojGuide(ready))

        val live = profile(ModelModality.REALTIME_VOICE)
        assertEquals(ChatShell.REALTIME_VOICE, chatShell(live.modality))
        assertEquals("LIVE", modalityBadge(live.modality))
        assertTrue(showsVoiceStage(live))
        assertFalse(showsImageCapture(live))
        assertFalse(showsTextComposer(live))
    }

    @Test
    fun unboundVoiceControllerDoesNotPretendToListen() {
        val controller = UnboundRealtimeVoiceController()
        controller.startListening()
        controller.interrupt()
        controller.stop()
        assertEquals(VoiceSessionState.READY, controller.session.value)
        assertFalse(controller.audioAttached)
    }

    private fun profile(
        modality: ModelModality,
        requires: Boolean = false,
        has: Boolean = false,
    ) = DetectedModelProfile(
        modality = modality,
        architecture = null,
        requiresCompanionMmproj = requires,
        hasCompanionMmproj = has,
        detectionSource = "TEST",
    )
}
