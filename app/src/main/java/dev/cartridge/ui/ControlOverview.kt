package dev.cartridge.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.R
import dev.cartridge.data.formatBytes
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.ui.catalog.readDeviceMemory
import dev.cartridge.ui.chat.mountedName
import dev.cartridge.ui.chat.shortModelName
import dev.cartridge.ui.theme.Capsule
import dev.cartridge.ui.theme.CardShape
import dev.cartridge.ui.theme.cartridgeColors

@Composable
internal fun ControlOverview(state: ChatUiState, select: (ControlTab) -> Unit) {
    val colors = cartridgeColors()
    val context = LocalContext.current
    val memory = remember { readDeviceMemory(context) }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile(
                ControlTab.MODELS,
                if (state.modelReady) shortModelName(state.modelLabel) else stringResource(R.string.controls_load),
                Color(0xFF3367DB), select,
            )
            Tile(
                ControlTab.CARTRIDGES,
                state.mountedName ?: stringResource(if (state.modelReady) R.string.controls_base else R.string.controls_first),
                Color(0xFF8254C9), select, state.modelReady,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile(
                ControlTab.ENGINE,
                if (state.backend == InferenceBackend.VULKAN) "GPU · Vulkan" else "CPU",
                Color(0xFF00846C), select,
            )
            Tile(ControlTab.SETTINGS, stringResource(R.string.controls_preferences), Color(0xFF596477), select)
        }
        if (memory.totalMemBytes > 0) {
            val used = (memory.totalMemBytes - memory.availMemBytes).coerceIn(0L, memory.totalMemBytes)
            Column(Modifier.padding(start = 6.dp, end = 6.dp, top = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.controls_memory), Modifier.weight(1f), color = colors.muted, fontSize = 12.sp)
                    Text(
                        formatBytes(used) + " / " + formatBytes(memory.totalMemBytes),
                        color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    )
                }
                Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(5.dp).background(colors.hairline, Capsule)) {
                    Box(Modifier.fillMaxWidth(used.toFloat() / memory.totalMemBytes).fillMaxHeight().background(colors.signal, Capsule))
                }
            }
        }
    }
}

@Composable
private fun RowScope.Tile(
    tab: ControlTab,
    value: String,
    tint: Color,
    select: (ControlTab) -> Unit,
    enabled: Boolean = true,
) {
    val colors = cartridgeColors()
    Column(
        Modifier.weight(1f).clip(CardShape).background(colors.surface)
            .clickable(enabled = enabled) { select(tab) }.padding(14.dp),
    ) {
        Box(Modifier.size(32.dp).background(if (enabled) tint else colors.faint, Capsule), contentAlignment = Alignment.Center) {
            TileIcon(tab)
        }
        Text(
            stringResource(tab.title), Modifier.padding(top = 10.dp), color = colors.ink, fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text(value, color = colors.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TileIcon(tab: ControlTab) {
    if (tab == ControlTab.SETTINGS) {
        Icon(Icons.Default.Settings, null, Modifier.size(19.dp), Color.White)
    } else {
        Canvas(Modifier.size(18.dp)) {
            val w = size.width
            val line = Stroke(1.5.dp.toPx())
            fun bar(x: Float, y: Float, endX: Float, endY: Float) {
                drawLine(Color.White, Offset(x * w, y * w), Offset(endX * w, endY * w), line.width, StrokeCap.Round)
            }
            when (tab) {
                ControlTab.MODELS -> {
                    for (y in listOf(.08f, .32f, .56f)) {
                        bar(.06f, y + .18f, .5f, y + .36f)
                        bar(.5f, y + .36f, .94f, y + .18f)
                    }
                    bar(.06f, .26f, .5f, .08f)
                    bar(.5f, .08f, .94f, .26f)
                }
                ControlTab.CARTRIDGES -> {
                    drawRoundRect(Color.White, Offset(.17f * w, .08f * w), Size(.66f * w, .84f * w), CornerRadius(.11f * w), style = line)
                    bar(.36f, .08f, .36f, .4f)
                    bar(.4f, .7f, .6f, .7f)
                }
                ControlTab.ENGINE -> {
                    drawRoundRect(Color.White, Offset(.18f * w, .18f * w), Size(.64f * w, .64f * w), CornerRadius(.12f * w), style = line)
                    for (v in listOf(.36f, .64f)) {
                        bar(v, .04f, v, .18f)
                        bar(v, .82f, v, .96f)
                        bar(.04f, v, .18f, v)
                        bar(.82f, v, .96f, v)
                    }
                }
                else -> Unit
            }
        }
    }
}
