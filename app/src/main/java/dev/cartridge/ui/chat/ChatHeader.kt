package dev.cartridge.ui.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.cartridge.displayName
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.Telemetry
import dev.cartridge.ui.theme.CartridgePalette
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.Slot
import dev.cartridge.ui.theme.cartridgeColors
import java.util.Locale

@Composable
internal fun TitleBar(
    modelLabel: String,
    modalityBadge: String?,
    voiceActive: Boolean,
    onToggleVoice: (() -> Unit)?,
    onMenu: () -> Unit,
    onSettings: () -> Unit,
    onCapabilities: () -> Unit,
) {
    val colors = cartridgeColors()
    val title = modelLabel.ifBlank { "Cartridge" }
    Row(
        modifier = Modifier.fillMaxWidth().padding(end = 4.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onMenu) {
            Icon(Icons.Filled.Menu, contentDescription = "会话", tint = colors.ink)
        }
        Text(
            text = title,
            modifier = Modifier.weight(1f).clickable(onClick = onCapabilities),
            color = colors.ink,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (modalityBadge != null) {
            Text(
                text = modalityBadge,
                modifier = Modifier
                    .padding(end = 4.dp)
                    .border(Hairline, colors.hairline, Slot)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                color = colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
            )
        }
        if (onToggleVoice != null) {
            Text(
                text = if (voiceActive) "返回文字" else "实时语音模式",
                modifier = Modifier
                    .clickable(onClick = onToggleVoice)
                    .padding(horizontal = 8.dp, vertical = 12.dp),
                color = colors.muted,
                fontSize = 11.sp,
            )
        }
        IconButton(onClick = onSettings) {
            Icon(Icons.Filled.Settings, contentDescription = "设置", tint = colors.ink)
        }
    }
}

@Composable
internal fun TelemetryBar(telemetry: Telemetry, modifier: Modifier) {
    val colors = cartridgeColors()
    val elapsed = if (telemetry.switchMs < 0) "—" else telemetry.switchMs.toString()
    val ttft = if (telemetry.ttftMs < 0) "—" else telemetry.ttftMs.toString()
    val speed = if (telemetry.tokensPerSecond <= 0f) {
        "—"
    } else {
        String.format(Locale.US, "%.1f", telemetry.tokensPerSecond)
    }
    val memory = if (telemetry.memoryMb < 0f) "—" else String.format(Locale.US, "%.0f", telemetry.memoryMb)
    val line = buildAnnotatedString {
        withStyle(SpanStyle(color = colors.ink)) { append(telemetry.cartridgeName) }
        metric(colors, telemetry.backendLabel, "")
        metric(colors, ttft, "ttft")
        metric(colors, elapsed, "ms")
        metric(colors, speed, "tok/s")
        metric(colors, memory, "MB")
    }
    Text(
        text = line,
        modifier = modifier
            .padding(top = 2.dp, bottom = 10.dp)
            .border(Hairline, colors.hairline, Slot)
            .background(colors.surface, Slot)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun androidx.compose.ui.text.AnnotatedString.Builder.metric(
    colors: CartridgePalette,
    value: String,
    unit: String,
) {
    withStyle(SpanStyle(color = colors.muted)) { append("  ·  ") }
    withStyle(SpanStyle(color = colors.ink)) { append(value) }
    withStyle(SpanStyle(color = colors.muted)) { append(" $unit") }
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
