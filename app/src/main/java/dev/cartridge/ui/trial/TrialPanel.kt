package dev.cartridge.ui.trial

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.R
import dev.cartridge.ui.markdown.CartridgeMarkdownText
import dev.cartridge.ui.markdown.QuietCopy
import dev.cartridge.ui.theme.CardShape
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.cartridgeColors

@Composable
internal fun TrialOutput(task: TrialTask, text: String, telemetry: String?) {
    val colors = cartridgeColors()
    val fields = readableTrialFields(task, text)
    val json = trialJsonText(text)
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(colors.surface)
            .border(Hairline, colors.hairline, CardShape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(task.title), color = colors.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (fields == null) {
            Text(stringResource(R.string.ui_trial_invalid), color = colors.muted, fontSize = 13.sp)
        } else {
            fields.forEach { (label, value) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(label), modifier = Modifier.weight(0.95f), color = colors.muted, fontSize = 13.sp)
                    Text(value, modifier = Modifier.weight(3f), color = colors.ink, fontSize = 14.sp)
                }
            }
        }
        if (text.isNotBlank()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (expanded) R.string.ui_hide_original else R.string.ui_show_original),
                    modifier = Modifier.weight(1f).clickable(role = Role.Button) { expanded = !expanded }
                        .padding(vertical = 12.dp),
                    color = colors.muted,
                    fontSize = 13.sp,
                )
                if (json != null) QuietCopy(json, Modifier.heightIn(min = 44.dp), label = stringResource(R.string.ui_copy_json))
            }
            if (expanded) CartridgeMarkdownText(text)
        }
        if (!telemetry.isNullOrBlank()) Text(telemetry, color = colors.muted, fontSize = 11.sp)
    }
}
