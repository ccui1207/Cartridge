package dev.cartridge.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.ui.theme.CardShape
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.Pill
import dev.cartridge.ui.theme.Tag
import dev.cartridge.ui.theme.cartridgeColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun SettingsSectionCard(eyebrow: String, body: @Composable () -> Unit) {
    val colors = cartridgeColors()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            eyebrow.uppercase(Locale.US),
            modifier = Modifier.padding(start = 12.dp),
            color = colors.muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            letterSpacing = 0.8.sp,
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .border(Hairline, colors.hairline, CardShape)
                .background(colors.surface),
        ) { body() }
    }
}

@Composable
internal fun SettingsGroup(label: String, body: @Composable () -> Unit) {
    SettingsSectionCard(label, body)
}

@Composable
internal fun <T> CartridgeSegmentedControl(
    options: List<Pair<String, T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: (T) -> Boolean = { true },
) {
    val colors = cartridgeColors()
    Row(
        modifier
            .fillMaxWidth()
            .height(36.dp)
            .selectableGroup()
            .clip(Pill)
            .border(Hairline, colors.hairline, Pill)
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { (label, value) ->
            val on = value == selected
            val can = enabled(value)
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(Pill)
                    .background(
                        when {
                            on && can -> colors.inverse
                            on -> colors.surfaceMuted
                            else -> Color.Transparent
                        },
                    )
                    .selectable(selected = on, enabled = can, role = Role.RadioButton) { onSelect(value) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = when {
                        on && can -> colors.onInverse
                        !can -> colors.faint
                        else -> colors.muted
                    },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun HardwareSliderRow(
    label: String,
    value: Int,
    choices: IntArray,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    val colors = cartridgeColors()
    val snapped = choices.minByOrNull { abs(it - value) } ?: value
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = colors.muted, fontSize = 13.sp)
        if (choices.size >= 2) {
            Slider(
                value = snapped.toFloat(),
                onValueChange = { raw ->
                    val choice = snapChoice(raw, choices)
                    if (choice != snapped) onSelect(choice)
                },
                valueRange = choices.first().toFloat()..choices.last().toFloat(),
                steps = choices.size - 2,
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
                colors = SliderDefaults.colors(
                    thumbColor = colors.ink,
                    activeTrackColor = colors.ink,
                    inactiveTrackColor = colors.hairline,
                    activeTickColor = colors.surface,
                    inactiveTickColor = colors.faint,
                    disabledThumbColor = colors.faint,
                    disabledActiveTrackColor = colors.faint,
                    disabledInactiveTrackColor = colors.hairline,
                    disabledActiveTickColor = colors.surface,
                    disabledInactiveTickColor = colors.faint,
                ),
            )
        } else {
            Box(Modifier.weight(1f))
        }
        Box(
            Modifier
                .width(48.dp)
                .height(28.dp)
                .border(Hairline, colors.hairline, Tag),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                snapped.toString(),
                color = colors.ink,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun snapChoice(raw: Float, choices: IntArray): Int {
    val rounded = raw.roundToInt()
    var best = choices[0]
    var bestDistance = abs(rounded - best)
    for (choice in choices) {
        val distance = abs(rounded - choice)
        if (distance < bestDistance) {
            best = choice
            bestDistance = distance
        }
    }
    return best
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
