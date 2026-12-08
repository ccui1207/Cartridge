package dev.cartridge.ui.adaptive

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import dev.cartridge.data.voice.RealtimeVoiceController
import dev.cartridge.data.voice.VoiceSessionState
import dev.cartridge.ui.settings.CompactAction
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.cartridgeColors

@Composable
internal fun RealtimeVoiceStage(
    controller: RealtimeVoiceController,
    modifier: Modifier = Modifier,
    onRequestListening: () -> Unit = controller::startListening,
    onReturnToText: () -> Unit,
    captions: @Composable () -> Unit,
) {
    val colors = cartridgeColors()
    val session by controller.session.collectAsState()
    val voice by controller.presentation.collectAsState()
    val level by animateFloatAsState(
        targetValue = if (session == VoiceSessionState.LISTENING) {
            ((voice.rmsDb + 2f) / 14f).coerceIn(0f, 1f)
        } else 0f,
        animationSpec = tween(135),
        label = "microphone level",
    )
    var captionsOpen by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(148.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.matchParentSize()) {
                val width = Hairline.toPx()
                drawCircle(colors.hairline, radius = (size.minDimension - width) / 2, style = Stroke(width))
                drawCircle(
                    colors.ink.copy(alpha = 0.75f + 0.25f * level),
                    radius = (53.dp + 17.dp * level).toPx(),
                    style = Stroke(width + level.dp.toPx()),
                )
            }
            Text(
                session.name,
                color = colors.ink,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
        }
        voice.source?.let { source ->
            Text(
                source.label,
                modifier = Modifier.padding(top = 8.dp),
                color = colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )
        }
        val transcript = voice.partial.ifBlank { voice.transcript }
        if (transcript.isNotBlank()) {
            Text(
                transcript,
                modifier = Modifier.padding(start = 20.dp, top = 10.dp, end = 20.dp),
                color = colors.muted,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (voice.reply.isNotBlank() && voice.partial.isBlank() && !captionsOpen) {
            Text(
                if (voice.reply.length > 140) "…${voice.reply.takeLast(140)}" else voice.reply,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                color = colors.ink,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (voice.showOfflinePackGuide) {
            OfflinePackGuide(onReturnToText)
        } else {
            voice.error?.let { message ->
                Text(
                    message,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                    color = colors.ink,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Row(
            Modifier.padding(top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val canInterrupt = session == VoiceSessionState.THINKING || session == VoiceSessionState.SPEAKING
            CompactAction(
                if (canInterrupt) "打断 / 说话" else "聆听",
                enabled = controller.audioAttached && (session == VoiceSessionState.READY || canInterrupt),
                onClick = if (canInterrupt) controller::interrupt else onRequestListening,
            )
            CompactAction("停止", enabled = session != VoiceSessionState.READY, onClick = controller::stop)
            CompactAction(
                if (captionsOpen) "收起字幕" else "字幕",
                enabled = true,
                inverse = captionsOpen,
                onClick = { captionsOpen = !captionsOpen },
            )
        }
        if (captionsOpen) {
            Box(Modifier.fillMaxWidth().weight(1f, fill = false).padding(top = 12.dp)) {
                captions()
            }
        }
    }
}

@Composable
private fun OfflinePackGuide(onReturnToText: () -> Unit) {
    val colors = cartridgeColors()
    val context = LocalContext.current
    var settingsUnavailable by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth()
            .border(Dp.Hairline, colors.hairline, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            if (settingsUnavailable) "请在系统设置中搜索离线语音识别。"
            else "当前语言未检测到可用的离线语音包，系统联网识别也不可用。可在语音设置中下载语音包。",
            color = colors.ink,
            fontSize = 13.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CompactAction("语音设置", enabled = true, onClick = {
                settingsUnavailable = runCatching {
                    context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.recoverCatching {
                    context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isFailure
            })
            CompactAction("切回文字", enabled = true, onClick = onReturnToText)
        }
    }
}
