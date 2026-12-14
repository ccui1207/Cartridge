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
    fun baseEncoderFlagsWinOverConflictingProjectorAndCatalog() {
        val profile = detectModelModality(
            header("qwen2", "Qwen2.5-Omni", vision = true),
            ModelModality.REALTIME_VOICE, true, ProjectorKind.AUDIO,
        )
        assertEquals(ModelModality.MULTIMODAL_VISION, profile.modality)
        assertEquals(SOURCE_GGUF, profile.detectionSource)
        assertFalse(profile.requiresCompanionMmproj)
    }

    @Test
    fun projectorTypeOnlyOverridesArchitectureWhenBound() {
        val base = header("qwen2audio", "Qwen2.5-Math")
        val bound = detectModelModality(base, null, true, ProjectorKind.VISION)
        assertEquals(ModelModality.MULTIMODAL_VISION, bound.modality)
        assertEquals(SOURCE_COMPANION, bound.detectionSource)

        val unbound = detectModelModality(base, null, false, ProjectorKind.VISION)
        assertEquals(ModelModality.REALTIME_VOICE, unbound.modality)
        assertEquals(SOURCE_GGUF, unbound.detectionSource)
        assertFalse(unbound.mathSpecialist)
    }

    @Test
    fun architectureOverridesConflictingCatalogAndName() {
        val profile = detectModelModality(header("qwen3vlmoe", "Qwen3-Omni"), ModelModality.REALTIME_VOICE, false)
        assertEquals(ModelModality.MULTIMODAL_VISION, profile.modality)
        assertEquals(SOURCE_GGUF, profile.detectionSource)
        assertTrue(profile.requiresCompanionMmproj)
    }

    @Test
    fun catalogOverridesNameAndUntypedCompanion() {
        val kind = classifyProjector(GgufHeader(valid = true, projectorType = "unrecognized"))
        assertEquals(ProjectorKind.UNKNOWN, kind)
        val voice = detectModelModality(header("qwen2", "Qwen2.5-VL"), ModelModality.REALTIME_VOICE, true, kind)
        assertEquals(ModelModality.REALTIME_VOICE, voice.modality)
        assertEquals(SOURCE_CATALOG, voice.detectionSource)

        val vision = detectModelModality(
            header("lfm2", "LFM2.5 Audio 1.5B"), ModelModality.MULTIMODAL_VISION, true, kind,
        )
        assertEquals(ModelModality.MULTIMODAL_VISION, vision.modality)
        assertEquals(SOURCE_CATALOG, vision.detectionSource)
    }

    @Test
    fun familyNamesNeedDistinctiveTokens() {
        for (name in listOf("Omnibus", "Omni-Notes", "MiniCPM-Official", "MiniCPM-OCR", "revision")) {
            assertEquals(name, ModelModality.TEXT, detectModelModality(header("gemma3", name), null, false).modality)
        }
        val audio = detectModelModality(header("lfm2", "LFM2.5 Audio 1.5B"), null, false)
        assertEquals(ModelModality.REALTIME_VOICE, audio.modality)
        assertEquals(SOURCE_GGUF, audio.detectionSource)
    }

    @Test
    fun invalidMetadataAndUnboundProjectorCannotPromoteText() {
        val invalid = header("qwen2vl", "DeepSeekMath", audio = true).copy(valid = false)
        val profile = detectModelModality(invalid, ModelModality.TEXT, false, ProjectorKind.AUDIO)
        assertEquals(ModelModality.TEXT, profile.modality)
        assertEquals(SOURCE_CATALOG, profile.detectionSource)
        assertFalse(profile.mathSpecialist)
        assertEquals(ProjectorKind.UNKNOWN, classifyProjector(invalid))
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
