package dev.cartridge.ui.chat

internal data class CartridgeBarState(
    val visible: Boolean,
    val label: String,
)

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
