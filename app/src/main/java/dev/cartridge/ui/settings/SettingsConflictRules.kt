package dev.cartridge.ui.settings

import dev.cartridge.localized
import dev.cartridge.data.catalog.MirrorPreference

internal data class SettingsControlsState(
    val backendEnabled: Boolean,
    val threadsEnabled: Boolean,
    val vulkanSegmentEnabled: Boolean,
    val lockCaption: String?,
    val webSearch: Boolean,
    val mirror: MirrorPreference,
)

/**
 * Backend and thread controls lock together while a reply is generating or a base reload is in
 * progress. The Vulkan segment also stays disabled when that backend is unavailable. Web search
 * and the asset-mirror preference pass through unchanged.
 */
internal fun resolveSettingsControlsState(
    isGenerating: Boolean,
    isReloading: Boolean,
    vulkanAvailable: Boolean,
    webSearch: Boolean,
    mirror: MirrorPreference,
): SettingsControlsState {
    val locked = isGenerating || isReloading
    return SettingsControlsState(
        backendEnabled = !locked,
        threadsEnabled = !locked,
        vulkanSegmentEnabled = vulkanAvailable && !locked,
        lockCaption = if (locked) localized("生成或切换完成后可调整", "Wait for generation or switching to finish") else null,
        webSearch = webSearch,
        mirror = mirror,
    )
}
