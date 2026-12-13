package dev.cartridge.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.R
import dev.cartridge.cartridge.InstalledCartridge
import dev.cartridge.cartridge.BundledCartridges
import dev.cartridge.cartridge.displayName
import dev.cartridge.ui.theme.CardShape
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.ModalScrim
import dev.cartridge.ui.theme.cartridgeColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CartridgePickerSheet(
    cartridges: List<InstalledCartridge>,
    names: Map<String, String>,
    mountedId: String?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onMount: (String) -> Unit,
    onEject: () -> Unit,
    onDelete: (String) -> Unit,
    onImport: () -> Unit,
    onRename: (String) -> Unit,
    modelSha: String = "",
) {
    val colors = cartridgeColors()
    val bundled = BundledCartridges.available(modelSha, cartridges.map { it.manifest.id })
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.canvas,
        contentColor = colors.ink,
        tonalElevation = 0.dp,
        scrimColor = ModalScrim,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .background(colors.muted.copy(alpha = 0.35f), RoundedCornerShape(2.dp)),
            )
        },
    ) {
        Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.ui_cartridges),
                    modifier = Modifier.weight(1f),
                    color = colors.ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.ui_close), tint = colors.muted, modifier = Modifier.size(18.dp))
                }
            }
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (mountedId != null) {
                    item { PickerAction(stringResource(R.string.ui_eject), enabled = !busy, onClick = onEject) }
                }
                if (bundled.isNotEmpty()) {
                    item {
                        Text(stringResource(R.string.bundled_note), color = colors.muted, fontSize = 13.sp)
                    }
                    items(bundled, key = { it }) { id ->
                        PickerAction(
                            stringResource(if (id == "issue-triage") R.string.bundled_issue else R.string.bundled_sentiment),
                            enabled = !busy,
                            onClick = { onMount(id) },
                        )
                    }
                }
                items(cartridges, key = { it.manifest.id }) { cartridge ->
                    val id = cartridge.manifest.id
                    val mounted = id == mountedId
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(CardShape)
                            .border(Hairline, if (mounted) colors.ink else colors.hairline, CardShape)
                            .clickable(enabled = !busy && !mounted) { onMount(id) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(
                            displayName(names[id].orEmpty(), cartridge.manifest.name),
                            color = colors.ink,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (mounted) {
                            Text(stringResource(R.string.ui_active), color = colors.muted, fontSize = 12.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text(
                                stringResource(R.string.ui_rename),
                                modifier = Modifier.clickable(enabled = !busy) { onRename(id) }.padding(vertical = 8.dp),
                                color = colors.muted,
                                fontSize = 13.sp,
                            )
                            Text(
                                stringResource(R.string.ui_delete),
                                modifier = Modifier.clickable(enabled = !busy) { onDelete(id) }.padding(vertical = 8.dp),
                                color = colors.danger,
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
                item {
                    Box(Modifier.fillMaxWidth().height(Hairline).background(colors.hairline))
                }
                item {
                    PickerAction(stringResource(R.string.ui_import_cartridge), enabled = !busy, onClick = onImport)
                }
            }
        }
    }
}

@Composable
private fun PickerAction(label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = cartridgeColors()
    Text(
        label,
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .border(Hairline, colors.hairline, CardShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        color = if (enabled) colors.ink else colors.faint,
        fontSize = 14.sp,
    )
}
