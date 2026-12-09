package dev.cartridge.ui.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.data.catalog.CapabilityCatalog
import dev.cartridge.data.catalog.CapabilityInstallStatus
import dev.cartridge.data.catalog.MirrorPreference
import dev.cartridge.data.formatBytes
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.LibraryModel
import dev.cartridge.ui.settings.CartridgeSegmentedControl
import dev.cartridge.ui.settings.CompactAction
import dev.cartridge.ui.settings.modelDownloadRunning
import dev.cartridge.ui.theme.CardShape
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.MonoMeta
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
    onSwitchModel: (String) -> Unit = {},
    onRemoveModel: (String) -> Unit = {},
) {
    val memory = deviceMemory ?: rememberDeviceMemory()
    val enabled = !state.busy && !state.generating
    val loadedHashes = state.library.mapTo(HashSet()) { it.sha256.lowercase() }
    Column(Modifier.fillMaxWidth()) {
        CurrentModelCard(state, memory)
        HubNotice(state)
        if (state.library.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            LibrarySection(
                models = state.library,
                activeSha256 = state.modelSha256,
                enabled = enabled,
                onSwitch = onSwitchModel,
                onRemove = onRemoveModel,
            )
            Spacer(Modifier.height(12.dp))
        } else {
            Spacer(Modifier.height(12.dp))
        }
        for (model in CapabilityCatalog.capabilities) {
            val installed = state.capabilityPlans[model.id]?.status == CapabilityInstallStatus.INSTALLED
            val baseHash = CapabilityCatalog.artifact(model.baseArtifactId)?.sha256?.lowercase()
            // Loaded bases are already listed above, so this row only offers a downloaded
            // capability whose base is not mapped yet.
            if (installed && model.id != state.capabilityId && baseHash != null && baseHash !in loadedHashes) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = enabled) { onActivate(model.id) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        model.title,
                        Modifier.weight(1f),
                        color = cartridgeColors().ink,
                        fontSize = 14.sp,
                    )
                    CompactAction("加载", enabled = enabled, onClick = { onActivate(model.id) })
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
private fun HubNotice(state: ChatUiState) {
    val colors = cartridgeColors()
    val lines = buildList {
        state.status.takeIf { it.isNotEmpty() && state.busy }?.let { add(colors.muted to it) }
        state.hint.takeIf { it.isNotEmpty() }?.let { add(colors.muted to it) }
        state.error.takeIf { it.isNotEmpty() }?.let { add(colors.danger to it) }
    }
    if (lines.isEmpty()) return
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        lines.forEach { (color, line) ->
            Text(line, color = color, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun LibrarySection(
    models: List<LibraryModel>,
    activeSha256: String,
    enabled: Boolean,
    onSwitch: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    val colors = cartridgeColors()
    var pendingRemoval by remember { mutableStateOf<LibraryModel?>(null) }
    val total = models.sumOf { it.bytes }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .border(Hairline, colors.hairline, CardShape)
            .background(colors.surface),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "已加载模型",
                modifier = Modifier.weight(1f),
                color = colors.ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (total > 0L) Text(formatBytes(total), color = colors.muted, style = MonoMeta)
        }
        models.forEach { model ->
            Box(Modifier.fillMaxWidth().height(Hairline).background(colors.hairline))
            LibraryRow(
                model = model,
                active = model.sha256.equals(activeSha256, ignoreCase = true),
                enabled = enabled,
                onSwitch = { onSwitch(model.sha256) },
                onRemove = { pendingRemoval = model },
            )
        }
    }
    val target = pendingRemoval
    if (target != null) {
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            containerColor = colors.surface,
            titleContentColor = colors.ink,
            textContentColor = colors.ink,
            tonalElevation = 0.dp,
            title = { Text("移除模型？", fontWeight = FontWeight.SemiBold, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(target.label, color = colors.ink, fontSize = 14.sp)
                    Text(
                        "${formatBytes(target.bytes)} · SHA-256 ${target.sha256.take(8)}",
                        color = colors.muted,
                        style = MonoMeta,
                    )
                    Text("本地文件会被删除，再次使用需要重新导入或下载。", color = colors.muted, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRemoval = null
                        onRemove(target.sha256)
                    },
                ) {
                    Text("移除", color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoval = null }) {
                    Text("取消", color = colors.ink)
                }
            },
        )
    }
}

@Composable
private fun LibraryRow(
    model: LibraryModel,
    active: Boolean,
    enabled: Boolean,
    onSwitch: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = cartridgeColors()
    val switchable = enabled && !active && model.available
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = switchable, onClick = onSwitch)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                model.label,
                color = if (model.available) colors.ink else colors.muted,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = buildList {
                if (model.bytes > 0L) add(formatBytes(model.bytes))
                if (model.sha256.isNotBlank()) add("SHA-256 ${model.sha256.take(8)}")
            }.joinToString(" · ")
            if (meta.isNotBlank()) Text(meta, color = colors.muted, style = MonoMeta)
        }
        when {
            active -> Text("使用中", color = colors.muted, style = MonoMeta)
            else -> {
                if (model.available) {
                    CompactAction("切换", enabled = switchable, onClick = onSwitch)
                } else {
                    Text("文件缺失", color = colors.danger, style = MonoMeta)
                }
                CompactAction("移除", enabled = enabled, onClick = onRemove, tint = colors.danger)
            }
        }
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
