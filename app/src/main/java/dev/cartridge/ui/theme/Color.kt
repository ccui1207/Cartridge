package dev.cartridge.ui.theme

import androidx.compose.ui.graphics.Color

internal data class CartridgePalette(
    val canvas: Color,
    val surface: Color,
    val surfaceMuted: Color,
    val ink: Color,
    val muted: Color,
    val faint: Color,
    val hairline: Color,
    val inverse: Color,
    val onInverse: Color,
    val signal: Color,
    val amber: Color,
    val danger: Color,
) {
    /** Existing call sites keep reading bubble; it now tracks the muted surface token. */
    val bubble: Color get() = surfaceMuted
}

internal val LightPalette = CartridgePalette(
    canvas = Color(0xFFFAFAFA),
    surface = Color(0xFFFFFFFF),
    surfaceMuted = Color(0xFFF3F4F6),
    ink = Color(0xFF111827),
    muted = Color(0xFF6B7280),
    faint = Color(0xFF9CA3AF),
    hairline = Color(0xFFE5E7EB),
    inverse = Color(0xFF111827),
    onInverse = Color(0xFFFFFFFF),
    signal = Color(0xFF059669),
    amber = Color(0xFFD97706),
    danger = Color(0xFFDC2626),
)

internal val ModalScrim = LightPalette.ink.copy(alpha = 0.32f)

internal val DarkPalette = CartridgePalette(
    canvas = Color(0xFF0B0C0E),
    surface = Color(0xFF14161A),
    surfaceMuted = Color(0xFF1C1F26),
    ink = Color(0xFFF3F4F6),
    muted = Color(0xFF9CA3AF),
    faint = Color(0xFF6B7280),
    hairline = Color(0xFF272B35),
    inverse = Color(0xFFF3F4F6),
    onInverse = Color(0xFF111827),
    signal = Color(0xFF34D399),
    amber = Color(0xFFFBBF24),
    danger = Color(0xFFF87171),
)
