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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.data.catalog.Capability
import dev.cartridge.ui.theme.CardShape
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.ModalScrim
import dev.cartridge.ui.theme.cartridgeColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoiceModelSwitchSheet(
    installed: List<Capability>,
    onDismiss: () -> Unit,
    onUseInstalled: (String) -> Unit,
    onImportLocal: () -> Unit,
    onOpenHub: () -> Unit,
) {
    val colors = cartridgeColors()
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
                    "导入语音对话模型",
                    modifier = Modifier.weight(1f),
                    color = colors.ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭", tint = colors.muted, modifier = Modifier.size(18.dp))
                }
            }
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    SwitchRow("导入本地语音模型", "选择", onClick = onImportLocal)
                }
                item {
                    SwitchRow("从模型中心下载", "打开", onClick = onOpenHub)
                }
                items(installed, key = { it.id }) { capability ->
                    SwitchRow(capability.title, "进入", onClick = { onUseInstalled(capability.id) })
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, action: String, onClick: () -> Unit) {
    val colors = cartridgeColors()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .border(Hairline, colors.hairline, CardShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, modifier = Modifier.weight(1f), color = colors.ink, fontSize = 15.sp)
        Text(action, color = colors.muted, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
    }
}
