package dev.cartridge.ui.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.R
import dev.cartridge.ui.theme.Capsule
import dev.cartridge.ui.theme.cartridgeColors
import kotlin.math.sin

@Composable
internal fun TitleBar(
    status: CapsuleStatus,
    onMenu: () -> Unit,
    onOpen: () -> Unit,
    onNew: () -> Unit,
    canStart: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = cartridgeColors()
    val activity = when (status.signal) {
        ActivitySignal.LISTENING -> stringResource(R.string.ui_voice_listening)
        ActivitySignal.SPEAKING -> stringResource(R.string.ui_voice_speaking)
        ActivitySignal.GENERATING -> stringResource(R.string.controls_generating)
        ActivitySignal.DOWNLOAD -> status.percent?.let { stringResource(R.string.ui_downloading, it) }
            ?: stringResource(R.string.controls_downloading)
        ActivitySignal.LOADING -> stringResource(R.string.controls_loading)
        ActivitySignal.IDLE -> null
    }
    Row(modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onMenu) {
            Icon(Icons.Default.Menu, stringResource(R.string.ui_chats), tint = colors.ink)
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Row(
                Modifier.heightIn(min = 48.dp).clip(Capsule)
                    .clickable(onClickLabel = stringResource(R.string.controls_title), onClick = onOpen),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.clip(Capsule).background(colors.inverse).animateContentSize()
                        .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    when (status.signal) {
                        ActivitySignal.IDLE -> if (status.model.isEmpty()) {
                            Icon(Icons.Default.Add, null, Modifier.size(16.dp), tint = colors.onInverse)
                        } else Box(Modifier.size(7.dp).background(colors.signal, Capsule))
                        ActivitySignal.DOWNLOAD, ActivitySignal.LOADING -> {
                            if (status.percent == null) CircularProgressIndicator(
                                modifier = Modifier.size(14.dp), color = colors.onInverse, strokeWidth = 2.dp,
                            ) else CircularProgressIndicator(
                                progress = { status.percent / 100f }, modifier = Modifier.size(14.dp),
                                color = colors.onInverse, strokeWidth = 2.dp,
                                trackColor = colors.onInverse.copy(alpha = 0.28f),
                            )
                        }
                        else -> ActivityWave()
                    }
                    val title = activity ?: status.model.ifBlank { stringResource(R.string.controls_load) }
                    Text(
                        title, Modifier.weight(1f, fill = false), color = colors.onInverse,
                        fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (activity == null && status.detail != null) {
                        Text(
                            status.detail, Modifier.widthIn(max = 96.dp), color = colors.onInverse.copy(alpha = 0.78f),
                            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(17.dp), tint = colors.onInverse)
                }
            }
        }
        IconButton(onClick = onNew, enabled = canStart) {
            Icon(Icons.Default.Add, stringResource(R.string.ui_new_chat), tint = if (canStart) colors.ink else colors.faint)
        }
    }
}

@Composable
private fun ActivityWave() {
    val color = cartridgeColors().onInverse
    val phase by rememberInfiniteTransition(label = "activity").animateFloat(
        0f, 6.283185f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "wave",
    )
    Canvas(Modifier.size(18.dp, 16.dp)) {
        repeat(5) { i ->
            val x = size.width * (i + 0.5f) / 5
            val h = size.height * (0.26f + 0.17f * sin(phase + i * 1.4f))
            drawLine(color, Offset(x, center.y - h), Offset(x, center.y + h), 2.dp.toPx(), StrokeCap.Round)
        }
    }
}
