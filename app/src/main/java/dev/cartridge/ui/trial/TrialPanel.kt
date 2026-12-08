package dev.cartridge.ui.trial

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.ui.markdown.QuietCopy
import dev.cartridge.ui.theme.Capsule
import dev.cartridge.ui.theme.CardShape
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.cartridgeColors

@Composable
internal fun TrialTaskBar(
    modeLabel: String,
    onExample: (String) -> Unit,
) {
    val colors = cartridgeColors()
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(modeLabel, color = colors.muted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TrialTasks.tasks.forEach { task ->
                Text(
                    task.title,
                    modifier = Modifier
                        .border(Hairline, colors.hairline, Capsule)
                        .clickable { onExample(task.id) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    color = colors.ink,
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
internal fun TrialOutput(task: TrialTask, text: String) {
    val colors = cartridgeColors()
    val fields = readableTrialFields(task, text)
    val json = trialJsonText(text)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .border(Hairline, colors.hairline, CardShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (fields == null) {
            Text(trialFailureHint("没有得到可解析的 JSON"), color = colors.muted, fontSize = 13.sp)
        } else {
            fields.forEach { (label, value) ->
                Text("$label  $value", color = colors.ink, fontSize = 14.sp)
            }
            if (json != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("JSON", modifier = Modifier.weight(1f), color = colors.muted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    QuietCopy(json)
                }
            }
        }
    }
}
