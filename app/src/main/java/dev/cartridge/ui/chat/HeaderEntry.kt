package dev.cartridge.ui.chat

internal data class CartridgeBarState(
    val visible: Boolean,
    val label: String,
)

/** The cartridge strip exists only after a base is loaded. */
internal fun cartridgeBar(
    modelReady: Boolean,
    mountedName: String?,
    emptyLabel: String = "Cartridges",
): CartridgeBarState {
    if (!modelReady) return CartridgeBarState(visible = false, label = "")
    val name = mountedName?.trim().orEmpty()
    return if (name.isEmpty()) {
        CartridgeBarState(visible = true, label = emptyLabel)
    } else {
        CartridgeBarState(visible = true, label = name)
    }
}

internal fun modelCapsuleLabel(
    modelReady: Boolean,
    modelLabel: String,
    emptyLabel: String = "Models",
): String = if (!modelReady || modelLabel.isBlank()) emptyLabel else shortModelName(modelLabel)
