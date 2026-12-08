package dev.cartridge.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.cartridgeColors

private val Photo = RoundedCornerShape(14.dp)
private val FloatField = RoundedCornerShape(26.dp)

@Composable
internal fun Composer(
    state: ChatUiState,
    onDraft: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onPickImage: () -> Unit,
    onClearImage: () -> Unit,
    imageEnabled: Boolean = false,
    onToggleSearch: () -> Unit,
) {
    val colors = cartridgeColors()
    val canSend = (state.draft.isNotBlank() || state.pendingImage != null) && !state.busy
    Column(
        modifier = Modifier
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(12.dp)
            .clip(FloatField)
            .background(colors.surface)
            .border(Hairline, colors.hairline, FloatField)
            .padding(horizontal = 6.dp, vertical = 6.dp),
    ) {
        state.pendingImage?.let { path ->
            Box(Modifier.padding(start = 8.dp, top = 6.dp, bottom = 4.dp).size(56.dp)) {
                ChatImage(path, Modifier.fillMaxSize().clip(Photo))
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp)
                        .size(16.dp)
                        .background(colors.inverse, CircleShape)
                        .clickable(onClick = onClearImage),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "移除图片", tint = colors.onInverse, modifier = Modifier.size(11.dp))
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (imageEnabled) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .semantics { contentDescription = "相册或拍照" }
                    .clickable(enabled = !state.busy && !state.generating, onClick = onPickImage),
                    contentAlignment = Alignment.Center,
                ) {
                    ImageGlyph(colors.muted)
                }
            }
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clickable(enabled = !state.busy && !state.generating, onClick = onToggleSearch),
                contentAlignment = Alignment.Center,
            ) {
                SearchGlyph(if (state.webSearch) colors.signal else colors.muted)
            }
            BasicTextField(
                value = state.draft,
                onValueChange = onDraft,
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                textStyle = androidx.compose.ui.text.TextStyle(color = colors.ink, fontSize = 15.sp),
                cursorBrush = SolidColor(colors.ink),
                maxLines = 4,
                decorationBox = { inner ->
                    Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                        if (state.draft.isEmpty()) {
                            Text("Message...", color = colors.muted, fontSize = 15.sp)
                        }
                        inner()
                    }
                },
            )
            val actionEnabled = state.generating || canSend
            Box(
                modifier = Modifier
                    .padding(end = 2.dp)
                    .size(36.dp)
                    .background(
                        if (actionEnabled) colors.inverse else colors.inverse.copy(alpha = 0.28f),
                        CircleShape,
                    )
                    .clickable(enabled = actionEnabled, onClick = { if (state.generating) onStop() else onSend() }),
                contentAlignment = Alignment.Center,
            ) {
                if (state.generating) {
                    Box(Modifier.size(10.dp).background(colors.onInverse, RoundedCornerShape(2.dp)))
                } else {
                    Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "发送", tint = colors.onInverse)
                }
            }
        }
    }
}

@Composable
private fun SearchGlyph(tint: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(1.4.dp.toPx())
        val radius = size.minDimension / 2f - stroke.width
        drawCircle(color = tint, radius = radius, style = stroke)
        drawOval(
            color = tint,
            topLeft = androidx.compose.ui.geometry.Offset(size.width * 0.32f, size.height / 2f - radius),
            size = androidx.compose.ui.geometry.Size(size.width * 0.36f, radius * 2f),
            style = stroke,
        )
        drawLine(
            color = tint,
            start = androidx.compose.ui.geometry.Offset(stroke.width, size.height / 2f),
            end = androidx.compose.ui.geometry.Offset(size.width - stroke.width, size.height / 2f),
            strokeWidth = stroke.width,
        )
    }
}

@Composable
private fun ImageGlyph(tint: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
        val stroke = 1.4.dp.toPx()
        drawRoundRect(
            color = tint,
            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx(), 3.dp.toPx()),
        )
        drawCircle(tint, radius = 1.6.dp.toPx(), center = androidx.compose.ui.geometry.Offset(size.width * 0.35f, size.height * 0.38f))
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(size.width * 0.16f, size.height * 0.78f)
            lineTo(size.width * 0.42f, size.height * 0.52f)
            lineTo(size.width * 0.58f, size.height * 0.66f)
            lineTo(size.width * 0.78f, size.height * 0.46f)
            lineTo(size.width * 0.86f, size.height * 0.78f)
            close()
        }
        drawPath(path, tint)
    }
}
