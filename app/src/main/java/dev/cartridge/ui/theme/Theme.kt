package dev.cartridge.ui.theme

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp

private val LocalCartridgeColors = staticCompositionLocalOf { LightPalette }

@Composable
internal fun cartridgeColors(): CartridgePalette = LocalCartridgeColors.current

@Composable
fun CartridgeTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val palette = if (dark) DarkPalette else LightPalette
    val view = LocalView.current
    if (!view.isInEditMode) {
        val activity = view.context as? ComponentActivity
        SideEffect { activity?.let { it.applyCartridgeBars(dark) } }
    }
    CompositionLocalProvider(LocalCartridgeColors provides palette) {
        MaterialTheme(
            colorScheme = if (dark) darkScheme else lightScheme,
            typography = cartridgeTypography,
            shapes = cartridgeShapes,
            content = content,
        )
    }
}

private fun ComponentActivity.applyCartridgeBars(dark: Boolean) {
    val bar = if (dark) 0xFF0B0C0E.toInt() else 0xFFFAFAFA.toInt()
    enableEdgeToEdge(
        statusBarStyle = if (dark) SystemBarStyle.dark(bar) else SystemBarStyle.light(bar, bar),
        navigationBarStyle = if (dark) SystemBarStyle.dark(bar) else SystemBarStyle.light(bar, bar),
    )
    if (Build.VERSION.SDK_INT >= 29) {
        window.isNavigationBarContrastEnforced = false
    }
}

private val cartridgeShapes = Shapes(
    extraSmall = Tag,
    small = CodeBlockShape,
    medium = CardShape,
    large = Capsule,
    extraLarge = Pill,
)

private val cartridgeTypography = Typography(
    bodyLarge = AiBody,
    bodyMedium = AiBody,
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = MonoMeta,
)

private val lightScheme = lightColorScheme(
    primary = LightPalette.inverse,
    onPrimary = LightPalette.onInverse,
    background = LightPalette.canvas,
    onBackground = LightPalette.ink,
    surface = LightPalette.surface,
    onSurface = LightPalette.ink,
    surfaceVariant = LightPalette.surfaceMuted,
    onSurfaceVariant = LightPalette.muted,
    surfaceTint = Color.Transparent,
    outline = LightPalette.hairline,
    outlineVariant = LightPalette.hairline,
    error = LightPalette.danger,
    onError = LightPalette.onInverse,
)

private val darkScheme = darkColorScheme(
    primary = DarkPalette.inverse,
    onPrimary = DarkPalette.onInverse,
    background = DarkPalette.canvas,
    onBackground = DarkPalette.ink,
    surface = DarkPalette.surface,
    onSurface = DarkPalette.ink,
    surfaceVariant = DarkPalette.surfaceMuted,
    onSurfaceVariant = DarkPalette.muted,
    surfaceTint = Color.Transparent,
    outline = DarkPalette.hairline,
    outlineVariant = DarkPalette.hairline,
    error = DarkPalette.danger,
    onError = DarkPalette.onInverse,
)
