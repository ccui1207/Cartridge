package dev.cartridge.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.R
import dev.cartridge.ui.theme.Capsule
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.cartridgeColors

internal fun shortModelName(label: String): String {
    val trimmed = label.trim()
    if (trimmed.isEmpty()) return ""
    val file = trimmed.substringAfterLast('/').substringAfterLast('\\')
    val stem = file.replace(Regex("""(?i)\.gguf$"""), "")
    val quant = Regex("""(?i)[-_.](?:IQ\d[\w]*|Q\d[\w]*|BF16|F16|F32)$""")
    return quant.replace(stem, "").ifBlank { stem }
}

@Composable
internal fun TitleBar(
    capsuleLabel: String,
    modalityBadge: String?,
    cartridgeLabel: String?,
    onCartridge: () -> Unit,
    onMenu: () -> Unit,
    onSettings: () -> Unit,
    onCapabilities: () -> Unit,
) {
    val colors = cartridgeColors()
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onMenu, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Menu, contentDescription = stringResource(R.string.ui_chats), tint = colors.ink)
            }
            Row(
                Modifier.weight(1f).padding(end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.Start),
            ) {
                HeaderChip(
                    onClick = onCapabilities,
                    actionLabel = stringResource(R.string.ui_models),
                    modifier = Modifier.weight(1f, fill = false),
                ) {
                    Text(
                        capsuleLabel,
                        modifier = Modifier.weight(1f, fill = false),
                        color = colors.ink,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (modalityBadge != null && modalityBadge != "TEXT") {
                        Text(
                            modalityBadge,
                            color = colors.muted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            maxLines = 1,
                        )
                    }
                }
                if (cartridgeLabel != null) {
                    HeaderChip(
                        onClick = onCartridge,
                        actionLabel = stringResource(R.string.ui_cartridges),
                        modifier = Modifier.weight(1f, fill = false),
                    ) {
                        CartridgeMark(colors.muted)
                        Text(
                            cartridgeLabel,
                            color = colors.ink,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            IconButton(onClick = onSettings, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.ui_settings), tint = colors.ink)
            }
        }
        Box(Modifier.fillMaxWidth().height(Hairline).background(colors.hairline))
    }
}

@Composable
private fun HeaderChip(
    onClick: () -> Unit,
    actionLabel: String,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val colors = cartridgeColors()
    Box(
        modifier.height(48.dp).clickable(onClickLabel = actionLabel, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .border(Hairline, colors.hairline, Capsule)
                .padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}

@Composable
private fun CartridgeMark(tint: Color) {
    Canvas(Modifier.size(width = 8.dp, height = 11.dp)) {
        val stroke = Stroke(1.dp.toPx())
        drawRoundRect(color = tint, style = stroke, cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()))
        drawLine(
            color = tint,
            start = Offset(size.width * 0.28f, stroke.width),
            end = Offset(size.width * 0.28f, size.height * 0.36f),
            strokeWidth = stroke.width,
        )
    }
}
