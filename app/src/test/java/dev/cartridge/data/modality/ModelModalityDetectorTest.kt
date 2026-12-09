package dev.cartridge.data.modality

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelModalityDetectorTest {
    @Test
    fun mathUsesTheTextEngineAndYieldsToVision() {
        val math = header("qwen2", "Qwen2.5-Math-7B")
        assertTrue(detectModelModality(math, null, false).mathSpecialist)
        assertFalse(detectModelModality(math, null, true).mathSpecialist)
        assertFalse(detectModelModality(header("qwen2", "Qwen2.5-Instruct"), null, false).mathSpecialist)
    }

    @Test
    fun textArchitectureStaysText() {
        val profile = detectModelModality(header("qwen2", "Qwen2.5-3B-Instruct"), null, false)
        assertEquals(ModelModality.TEXT, profile.modality)
        assertEquals("qwen2", profile.architecture)
        assertFalse(profile.requiresCompanionMmproj)
        assertEquals(SOURCE_GGUF, profile.detectionSource)
    }

    @Test
    fun visionHeaderNeedsMmprojUntilOneIsBound() {
        val missing = detectModelModality(header("qwen2vl", "Qwen2.5-VL-3B"), null, false)
        assertEquals(ModelModality.MULTIMODAL_VISION, missing.modality)
        assertTrue(missing.requiresCompanionMmproj)
        assertFalse(missing.hasCompanionMmproj)
        assertEquals(SOURCE_GGUF, missing.detectionSource)

        val bound = detectModelModality(
            header("qwen2", "Qwen2.5-VL", vision = true),
            null,
            hasCompanionMmproj = true,
        )
        assertEquals(ModelModality.MULTIMODAL_VISION, bound.modality)
        assertFalse(bound.requiresCompanionMmproj)
        assertTrue(bound.hasCompanionMmproj)
    }

    @Test
    fun companionBindingPromotesATextHeader() {
        val profile = detectModelModality(header("qwen2", "local-import"), null, hasCompanionMmproj = true)
        assertEquals(ModelModality.MULTIMODAL_VISION, profile.modality)
        assertEquals(SOURCE_COMPANION, profile.detectionSource)
        assertFalse(profile.requiresCompanionMmproj)
    }

    @Test
    fun catalogDeclaresVisionWhenTheHeaderIsMissing() {
        val profile = detectModelModality(null, ModelModality.MULTIMODAL_VISION, false)
        assertEquals(ModelModality.MULTIMODAL_VISION, profile.modality)
        assertTrue(profile.requiresCompanionMmproj)
        assertEquals(SOURCE_CATALOG, profile.detectionSource)
    }

    @Test
    fun omniAndAudioFlagsBecomeRealtimeVoice() {
        val named = detectModelModality(header("qwen2", "Qwen2.5-Omni"), ModelModality.TEXT, false)
        assertEquals(ModelModality.REALTIME_VOICE, named.modality)
        assertEquals(SOURCE_GGUF, named.detectionSource)
        assertFalse(named.requiresCompanionMmproj)

        val flagged = detectModelModality(header("qwen2", "MiniCPM-o", audio = true), null, false)
        assertEquals(ModelModality.REALTIME_VOICE, flagged.modality)

        val llava = detectModelModality(header("llava", "LLaVA"), null, false)
        assertEquals(ModelModality.MULTIMODAL_VISION, llava.modality)
    }

    @Test
    fun audioProjectorMetadataBecomesRealtimeVoice() {
        val profile = detectModelModality(
            header("qwen2", "some-text-model"),
            null,
            hasCompanionMmproj = true,
            companionProjector = ProjectorKind.AUDIO,
        )
        assertEquals(ModelModality.REALTIME_VOICE, profile.modality)
        assertEquals(SOURCE_COMPANION, profile.detectionSource)
        assertFalse(profile.requiresCompanionMmproj)
    }

    @Test
    fun visionProjectorMetadataPromotesATextHeader() {
        val profile = detectModelModality(
            header("qwen2", "text-model"),
            null,
            hasCompanionMmproj = true,
            companionProjector = ProjectorKind.VISION,
        )
        assertEquals(ModelModality.MULTIMODAL_VISION, profile.modality)
        assertEquals(SOURCE_COMPANION, profile.detectionSource)
    }

    @Test
    fun aNameMentioningAudioAloneStaysText() {
        val profile = detectModelModality(header("qwen2", "my-audio-notes"), null, false)
        assertEquals(ModelModality.TEXT, profile.modality)
    }

    @Test
    fun classifyProjectorReadsFlagsThenTheProjectorType() {
        assertEquals(ProjectorKind.AUDIO, classifyProjector(GgufHeader(valid = true, hasAudioEncoder = true)))
        assertEquals(ProjectorKind.VISION, classifyProjector(GgufHeader(valid = true, hasVisionEncoder = true)))
        assertEquals(
            ProjectorKind.AUDIO,
            classifyProjector(GgufHeader(valid = true, projectorType = "qwen2audio")),
        )
        assertEquals(
            ProjectorKind.VISION,
            classifyProjector(GgufHeader(valid = true, projectorType = "qwen25vl")),
        )
        assertEquals(ProjectorKind.UNKNOWN, classifyProjector(null))
        assertEquals(ProjectorKind.UNKNOWN, classifyProjector(GgufHeader(valid = true)))
    }

    @Test
    fun invalidHeaderFallsBackToText() {
        val profile = detectModelModality(GgufHeader(valid = false), null, false)
        assertEquals(ModelModality.TEXT, profile.modality)
        assertFalse(profile.requiresCompanionMmproj)
    }

    private fun header(
        architecture: String,
        name: String,
        vision: Boolean? = null,
        audio: Boolean? = null,
    ) = GgufHeader(
        valid = true,
        architecture = architecture,
        name = name,
        hasVisionEncoder = vision,
        hasAudioEncoder = audio,
    )
}
