package dev.cartridge.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.cartridgeColors

private val GroupCard = RoundedCornerShape(16.dp)

@Composable
internal fun SettingsGroup(label: String, body: @Composable () -> Unit) {
    val colors = cartridgeColors()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            label,
            modifier = Modifier.padding(start = 12.dp),
            color = colors.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            letterSpacing = 0.8.sp,
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(GroupCard)
                .border(Hairline, colors.hairline, GroupCard)
                .background(colors.surface),
        ) { body() }
    }
}

@Composable
internal fun SettingsRow(
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
internal fun HairlineDivider() {
    val colors = cartridgeColors()
    Box(
        Modifier
            .padding(start = 16.dp)
            .fillMaxWidth()
            .height(Hairline)
            .background(colors.hairline),
    )
}

@Composable
internal fun StatusLamp(on: Boolean) {
    val colors = cartridgeColors()
    Box(Modifier.size(6.dp).background(if (on) colors.signal else colors.muted, CircleShape))
}

@Composable
internal fun CompactAction(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    inverse: Boolean = false,
    tint: Color? = null,
) {
    val colors = cartridgeColors()
    val foreground = when {
        !enabled -> colors.muted
        inverse -> colors.onInverse
        tint != null -> tint
        else -> colors.ink
    }
    Text(
        text = label,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (inverse && enabled) colors.inverse else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        color = foreground,
        fontSize = 13.sp,
    )
}
