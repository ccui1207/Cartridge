package dev.cartridge.ui.chat

import dev.cartridge.data.catalog.Capability
import dev.cartridge.data.catalog.CapabilityInstallStatus
import dev.cartridge.data.catalog.DependencyPlan
import dev.cartridge.data.modality.ModelModality

internal enum class MicRoute {
    ENTER_STAGE,
    IMPORT_VOICE_MODEL,
}

internal data class CartridgeBarState(
    val visible: Boolean,
    val label: String,
)

/** A loaded realtime model opens the stage. Otherwise the mic imports a voice model. */
internal fun micRoute(modelReady: Boolean, modality: ModelModality): MicRoute =
    if (modelReady && modality == ModelModality.REALTIME_VOICE) {
        MicRoute.ENTER_STAGE
    } else {
        MicRoute.IMPORT_VOICE_MODEL
    }

/** The cartridge strip exists only after a base is loaded. */
internal fun cartridgeBar(modelReady: Boolean, mountedName: String?): CartridgeBarState {
    if (!modelReady) return CartridgeBarState(visible = false, label = "")
    val name = mountedName?.trim().orEmpty()
    return if (name.isEmpty()) {
        CartridgeBarState(visible = true, label = "+ 加载卡带")
    } else {
        CartridgeBarState(visible = true, label = "CARTRIDGE · $name")
    }
}

internal fun modelCapsuleLabel(modelReady: Boolean, modelLabel: String): String =
    if (!modelReady || modelLabel.isBlank()) "导入模型" else shortModelName(modelLabel)

/** Installed realtime capabilities, in catalog order. */
internal fun installedVoiceModels(
    capabilities: List<Capability>,
    plans: Map<String, DependencyPlan>,
): List<Capability> = capabilities.filter { capability ->
    capability.modality == ModelModality.REALTIME_VOICE &&
        plans[capability.id]?.status == CapabilityInstallStatus.INSTALLED
}
