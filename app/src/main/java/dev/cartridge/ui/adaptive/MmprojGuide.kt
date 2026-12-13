package dev.cartridge.ui.adaptive

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.R
import dev.cartridge.ui.settings.CompactAction
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.cartridgeColors

private val Guide = RoundedCornerShape(12.dp)

@Composable
internal fun MmprojGuide(
    offerDownload: Boolean,
    onDownload: () -> Unit,
    onBind: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = cartridgeColors()
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .border(Hairline, colors.hairline, Guide)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.ui_projection_hint),
            modifier = Modifier.weight(1f),
            color = colors.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
        )
        if (offerDownload) {
            CompactAction(stringResource(R.string.ui_download), enabled = true, inverse = true, onClick = onDownload)
        }
        CompactAction(stringResource(R.string.ui_attach), enabled = true, onClick = onBind)
    }
}
