package dev.cartridge.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import dev.cartridge.data.CatalogEntry
import dev.cartridge.data.download.DownloadStatus
import dev.cartridge.data.catalogBadge
import dev.cartridge.data.formatBytes
import dev.cartridge.data.formatMemory
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.cartridgeColors

private val Card = RoundedCornerShape(16.dp)
private val Progress = RoundedCornerShape(8.dp)
private val Warn = Color(0xFFC45C5C)

@Composable
internal fun CatalogCard(
    entry: CatalogEntry,
    state: ChatUiState,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onMount: () -> Unit,
) {
    val colors = cartridgeColors()
    val status = state.downloads[entry.id] ?: DownloadStatus.Idle
    val ready = entry.id in state.catalogReady || status is DownloadStatus.Completed
    val badge = catalogBadge(entry, state.modelSha256)
    val memory = formatMemory(entry.memoryMb)
    val size = formatBytes(entry.bytes).takeIf { entry.bytes > 0L }
    val meta = listOfNotNull(entry.quant.ifBlank { null }, size).joinToString(" · ")
    Column(
        Modifier
            .fillMaxWidth()
            .clip(Card)
            .border(Hairline, colors.hairline, Card)
            .background(colors.surface)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(entry.name, color = colors.ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            listOf(meta, memory).filter { it.isNotBlank() }.joinToString(" · "),
            modifier = Modifier.padding(top = 4.dp),
            color = colors.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (entry.summary.isNotBlank()) {
            Text(
                entry.summary,
                modifier = Modifier.padding(top = 6.dp),
                color = colors.muted,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (badge != null) {
            Text(
                badge,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.signal.copy(alpha = 0.12f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                color = colors.signal,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )
        }
        if (status is DownloadStatus.Error) {
            Text(
                status.message,
                modifier = Modifier.padding(top = 8.dp),
                color = Warn,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.align(Alignment.End)) {
            when (status) {
                is DownloadStatus.Downloading -> ProgressChip(status, onCancel)
                DownloadStatus.Verifying -> CompactAction("校验", enabled = false, onClick = {})
                else -> {
                    val label = when {
                        status is DownloadStatus.Error -> "重试"
                        ready -> "挂载"
                        else -> "下载"
                    }
                    CompactAction(
                        label = label,
                        enabled = !state.busy && (label != "挂载" || !state.generating),
                        inverse = label == "挂载",
                        onClick = {
                            when (label) {
                                "挂载" -> onMount()
                                else -> onDownload()
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ProgressChip(status: DownloadStatus.Downloading, onCancel: () -> Unit) {
    val colors = cartridgeColors()
    val fraction = if (status.total <= 0L) 0f else (status.downloaded.toFloat() / status.total.toFloat()).coerceIn(0f, 1f)
    val percent = (fraction * 100).toInt()
    Box(
        Modifier
            .width(76.dp)
            .height(28.dp)
            .clip(Progress)
            .border(Hairline, colors.hairline, Progress)
            .clickable(onClick = onCancel),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .fillMaxWidth(fraction)
                .background(colors.signal.copy(alpha = 0.22f)),
        )
        Text("$percent%", color = colors.ink, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
    }
}
