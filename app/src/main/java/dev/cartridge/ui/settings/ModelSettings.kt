package dev.cartridge.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.cartridge.displayName
import dev.cartridge.data.catalog.MirrorPreference
import dev.cartridge.engine.InferenceBackend
import dev.cartridge.engine.ThreadChoices
import dev.cartridge.engine.vulkanOptionEnabled
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.theme.cartridgeColors
import kotlinx.coroutines.delay

private val UnloadInk = Color(0xFFC45C5C)

@Composable
internal fun MirrorPreferenceSettings(
    selected: MirrorPreference,
    onSelect: (MirrorPreference) -> Unit,
) {
    SettingsGroup("下载源") {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            CompactAction("自动", enabled = true, onClick = { onSelect(MirrorPreference.AUTO) }, inverse = selected == MirrorPreference.AUTO)
            Spacer(Modifier.width(8.dp))
            CompactAction("魔搭", enabled = true, onClick = { onSelect(MirrorPreference.MODELSCOPE_FIRST) }, inverse = selected == MirrorPreference.MODELSCOPE_FIRST)
            Spacer(Modifier.width(8.dp))
            CompactAction("HF", enabled = true, onClick = { onSelect(MirrorPreference.HUGGINGFACE_FIRST) }, inverse = selected == MirrorPreference.HUGGINGFACE_FIRST)
        }
    }
}

@Composable
internal fun BaseModelSettings(
    state: ChatUiState,
    onPickModel: () -> Unit,
    onSelectThreads: (Int) -> Unit,
    onSelectBackend: (InferenceBackend) -> Unit,
    onBrowseModels: () -> Unit,
) {
    val colors = cartridgeColors()
    val context = LocalContext.current
    var copied by remember(state.modelSha256) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1400)
            copied = false
        }
    }
    SettingsGroup("BASE MODEL") {
        SettingsRow {
            StatusLamp(state.modelReady)
            Text(
                state.modelLabel.ifBlank { "未选择" },
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                color = if (state.modelLabel.isBlank()) colors.muted else colors.ink,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            CompactAction(
                label = if (state.modelReady) "更换" else "选择",
                enabled = !state.busy,
                onClick = onPickModel,
            )
        }
        if (state.modelSha256.isNotBlank()) {
            HairlineDivider()
            SettingsRow(onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText("base_model_sha256", state.modelSha256))
                copied = true
            }) {
                Text("SHA-256", color = colors.muted, fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                if (copied) {
                    CheckGlyph(colors.signal)
                    Text(
                        "已复制",
                        modifier = Modifier.padding(start = 6.dp),
                        color = colors.signal,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                    )
                } else {
                    Text(
                        shortHash(state.modelSha256),
                        modifier = Modifier
                            .background(colors.canvas, RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        color = colors.ink,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                    )
                    CopyGlyph(colors.muted, Modifier.padding(start = 8.dp))
                }
            }
        }
        HairlineDivider()
        SettingsRow {
            Text("线程", color = colors.muted, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Row {
                for (choice in ThreadChoices) {
                    CompactAction(
                        label = choice.toString(),
                        enabled = !state.busy,
                        inverse = state.nThreads == choice,
                        onClick = { onSelectThreads(choice) },
                    )
                }
            }
        }
        HairlineDivider()
        val vulkanEnabled = vulkanOptionEnabled(state.vulkanBuilt, state.vulkanAvailable)
        SettingsRow {
            Text("BACKEND", color = colors.muted, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            CompactAction(
                label = "CPU",
                enabled = !state.busy,
                inverse = state.backend == InferenceBackend.CPU,
                onClick = { onSelectBackend(InferenceBackend.CPU) },
            )
            CompactAction(
                label = "Vulkan (Beta)",
                enabled = !state.busy && vulkanEnabled,
                inverse = state.backend == InferenceBackend.VULKAN,
                onClick = { onSelectBackend(InferenceBackend.VULKAN) },
            )
        }
        val backendCaption = if (vulkanEnabled) state.vulkanDeviceName else "不可用"
        if (backendCaption.isNotBlank()) {
            Text(
                text = backendCaption,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                color = colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HairlineDivider()
        SettingsRow(onClick = onBrowseModels) {
            Text("能力中心…", color = colors.ink, fontSize = 14.sp)
        }
    }
}

@Composable
internal fun VisionSettings(state: ChatUiState, onPickMmproj: () -> Unit, onUnloadMmproj: () -> Unit) {
    val colors = cartridgeColors()
    SettingsGroup("VISION (MMPROJ)") {
        SettingsRow {
            StatusLamp(state.mmprojReady)
            Text(
                if (state.mmprojReady) state.mmprojLabel.ifBlank { "mmproj.gguf" } else "未加载（纯文本模式）",
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                color = if (state.mmprojReady) colors.ink else colors.muted,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.mmprojReady) {
                CompactAction("卸载", enabled = !state.busy, onClick = onUnloadMmproj, tint = UnloadInk)
            }
            CompactAction("选择", enabled = state.modelReady && !state.busy, onClick = onPickMmproj)
        }
    }
}

@Composable
internal fun CartridgeSettings(
    state: ChatUiState,
    onImportCartridge: () -> Unit,
    onStartRename: (String) -> Unit,
    onBrowseCartridges: () -> Unit,
) {
    val colors = cartridgeColors()
    SettingsGroup("CARTRIDGES") {
        SettingsRow {
            Spacer(Modifier.weight(1f))
            CompactAction(
                "+ 导入卡带",
                enabled = state.modelReady && !state.busy,
                onClick = onImportCartridge,
            )
        }
        state.cartridges.forEach { cartridge ->
            HairlineDivider()
            val custom = state.names[cartridge.manifest.id].orEmpty()
            SettingsRow {
                Column(Modifier.weight(1f)) {
                    Text(
                        displayName(custom, cartridge.manifest.name),
                        color = colors.ink,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (custom.isNotBlank()) {
                        Text(
                            "${cartridge.manifest.id}  ${cartridge.manifest.version}",
                            color = colors.muted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !state.busy) { onStartRename(cartridge.manifest.id) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = "重命名", tint = colors.muted, modifier = Modifier.size(16.dp))
                }
            }
        }
        HairlineDivider()
        SettingsRow(onClick = onBrowseCartridges) {
            Text("获取示例卡带…", color = colors.ink, fontSize = 14.sp)
        }
    }
}

@Composable
private fun CopyGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(14.dp)) {
        val stroke = Stroke(1.2.dp.toPx())
        val radius = CornerRadius(1.5.dp.toPx())
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width * 0.32f, size.height * 0.06f),
            size = Size(size.width * 0.56f, size.height * 0.56f),
            cornerRadius = radius,
            style = stroke,
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width * 0.08f, size.height * 0.32f),
            size = Size(size.width * 0.56f, size.height * 0.56f),
            cornerRadius = radius,
            style = stroke,
        )
    }
}

@Composable
private fun CheckGlyph(tint: Color) {
    Canvas(Modifier.size(12.dp)) {
        val stroke = Stroke(1.4.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.15f, size.height * 0.55f), Offset(size.width * 0.4f, size.height * 0.78f), stroke.width)
        drawLine(tint, Offset(size.width * 0.4f, size.height * 0.78f), Offset(size.width * 0.86f, size.height * 0.22f), stroke.width)
    }
}

private fun shortHash(value: String): String {
    if (value.length <= 16) return value
    return value.take(8) + "…" + value.takeLast(8)
}
