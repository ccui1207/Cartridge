package dev.cartridge.ui.theme

import androidx.compose.ui.graphics.Color

internal data class CartridgePalette(
    val canvas: Color,
    val surface: Color,
    val bubble: Color,
    val ink: Color,
    val muted: Color,
    val hairline: Color,
    val inverse: Color,
    val onInverse: Color,
    val signal: Color,
)

internal val LightPalette = CartridgePalette(
    canvas = Color(0xFFF6F6F7),
    surface = Color(0xFFFFFFFF),
    bubble = Color(0xFFEAECEF),
    ink = Color(0xFF111113),
    muted = Color(0xFF6E6E73),
    hairline = Color(0x14000000),
    inverse = Color(0xFF111113),
    onInverse = Color(0xFFFFFFFF),
    signal = Color(0xFF10B981),
)

internal val DarkPalette = CartridgePalette(
    canvas = Color(0xFF0C0C0E),
    surface = Color(0xFF18181B),
    bubble = Color(0xFF27272A),
    ink = Color(0xFFF4F4F5),
    muted = Color(0xFFA1A1AA),
    hairline = Color(0x1AFFFFFF),
    inverse = Color(0xFFF4F4F5),
    onInverse = Color(0xFF0C0C0E),
    signal = Color(0xFF10B981),
)
