package dev.cartridge.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.data.CatalogRepository
import dev.cartridge.data.catalog.MirrorPreference
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.catalog.CapabilityHub
import dev.cartridge.ui.theme.cartridgeColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSheet(
    state: ChatUiState,
    onDismiss: () -> Unit,
    onPickModel: () -> Unit,
    onPickMmproj: () -> Unit,
    onImportCartridge: () -> Unit,
    onUnloadMmproj: () -> Unit,
    onStartRename: (String) -> Unit,
    onSaveSearch: (String, String, String) -> Unit,
    onSelectThreads: (Int) -> Unit,
    onSelectBackend: (InferenceBackend) -> Unit,
    onDownloadCatalog: (String) -> Unit,
    onCancelCatalog: (String) -> Unit,
    onMountCatalog: (String) -> Unit,
    onInstallCapability: (String) -> Unit,
    onActivateCapability: (String) -> Unit,
    onCancelCapabilityInstall: () -> Unit,
    onSelectMirror: (MirrorPreference) -> Unit,
    onResolveModelLink: (String) -> Unit,
    onDownloadResolvedModel: (String, Boolean) -> Unit,
    startOnCapabilities: Boolean = false,
) {
    val colors = cartridgeColors()
    var hub by rememberSaveable { mutableStateOf(if (startOnCapabilities) "capabilities" else null) }
    val title = when (hub) {
        "models" -> "推荐模型"
        "cartridges" -> "示例卡带"
        "capabilities" -> "能力中心"
        else -> "Settings"
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.canvas,
        contentColor = colors.ink,
        tonalElevation = 0.dp,
        scrimColor = Color.Black.copy(alpha = 0.32f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        contentWindowInsets = { WindowInsets.statusBars },
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .background(colors.muted.copy(alpha = 0.35f), RoundedCornerShape(2.dp)),
            )
        },
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hub != null) {
                    Text(
                        "返回",
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { hub = null }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        color = colors.muted,
                        fontSize = 14.sp,
                    )
                }
                Text(
                    title,
                    modifier = Modifier.weight(1f),
                    color = colors.ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Box(
                    Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭", tint = colors.muted, modifier = Modifier.size(18.dp))
                }
            }
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                if (hub == null) {
                    item {
                        MirrorPreferenceSettings(state.mirrorPreference, onSelectMirror)
                    }
                    item { BaseModelSettings(state, onPickModel, onSelectThreads, onSelectBackend) { hub = "capabilities" } }
                    item { VisionSettings(state, onPickMmproj, onUnloadMmproj) }
                    item { CartridgeSettings(state, onImportCartridge, onStartRename) { hub = "capabilities" } }
                    item { SearchSettings(state, onSaveSearch) }
                } else if (hub == "capabilities") {
                    item {
                        CapabilityHub(
                            state = state,
                            onInstall = onInstallCapability,
                            onActivate = onActivateCapability,
                            onCancel = onCancelCapabilityInstall,
                            onResolveLink = onResolveModelLink,
                            onDownloadModel = onDownloadResolvedModel,
                        )
                    }
                } else {
                    val entries = if (hub == "models") CatalogRepository.catalog.models else CatalogRepository.catalog.cartridges
                    items(entries.size, key = { entries[it].id }) { index ->
                        val entry = entries[index]
                        CatalogCard(
                            entry = entry,
                            state = state,
                            onDownload = { onDownloadCatalog(entry.id) },
                            onCancel = { onCancelCatalog(entry.id) },
                            onMount = { onMountCatalog(entry.id) },
                        )
                    }
                }
            }
        }
    }
}
