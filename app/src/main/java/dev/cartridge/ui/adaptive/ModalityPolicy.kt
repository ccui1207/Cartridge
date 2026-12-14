package dev.cartridge.ui.adaptive

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import dev.cartridge.R
import dev.cartridge.cartridge.CartridgeManifest
import dev.cartridge.data.modality.DetectedModelProfile
import dev.cartridge.data.modality.ModelModality

/**
 * Built-in page registry. Match the base modality first, then a specialization inside it.
 * The first matching entry wins. Each modality ends with an unconditional default.
 */
enum class ChatShell(
    internal val modality: ModelModality,
    internal val badge: String? = null,
    @StringRes internal val prompt: Int? = R.string.ui_message,
    internal val historyLimit: Int = 6,
    internal val allowsSearch: Boolean = true,
    internal val matches: (DetectedModelProfile, CartridgeManifest?) -> Boolean = { _, _ -> true },
    internal val render: @Composable (PageContent) -> Unit,
) {
    REALTIME_VOICE(
        ModelModality.REALTIME_VOICE, badge = "LIVE", prompt = null, allowsSearch = false,
        render = { it.Voice() },
    ),
    MULTIMODAL_VISION(
        ModelModality.MULTIMODAL_VISION, badge = "VISION",
        render = { it.Vision() },
    ),
    CLASSIFICATION(
        ModelModality.TEXT, prompt = R.string.classify_prompt, historyLimit = 1, allowsSearch = false,
        matches = { _, card ->
            card?.interfaceType == "classification" && card.schemaVersion == 1 && card.labels.isNotEmpty()
        },
        render = { it.Classification() },
    ),
    MATH(
        ModelModality.TEXT, badge = "MATH", prompt = R.string.ui_ask_math,
        matches = { profile, card ->
            card?.interfaceType == "math" || (profile.mathSpecialist && card?.interfaceType != "chat")
        },
        render = { it.Math() },
    ),
    TEXT(ModelModality.TEXT, render = { it.Chat() }),
}

internal fun chatShell(profile: DetectedModelProfile, card: CartridgeManifest?): ChatShell =
    ChatShell.entries.first { it.modality == profile.modality && it.matches(profile, card) }

fun chatShell(modality: ModelModality): ChatShell = ChatShell.entries.last { it.modality == modality }

fun modalityBadge(modality: ModelModality): String = chatShell(modality).badge ?: "TEXT"

fun showsImageCapture(profile: DetectedModelProfile): Boolean =
    profile.modality == ModelModality.MULTIMODAL_VISION && profile.hasCompanionMmproj

fun showsMmprojGuide(profile: DetectedModelProfile): Boolean =
    profile.modality == ModelModality.MULTIMODAL_VISION &&
        profile.requiresCompanionMmproj && !profile.hasCompanionMmproj

fun showsVoiceStage(profile: DetectedModelProfile): Boolean =
    profile.modality == ModelModality.REALTIME_VOICE

fun showsTextComposer(profile: DetectedModelProfile): Boolean = chatShell(profile, null).prompt != null
