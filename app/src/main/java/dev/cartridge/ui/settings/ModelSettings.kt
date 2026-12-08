package dev.cartridge.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.data.download.CapabilityInstallProgress
import dev.cartridge.data.download.DownloadStatus
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.engine.ThreadChoices
import dev.cartridge.engine.snapThreadCount
import dev.cartridge.engine.vulkanOptionEnabled
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.theme.cartridgeColors

@Composable
internal fun InferenceEngineSettings(
    state: ChatUiState,
    controls: SettingsControlsState,
    onSelectThreads: (Int) -> Unit,
    onSelectBackend: (InferenceBackend) -> Unit,
) {
    val colors = cartridgeColors()
    SettingsSectionCard("INFERENCE ENGINE") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                "BACKEND",
                color = colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                letterSpacing = 0.8.sp,
            )
            CartridgeSegmentedControl(
                options = listOf(
                    "CPU" to InferenceBackend.CPU,
                    "Vulkan Beta" to InferenceBackend.VULKAN,
                ),
                selected = state.backend,
                enabled = { backend ->
                    when (backend) {
                        InferenceBackend.CPU -> controls.backendEnabled
                        InferenceBackend.VULKAN -> controls.vulkanSegmentEnabled
                    }
                },
                onSelect = { backend ->
                    if (!controls.backendEnabled) return@CartridgeSegmentedControl
                    if (backend == InferenceBackend.VULKAN && !controls.vulkanSegmentEnabled) return@CartridgeSegmentedControl
                    onSelectBackend(backend)
                },
                modifier = Modifier.padding(top = 8.dp),
            )
            controls.lockCaption?.let { caption ->
                Text(
                    caption,
                    modifier = Modifier.padding(top = 8.dp),
                    color = colors.muted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
            }
            val footnote = inferenceFootnote(
                vulkanAvailable = vulkanOptionEnabled(state.vulkanBuilt, state.vulkanAvailable),
                backend = state.backend,
                deviceName = state.vulkanDeviceName,
            )
            if (footnote != null) {
                Text(
                    footnote,
                    modifier = Modifier.padding(top = 8.dp),
                    color = colors.muted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        HairlineDivider()
        HardwareSliderRow(
            label = "线程",
            value = snapThreadCount(state.nThreads),
            choices = ThreadChoices,
            enabled = controls.threadsEnabled,
            onSelect = { count ->
                if (!controls.threadsEnabled) return@HardwareSliderRow
                onSelectThreads(count)
            },
        )
    }
}

internal fun inferenceFootnote(
    vulkanAvailable: Boolean,
    backend: InferenceBackend,
    deviceName: String,
): String? = when {
    !vulkanAvailable -> "当前构建仅支持 CPU"
    backend == InferenceBackend.VULKAN && deviceName.isNotBlank() -> deviceName
    else -> null
}

@Composable
internal fun AssistantSettings(
    state: ChatUiState,
    controls: SettingsControlsState,
    onSaveSearch: (String, String, String) -> Unit,
    onToggleSearch: () -> Boolean,
) {
    SettingsSectionCard("ASSISTANT") {
        SearchSettings(
            state = state,
            webSearchOn = controls.webSearch,
            onSaveSearch = onSaveSearch,
            onToggleSearch = onToggleSearch,
        )
    }
}

internal fun modelDownloadRunning(
    downloads: Map<String, DownloadStatus>,
    capabilityInstall: CapabilityInstallProgress?,
): Boolean {
    if (capabilityInstall != null) return true
    return downloads.values.any { it is DownloadStatus.Downloading || it is DownloadStatus.Verifying }
}
