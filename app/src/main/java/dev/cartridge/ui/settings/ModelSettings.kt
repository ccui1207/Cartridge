package dev.cartridge.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.context.PromptTemplate
import dev.cartridge.data.download.CapabilityInstallProgress
import dev.cartridge.data.download.DownloadStatus
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.engine.ThreadChoices
import dev.cartridge.engine.snapThreadCount
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.theme.CardShape
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.cartridgeColors

@Composable
internal fun InferenceEngineSettings(
    state: ChatUiState,
    controls: SettingsControlsState,
    onSelectThreads: (Int) -> Unit,
    onSelectBackend: (InferenceBackend) -> Unit,
) {
    val colors = cartridgeColors()
    SettingsSectionCard("推理引擎") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            CartridgeSegmentedControl(
                options = listOf(
                    "CPU" to InferenceBackend.CPU,
                    "GPU · Vulkan" to InferenceBackend.VULKAN,
                ),
                selected = state.backend,
                enabled = { backend ->
                    when (backend) {
                        InferenceBackend.CPU -> controls.backendEnabled
                        InferenceBackend.VULKAN -> controls.vulkanSegmentEnabled
                    }
                },
                onSelect = onSelectBackend,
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
                vulkanBuilt = state.vulkanBuilt,
                vulkanAvailable = state.vulkanAvailable,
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
    vulkanBuilt: Boolean,
    vulkanAvailable: Boolean,
    backend: InferenceBackend,
    deviceName: String,
): String? = when {
    !vulkanBuilt -> "当前安装包仅支持 CPU"
    !vulkanAvailable -> "当前设备没有可用的 Vulkan 后端"
    backend == InferenceBackend.VULKAN && deviceName.isNotBlank() -> deviceName
    else -> null
}

@Composable
internal fun ModelTuningSettings(
    state: ChatUiState,
    onSelectTemplate: (PromptTemplate) -> Unit,
) {
    val colors = cartridgeColors()
    SettingsSectionCard("模型适配") {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("对话模板", color = colors.ink, fontSize = 14.sp)
            PromptTemplate.entries.chunked(4).forEach { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    row.forEach { template ->
                        PromptTemplateChip(
                            template = template,
                            selected = state.promptTemplate == template,
                            modifier = Modifier.weight(1f),
                            onClick = { onSelectTemplate(template) },
                        )
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Text(
                "自动：优先使用模型自带模板，无法渲染时按架构选择",
                color = colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun PromptTemplateChip(
    template: PromptTemplate,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = cartridgeColors()
    Box(
        modifier = modifier
            .clip(CardShape)
            .border(Hairline, if (selected) colors.ink else colors.hairline, CardShape)
            .background(if (selected) colors.inverse else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            template.label,
            color = if (selected) colors.onInverse else colors.ink,
            fontSize = 12.sp,
            maxLines = 1,
        )
    }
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
