package dev.cartridge.ui.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.Slot
import dev.cartridge.ui.theme.cartridgeColors
import kotlinx.coroutines.delay

@Composable
internal fun SearchSettings(state: ChatUiState, onSaveSearch: (String, String, String) -> Unit) {
    val colors = cartridgeColors()
    var provider by remember(state.searchProvider) { mutableStateOf(if (state.searchProvider == "searxng") "searxng" else "tavily") }
    var key by remember(state.tavilyKey) { mutableStateOf(state.tavilyKey) }
    var url by remember(state.searxngUrl) { mutableStateOf(state.searxngUrl) }
    var reveal by rememberSaveable { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    LaunchedEffect(saved) {
        if (saved) {
            delay(1400)
            saved = false
        }
    }
    val secret = provider != "searxng"
    SettingsGroup("WEB SEARCH") {
        Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            SegmentedControl(
                options = listOf("Tavily" to "tavily", "SearXNG" to "searxng"),
                selected = provider,
                onSelect = {
                    provider = it
                    saved = false
                },
            )
        }
        HairlineDivider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier.weight(1f).height(36.dp).clip(Slot).background(colors.canvas),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicTextField(
                    value = if (secret) key else url,
                    onValueChange = {
                        saved = false
                        if (secret) key = it else url = it
                    },
                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = if (secret) 36.dp else 12.dp),
                    textStyle = androidx.compose.ui.text.TextStyle(color = colors.ink, fontSize = 14.sp),
                    cursorBrush = SolidColor(colors.ink),
                    singleLine = true,
                    visualTransformation = if (secret && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
                    decorationBox = { inner ->
                        Box {
                            if ((if (secret) key else url).isEmpty()) {
                                Text(
                                    if (secret) "Tavily API Key" else "https://your-searxng/search",
                                    color = colors.muted,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        }
                    },
                )
                if (secret) {
                    Box(
                        Modifier.align(Alignment.CenterEnd).size(32.dp).clickable { reveal = !reveal },
                        contentAlignment = Alignment.Center,
                    ) {
                        EyeGlyph(open = reveal, tint = colors.muted)
                    }
                }
            }
            CompactAction(
                label = if (saved) "已保存" else "保存",
                enabled = !state.busy,
                inverse = true,
                onClick = {
                    onSaveSearch(provider, key, url)
                    saved = true
                },
            )
        }
    }
}

@Composable
private fun SegmentedControl(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    val colors = cartridgeColors()
    val index = options.indexOfFirst { it.second == selected }.coerceAtLeast(0)
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.bubble)
            .padding(2.dp),
    ) {
        val segment = maxWidth / options.size
        val offset by animateDpAsState(segment * index, tween(180), label = "segment")
        Box(
            Modifier
                .offset(x = offset)
                .width(segment)
                .fillMaxHeight()
                .background(colors.surface, RoundedCornerShape(8.dp))
                .border(Hairline, colors.hairline, RoundedCornerShape(8.dp)),
        )
        Row(Modifier.fillMaxSize()) {
            options.forEach { (label, id) ->
                Box(
                    Modifier.weight(1f).fillMaxHeight().clickable { onSelect(id) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = if (id == selected) colors.ink else colors.muted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun EyeGlyph(open: Boolean, tint: Color) {
    Canvas(Modifier.size(16.dp)) {
        val stroke = Stroke(1.3.dp.toPx())
        drawOval(
            color = tint,
            topLeft = Offset(size.width * 0.08f, size.height * 0.28f),
            size = Size(size.width * 0.84f, size.height * 0.44f),
            style = stroke,
        )
        if (open) {
            drawCircle(tint, radius = size.minDimension * 0.1f, center = center)
        } else {
            drawLine(
                tint,
                Offset(size.width * 0.18f, size.height * 0.78f),
                Offset(size.width * 0.82f, size.height * 0.22f),
                stroke.width,
            )
        }
    }
}
