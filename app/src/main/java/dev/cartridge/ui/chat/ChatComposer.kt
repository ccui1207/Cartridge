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
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.R
import dev.cartridge.ui.ChatUiState
import dev.cartridge.ui.theme.Capsule
import dev.cartridge.ui.theme.CardShape
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.cartridgeColors

@Composable
internal fun Composer(
    state: ChatUiState,
    onDraft: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onPickImage: () -> Unit,
    onClearImage: () -> Unit,
    imageEnabled: Boolean = false,
    placeholder: String = stringResource(R.string.ui_message),
) {
    val colors = cartridgeColors()
    val canSend = (state.draft.isNotBlank() || state.pendingImage != null) && !state.busy
    Column(
        modifier = Modifier
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)
            .clip(Capsule)
            .background(colors.surface)
            .border(Hairline, colors.hairline, Capsule)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        state.pendingImage?.let { path ->
            Box(Modifier.padding(start = 6.dp, top = 4.dp, bottom = 4.dp).size(56.dp)) {
                ChatImage(path, Modifier.fillMaxSize().clip(CardShape))
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(48.dp)
                        .clickable(onClick = onClearImage),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(16.dp).background(colors.inverse, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.ui_remove_image), tint = colors.onInverse, modifier = Modifier.size(11.dp))
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            if (imageEnabled) {
                val imageLabel = stringResource(R.string.ui_pick_image)
                Box(
                    modifier = Modifier
                        .padding(bottom = 2.dp)
                        .size(48.dp)
                        .semantics { contentDescription = imageLabel }
                        .clickable(enabled = !state.busy && !state.generating, onClick = onPickImage),
                    contentAlignment = Alignment.Center,
                ) {
                    ImageGlyph(colors.muted)
                }
            }
            BasicTextField(
                value = state.draft,
                onValueChange = onDraft,
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                textStyle = TextStyle(color = colors.ink, fontSize = 16.sp, lineHeight = 22.sp),
                cursorBrush = SolidColor(colors.ink),
                maxLines = 5,
                decorationBox = { inner ->
                    Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                        if (state.draft.isEmpty()) {
                            Text(placeholder, color = colors.faint, fontSize = 16.sp)
                        }
                        inner()
                    }
                },
            )
            val actionLabel = stringResource(if (state.generating) R.string.ui_stop else R.string.ui_send)
            val actionEnabled = state.generating || canSend
            val actionShape = if (state.generating) RoundedCornerShape(8.dp) else CircleShape
            Box(
                modifier = Modifier
                    .padding(start = 4.dp, bottom = 2.dp)
                    .size(48.dp)
                    .background(
                        if (actionEnabled) colors.inverse else colors.inverse.copy(alpha = 0.28f),
                        actionShape,
                    )
                    .semantics { contentDescription = actionLabel }
                    .clickable(enabled = actionEnabled, onClick = { if (state.generating) onStop() else onSend() }),
                contentAlignment = Alignment.Center,
            ) {
                if (state.generating) {
                    Box(Modifier.size(10.dp).background(colors.onInverse, RoundedCornerShape(2.dp)))
                } else {
                    Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null, tint = colors.onInverse)
                }
            }
        }
    }
}

@Composable
private fun ImageGlyph(tint: androidx.compose.ui.graphics.Color) {
    Canvas(Modifier.size(18.dp)) {
        val stroke = 1.4.dp.toPx()
        drawRoundRect(
            color = tint,
            style = Stroke(stroke),
            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
        )
        drawCircle(tint, radius = 1.6.dp.toPx(), center = Offset(size.width * 0.35f, size.height * 0.38f))
        val path = Path().apply {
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
