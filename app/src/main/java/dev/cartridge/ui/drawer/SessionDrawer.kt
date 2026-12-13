package dev.cartridge.ui.drawer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.R
import dev.cartridge.cartridge.displayName
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.Slot
import dev.cartridge.ui.theme.cartridgeColors

@Composable
internal fun SessionDrawer(
    state: ChatUiState,
    onNewConversation: () -> Unit,
    onOpenConversation: (Long) -> Unit,
    onDeleteConversation: (Long) -> Unit,
) {
    val colors = cartridgeColors()
    val now = remember { System.currentTimeMillis() }
    ModalDrawerSheet(
        drawerContainerColor = colors.canvas,
        drawerContentColor = colors.ink,
        drawerTonalElevation = 0.dp,
        drawerShape = RoundedCornerShape(0.dp),
    ) {
        Row(Modifier.fillMaxHeight().width(300.dp)) {
            Column(
                modifier = Modifier.weight(1f).statusBarsPadding().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(Slot)
                        .background(colors.inverse)
                        .clickable(onClick = onNewConversation),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(R.string.ui_new_chat), color = colors.onInverse, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(state.conversations, key = { it.id }) { conversation ->
                        val installed = state.cartridges.firstOrNull { it.manifest.id == conversation.cartridgeId }
                        val label = when {
                            conversation.cartridgeId == null -> stringResource(R.string.ui_base)
                            installed != null -> displayName(state.names[installed.manifest.id], installed.manifest.name)
                            else -> conversation.cartridgeId
                        }
                        val selected = conversation.id == state.sessionId
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(Slot)
                                    .background(if (selected) colors.surface else colors.canvas)
                                    .border(Hairline, if (selected) colors.hairline else colors.canvas, Slot)
                                    .clickable { onOpenConversation(conversation.id) }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (selected) Box(Modifier.size(6.dp).background(colors.signal, CircleShape))
                                    Text(
                                        conversation.title,
                                        color = colors.ink,
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    "$label · ${relativeTime(conversation.updatedAt, now)}",
                                    color = colors.muted,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { onDeleteConversation(conversation.id) }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.ui_delete_chat), tint = colors.muted, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            Box(Modifier.fillMaxHeight().width(Hairline).background(colors.hairline))
        }
    }
}
