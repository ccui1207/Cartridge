package dev.cartridge.ui.theme

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView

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
        MaterialTheme(colorScheme = if (dark) darkScheme else lightScheme, content = content)
    }
}

private fun ComponentActivity.applyCartridgeBars(dark: Boolean) {
    val lightScrim = 0xFFF6F6F7.toInt()
    val darkScrim = 0xFF0C0C0E.toInt()
    enableEdgeToEdge(
        statusBarStyle = if (dark) {
            SystemBarStyle.dark(darkScrim)
        } else {
            SystemBarStyle.light(lightScrim, darkScrim)
        },
        navigationBarStyle = if (dark) {
            SystemBarStyle.dark(darkScrim)
        } else {
            SystemBarStyle.light(lightScrim, darkScrim)
        },
    )
}

private val lightScheme = lightColorScheme(
    primary = LightPalette.inverse,
    onPrimary = LightPalette.onInverse,
    background = LightPalette.canvas,
    onBackground = LightPalette.ink,
    surface = LightPalette.surface,
    onSurface = LightPalette.ink,
    surfaceVariant = LightPalette.bubble,
    onSurfaceVariant = LightPalette.muted,
    outline = LightPalette.hairline,
    error = LightPalette.ink,
    onError = LightPalette.onInverse,
)

private val darkScheme = darkColorScheme(
    primary = DarkPalette.inverse,
    onPrimary = DarkPalette.onInverse,
    background = DarkPalette.canvas,
    onBackground = DarkPalette.ink,
    surface = DarkPalette.surface,
    onSurface = DarkPalette.ink,
    surfaceVariant = DarkPalette.bubble,
    onSurfaceVariant = DarkPalette.muted,
    outline = DarkPalette.hairline,
    error = DarkPalette.ink,
    onError = DarkPalette.onInverse,
)
