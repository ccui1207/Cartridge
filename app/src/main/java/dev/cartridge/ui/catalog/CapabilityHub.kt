package dev.cartridge.ui.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.data.catalog.MirrorPreference
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.settings.CartridgeSegmentedControl
import dev.cartridge.ui.settings.CompactAction
import dev.cartridge.ui.settings.modelDownloadRunning
import dev.cartridge.ui.theme.CardShape
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.cartridgeColors

@Composable
internal fun CapabilityHub(
    state: ChatUiState,
    onCancel: () -> Unit,
    onResolveLink: (String) -> Unit,
    onDownloadModel: (String, Boolean) -> Unit,
    onSelectMirror: (MirrorPreference) -> Unit = {},
    onPickModel: () -> Unit = {},
    onPickMmproj: () -> Unit = {},
    onUnloadMmproj: () -> Unit = {},
    deviceMemory: DeviceMemorySnapshot? = null,
    onActivate: (String) -> Unit = {},
) {
    val memory = deviceMemory ?: rememberDeviceMemory()
    Column(Modifier.fillMaxWidth()) {
        CurrentModelCard(state, memory)
        Spacer(Modifier.height(12.dp))
        for (model in dev.cartridge.data.catalog.CapabilityCatalog.capabilities) {
            val installed = state.capabilityPlans[model.id]?.status == dev.cartridge.data.catalog.CapabilityInstallStatus.INSTALLED
            if (installed && model.id != state.capabilityId) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(model.title, Modifier.weight(1f), color = cartridgeColors().ink)
                    CompactAction("加载", enabled = !state.busy && !state.generating, onClick = { onActivate(model.id) })
                }
            }
        }
        HubAcquireRow(state, onSelectMirror, onPickModel, onPickMmproj, onUnloadMmproj)
        Spacer(Modifier.height(12.dp))
        RemoteModelImport(
            state = state,
            onResolve = onResolveLink,
            onDownload = onDownloadModel,
            onCancel = onCancel,
            initiallyExpanded = false,
        )
    }
}

@Composable
private fun HubAcquireRow(
    state: ChatUiState,
    onSelectMirror: (MirrorPreference) -> Unit,
    onPickModel: () -> Unit,
    onPickMmproj: () -> Unit,
    onUnloadMmproj: () -> Unit,
) {
    val colors = cartridgeColors()
    val transferring = modelDownloadRunning(state.downloads, state.capabilityInstall)
    val canWrite = !state.busy && !transferring
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .border(Hairline, colors.hairline, CardShape)
            .background(colors.surface)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CartridgeSegmentedControl(
            options = listOf(
                "自动" to MirrorPreference.AUTO,
                "魔搭" to MirrorPreference.MODELSCOPE_FIRST,
                "HF" to MirrorPreference.HUGGINGFACE_FIRST,
            ),
            selected = state.mirrorPreference,
            onSelect = onSelectMirror,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("导入本地 .gguf", modifier = Modifier.weight(1f), color = colors.ink, fontSize = 14.sp)
            CompactAction("选择", enabled = canWrite, onClick = onPickModel)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (state.mmprojReady) state.mmprojLabel.ifBlank { "mmproj.gguf" } else "视觉投影",
                modifier = Modifier.weight(1f),
                color = if (state.mmprojReady) colors.ink else colors.muted,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.mmprojReady) {
                CompactAction("卸载", enabled = !state.busy, onClick = onUnloadMmproj, tint = colors.danger)
            }
            CompactAction("选择", enabled = state.modelReady && canWrite, onClick = onPickMmproj)
        }
    }
}

@Composable
private fun rememberDeviceMemory(): DeviceMemorySnapshot {
    val context = LocalContext.current
    return remember { readDeviceMemory(context) }
}

internal fun formatMegabytesPerSecond(bytesPerSecond: Long): String? {
    if (bytesPerSecond <= 0L) return null
    return String.format(java.util.Locale.US, "%.1f MB/s", bytesPerSecond / 1_048_576.0)
}

