package dev.cartridge.ui.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.cartridge.displayName
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.theme.Capsule
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.Slot
import dev.cartridge.ui.theme.cartridgeColors

internal fun shortModelName(label: String): String {
    val trimmed = label.trim()
    if (trimmed.isEmpty()) return "未加载"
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
    onMic: () -> Unit,
    onMenu: () -> Unit,
    onSettings: () -> Unit,
    onCapabilities: () -> Unit,
) {
    val colors = cartridgeColors()
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onMenu, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Menu, contentDescription = "会话", tint = colors.ink)
            }
            Row(
                Modifier.weight(1f).padding(end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.Start),
            ) {
                HeaderChip(onClick = onCapabilities, modifier = Modifier.widthIn(max = 148.dp)) {
                    Text(
                        capsuleLabel,
                        modifier = Modifier.widthIn(max = 88.dp),
                        color = colors.ink,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (modalityBadge != null) {
                        Text(
                            modalityBadge,
                            color = colors.muted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                        )
                    }
                }
                if (cartridgeLabel != null) {
                    HeaderChip(onClick = onCartridge, modifier = Modifier.weight(1f)) {
                        Text(
                            cartridgeLabel,
                            color = colors.ink,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            IconButton(onClick = onMic, modifier = Modifier.size(48.dp)) {
                MicGlyph(tint = colors.ink, description = "导入语音对话模型")
            }
            IconButton(onClick = onSettings, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Settings, contentDescription = "设置", tint = colors.ink)
            }
        }
        Box(Modifier.fillMaxWidth().height(Hairline).background(colors.hairline))
    }
}

@Composable
private fun HeaderChip(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val colors = cartridgeColors()
    Box(
        modifier.height(48.dp).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .border(Hairline, colors.hairline, Capsule)
                .padding(horizontal = 12.dp, vertical = 6.dp),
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

@Composable
private fun PlusGlyph(tint: Color) {
    Canvas(Modifier.size(18.dp).semantics { contentDescription = "新建对话" }) {
        val stroke = 1.4.dp.toPx()
        drawLine(tint, Offset(size.width / 2f, size.height * 0.18f), Offset(size.width / 2f, size.height * 0.82f), stroke)
        drawLine(tint, Offset(size.width * 0.18f, size.height / 2f), Offset(size.width * 0.82f, size.height / 2f), stroke)
    }
}

@Composable
private fun MicGlyph(tint: Color, description: String) {
    Canvas(Modifier.size(18.dp).semantics { contentDescription = description }) {
        val stroke = Stroke(1.4.dp.toPx())
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width * 0.34f, size.height * 0.06f),
            size = Size(size.width * 0.32f, size.height * 0.46f),
            cornerRadius = CornerRadius(size.width * 0.16f, size.width * 0.16f),
            style = stroke,
        )
        drawArc(
            color = tint,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(size.width * 0.18f, size.height * 0.28f),
            size = Size(size.width * 0.64f, size.height * 0.40f),
            style = stroke,
        )
        drawLine(tint, Offset(size.width / 2f, size.height * 0.70f), Offset(size.width / 2f, size.height * 0.86f), stroke.width)
        drawLine(tint, Offset(size.width * 0.32f, size.height * 0.86f), Offset(size.width * 0.68f, size.height * 0.86f), stroke.width)
    }
}

@Composable
internal fun CartridgeRow(
    state: ChatUiState,
    onImportCartridge: () -> Unit,
    onMount: (String) -> Unit,
    onEject: () -> Unit,
    onRename: (String) -> Unit,
) {
    val slots = rememberLazyListState()
    LaunchedEffect(state.mountedId, state.cartridges) {
        val activeIndex = state.cartridges.indexOfFirst { it.manifest.id == state.mountedId } + 1
        if (slots.layoutInfo.visibleItemsInfo.none { it.index == activeIndex }) {
            slots.scrollToItem(activeIndex)
        }
    }
    LazyRow(
        state = slots,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item { HardwareSlot("Base", state.mountedId == null, !state.busy, onEject) }
        items(state.cartridges, key = { it.manifest.id }) { cartridge ->
            HardwareSlot(
                name = displayName(state.names[cartridge.manifest.id], cartridge.manifest.name),
                selected = state.mountedId == cartridge.manifest.id,
                enabled = !state.busy,
                onClick = { onMount(cartridge.manifest.id) },
                onLongClick = { onRename(cartridge.manifest.id) },
            )
        }
        item { HardwareSlot("导入", selected = false, enabled = !state.busy, onClick = onImportCartridge) }
    }
}

@Composable
private fun HardwareSlot(
    name: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = cartridgeColors()
    val fill by animateColorAsState(if (selected) colors.inverse else colors.surface, tween(180), label = "slot")
    val label by animateColorAsState(if (selected) colors.onInverse else colors.muted, tween(180), label = "slot-label")
    val stroke by animateColorAsState(
        if (selected) Color.Transparent else colors.hairline,
        tween(180),
        label = "slot-stroke",
    )
    Row(
        modifier = Modifier
            .height(34.dp)
            .widthIn(max = 220.dp)
            .clip(Slot)
            .background(fill)
            .border(Hairline, stroke, Slot)
            .pointerInput(enabled, onLongClick) {
                detectTapGestures(
                    onTap = { if (enabled) onClick() },
                    onLongPress = { onLongClick?.invoke() },
                )
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (selected) {
            Box(Modifier.size(6.dp).background(colors.signal, CircleShape))
        }
        Text(name, color = label, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
