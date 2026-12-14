package dev.cartridge.ui.catalog

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.cartridge.data.catalog.MirrorPreference
import dev.cartridge.ui.ChatUiState

@Composable
internal fun ModelHubSheet(
    state: ChatUiState,
    onPickModel: () -> Unit,
    onPickMmproj: () -> Unit,
    onUnloadMmproj: () -> Unit,
    onSelectMirror: (MirrorPreference) -> Unit,
    onCancelCapabilityInstall: () -> Unit,
    onResolveModelLink: (String) -> Unit,
    onDownloadResolvedModel: (String, Boolean) -> Unit,
    onActivate: (String) -> Unit,
    onSwitchModel: (String) -> Unit = {},
    onRemoveModel: (String) -> Unit = {},
) {
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    ) {
        item {
            CapabilityHub(
                state = state,
                onCancel = onCancelCapabilityInstall,
                onResolveLink = onResolveModelLink,
                onDownloadModel = onDownloadResolvedModel,
                onSelectMirror = onSelectMirror,
                onPickModel = onPickModel,
                onPickMmproj = onPickMmproj,
                onUnloadMmproj = onUnloadMmproj,
                onActivate = onActivate,
                onSwitchModel = onSwitchModel,
                onRemoveModel = onRemoveModel,
            )
        }
    }
}
