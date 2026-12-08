package dev.cartridge.ui.adaptive

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.ui.settings.CompactAction
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.cartridgeColors

@Composable
internal fun RealtimeVoiceStage(
    controller: RealtimeVoiceController,
    modifier: Modifier = Modifier,
    captions: @Composable () -> Unit,
) {
    val colors = cartridgeColors()
    val session by controller.session.collectAsState()
    var captionsOpen by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(148.dp)
                .border(Hairline, colors.hairline, CircleShape)
                .padding(18.dp)
                .border(Hairline, colors.ink, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                session.name,
                color = colors.ink,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
        }
        if (!controller.audioAttached) {
            Text(
                "音频通道待接入",
                modifier = Modifier.padding(top = 16.dp),
                color = colors.muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )
        }
        androidx.compose.foundation.layout.Row(
            Modifier.padding(top = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactAction("聆听", enabled = true, onClick = controller::startListening)
            CompactAction("打断", enabled = true, onClick = controller::interrupt)
            CompactAction("停止", enabled = true, onClick = controller::stop)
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
