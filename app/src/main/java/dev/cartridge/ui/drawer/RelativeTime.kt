package dev.cartridge.ui.drawer

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.cartridge.R

@Composable
internal fun relativeTime(updatedAt: Long, now: Long): String {
    val minutes = ((now - updatedAt).coerceAtLeast(0L)) / 60_000L
    return when {
        minutes < 1L -> stringResource(R.string.ui_now)
        minutes < 60L -> stringResource(R.string.ui_minutes, minutes)
        minutes < 60L * 24L -> stringResource(R.string.ui_hours, minutes / 60L)
        else -> stringResource(R.string.ui_days, minutes / (60L * 24L))
    }
}
