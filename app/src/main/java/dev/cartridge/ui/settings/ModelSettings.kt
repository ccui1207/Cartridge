package dev.cartridge.ui.settings

import dev.cartridge.localized
import androidx.compose.ui.res.stringResource
import dev.cartridge.R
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
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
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
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun InferenceEngineSettings(
    state: ChatUiState,
    controls: SettingsControlsState,
    onSelectThreads: (Int) -> Unit,
    onSelectBackend: (InferenceBackend) -> Unit,
) {
    val colors = cartridgeColors()
    SettingsSectionCard(stringResource(R.string.hub_engine)) {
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
            label = stringResource(R.string.hub_threads),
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
    !vulkanBuilt -> localized("当前安装包仅支持 CPU", "This build only supports CPU")
    !vulkanAvailable -> localized("当前设备没有可用的 Vulkan 后端", "Vulkan is unavailable on this device")
    backend == InferenceBackend.VULKAN && deviceName.isNotBlank() -> deviceName
    else -> null
}

@Composable
internal fun ModelTuningSettings(
    state: ChatUiState,
    tuning: ModelTuningActions,
) {
    val colors = cartridgeColors()
    SettingsSectionCard(stringResource(R.string.hub_model)) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.hub_template), color = colors.ink, fontSize = 14.sp)
            PromptTemplate.entries.chunked(4).forEach { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    row.forEach { template ->
                        TuningChip(
                            label = when (template) {
                                PromptTemplate.AUTO -> stringResource(R.string.hub_auto)
                                PromptTemplate.PLAIN -> stringResource(R.string.hub_plain)
                                else -> template.label
                            },
                            selected = state.promptTemplate == template,
                            modifier = Modifier.weight(1f),
                        ) { tuning.onTemplate(template) }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Text(
                stringResource(R.string.hub_auto_template),
                color = colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )

            Text(stringResource(R.string.hub_context), color = colors.ink, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ContextOptions.forEach { option ->
                    val selected = if (option.tokens == null) {
                        state.contextAuto
                    } else {
                        !state.contextAuto && state.contextTokens == option.tokens
                    }
                    TuningChip(
                        label = if (option.tokens == null) stringResource(R.string.hub_auto) else option.label,
                        selected = selected,
                        modifier = Modifier.weight(1f),
                    ) { tuning.onContext(option.tokens) }
                }
            }
            Text(
                if (state.contextAuto) stringResource(R.string.hub_auto_context) else stringResource(R.string.hub_ctx_tokens, state.contextTokens),
                color = colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )

            Text(stringResource(R.string.hub_sampling), color = colors.ink, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
            TuningSliderRow(
                label = stringResource(R.string.hub_temp),
                value = state.temperature,
                range = 0f..2f,
                steps = 19,
                format = { String.format(Locale.US, "%.2f", it) },
                onChange = { tuning.onTemperature(it) },
            )
            TuningSliderRow(
                label = "Top-P",
                value = state.topP,
                range = 0.05f..1f,
                steps = 18,
                format = { String.format(Locale.US, "%.2f", it) },
                onChange = { tuning.onTopP(it) },
            )
            TuningSliderRow(
                label = "Top-K",
                value = state.topK.toFloat(),
                range = 0f..100f,
                steps = 19,
                format = { if (it.roundToInt() <= 0) stringResource(R.string.hub_off) else it.roundToInt().toString() },
                onChange = { tuning.onTopK(it.roundToInt()) },
            )
            TuningSliderRow(
                label = stringResource(R.string.hub_max),
                value = state.maxTokens.toFloat(),
                range = 128f..1024f,
                steps = 13,
                format = { it.roundToInt().toString() },
                onChange = { tuning.onMaxTokens(it.roundToInt()) },
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.hub_recommended),
                    color = colors.muted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                )
                CompactAction(label = stringResource(R.string.hub_reset), enabled = true, onClick = tuning.onReset)
            }
        }
    }
}

private data class ContextOption(val label: String, val tokens: Int?)

private val ContextOptions = listOf(
    ContextOption("", null),
    ContextOption("2K", 2048),
    ContextOption("4K", 4096),
    ContextOption("8K", 8192),
)

@Composable
private fun TuningChip(
    label: String,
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
            label,
            color = if (selected) colors.onInverse else colors.ink,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TuningSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    format: @Composable (Float) -> String,
    onChange: (Float) -> Unit,
) {
    val colors = cartridgeColors()
    var local by remember(value) { mutableFloatStateOf(value) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            color = colors.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            modifier = Modifier.width(62.dp),
        )
        Slider(
            value = local,
            onValueChange = { local = it },
            onValueChangeFinished = { onChange(local) },
            valueRange = range,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = colors.ink,
                activeTrackColor = colors.ink,
                inactiveTrackColor = colors.hairline,
            ),
            modifier = Modifier.weight(1f),
        )
        Text(
            format(local),
            color = colors.ink,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.width(52.dp),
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
