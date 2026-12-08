package dev.cartridge.ui.adaptive

import dev.cartridge.data.modality.DetectedModelProfile
import dev.cartridge.data.modality.ModelModality

enum class ChatShell {
    TEXT,
    MULTIMODAL_VISION,
    REALTIME_VOICE,
}

fun chatShell(modality: ModelModality): ChatShell = when (modality) {
    ModelModality.TEXT -> ChatShell.TEXT
    ModelModality.MULTIMODAL_VISION -> ChatShell.MULTIMODAL_VISION
    ModelModality.REALTIME_VOICE -> ChatShell.REALTIME_VOICE
}

fun modalityBadge(modality: ModelModality): String = when (modality) {
    ModelModality.TEXT -> "TEXT"
    ModelModality.MULTIMODAL_VISION -> "VISION"
    ModelModality.REALTIME_VOICE -> "LIVE"
}

/** Album / camera entry is shown only after a vision projection is bound. */
fun showsImageCapture(profile: DetectedModelProfile): Boolean =
    profile.modality == ModelModality.MULTIMODAL_VISION && profile.hasCompanionMmproj

fun showsMmprojGuide(profile: DetectedModelProfile): Boolean =
    profile.modality == ModelModality.MULTIMODAL_VISION &&
        profile.requiresCompanionMmproj &&
        !profile.hasCompanionMmproj

fun showsVoiceStage(profile: DetectedModelProfile): Boolean =
    profile.modality == ModelModality.REALTIME_VOICE

/** Text entry stays available on every shell, including the live stage. */
fun showsTextComposer(profile: DetectedModelProfile): Boolean = profile.modality == ModelModality.TEXT ||
    profile.modality == ModelModality.MULTIMODAL_VISION ||
    profile.modality == ModelModality.REALTIME_VOICE
