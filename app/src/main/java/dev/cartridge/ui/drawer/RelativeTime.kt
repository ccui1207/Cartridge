package dev.cartridge.ui.drawer

internal fun relativeTime(updatedAt: Long, now: Long): String {
    val minutes = ((now - updatedAt).coerceAtLeast(0L)) / 60_000L
    return when {
        minutes < 1L -> "刚刚"
        minutes < 60L -> "${minutes}m"
        minutes < 60L * 24L -> "${minutes / 60L}h"
        else -> "${minutes / (60L * 24L)}d"
    }
}
