package dev.cartridge.ui.settings

import androidx.compose.ui.res.stringResource
import dev.cartridge.R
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
import androidx.compose.foundation.shape.CircleShape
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
internal fun SearchSettings(
    state: ChatUiState,
    webSearchOn: Boolean,
    onSaveSearch: (String, String, String) -> Unit,
    onToggleSearch: () -> Boolean,
) {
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
    Row(
        Modifier.fillMaxWidth().clickable { onToggleSearch() }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.hub_search_header),
                color = colors.ink,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                letterSpacing = 0.6.sp,
            )
            Text(
                stringResource(R.string.hub_search),
                color = colors.muted,
                fontSize = 13.sp,
            )
        }
        if (webSearchOn) {
            Box(Modifier.size(6.dp).background(colors.signal, CircleShape))
        }
        Text(
            if (webSearchOn) stringResource(R.string.hub_on) else stringResource(R.string.hub_disabled),
            color = colors.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
        )
    }
    HairlineDivider()
    Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        CartridgeSegmentedControl(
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
            Modifier
                .weight(1f)
                .height(36.dp)
                .clip(Slot)
                .border(Hairline, colors.hairline, Slot)
                .background(colors.canvas),
            contentAlignment = Alignment.CenterStart,
        ) {
                BasicTextField(
                    value = if (secret) key else url,
                    onValueChange = {
                        saved = false
                        if (secret) key = it else url = it
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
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
        }
        if (secret) {
            Box(
                Modifier.size(48.dp).clickable { reveal = !reveal },
                contentAlignment = Alignment.Center,
            ) {
                EyeGlyph(open = reveal, tint = colors.muted)
            }
        }
        CompactAction(
            label = if (saved) stringResource(R.string.hub_saved) else stringResource(R.string.hub_save),
            enabled = !state.busy,
            inverse = true,
            onClick = {
                onSaveSearch(provider, key, url)
                saved = true
            },
        )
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
