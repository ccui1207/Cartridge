package dev.cartridge.ui.settings

import dev.cartridge.context.PromptTemplate

/** Callbacks for the per-model compatibility controls in Settings. */
data class ModelTuningActions(
    val onTemplate: (PromptTemplate) -> Unit,
    val onContext: (Int?) -> Unit,
    val onTemperature: (Float) -> Unit,
    val onTopP: (Float) -> Unit,
    val onTopK: (Int) -> Unit,
    val onMaxTokens: (Int) -> Unit,
    val onReset: () -> Unit,
)
