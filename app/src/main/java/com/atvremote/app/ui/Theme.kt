package com.atvremote.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** Central palette for the remote's dark, glassy TV-lounge look. */
object Palette {
    val Bg = Color(0xFF070B14)
    val BgSoft = Color(0xFF0B1220)
    val Surface = Color(0xFF101A2E)
    val SurfaceRaised = Color(0xFF16223C)
    val SurfaceKey = Color(0xFF1B2947)
    val Stroke = Color(0x1AE8EEF9)      // white @ ~10%
    val StrokeStrong = Color(0x33E8EEF9) // white @ ~20%
    val TextPrimary = Color(0xFFE8EEF9)
    val TextSecondary = Color(0xFF93A4BE)
    val Accent = Color(0xFF22D3EE)      // cyan
    val Accent2 = Color(0xFF8B5CF6)     // violet
    val Success = Color(0xFF34D399)
    val Warning = Color(0xFFFBBF24)
    val Danger = Color(0xFFFB7185)

    /** Signature cyan→violet gradient used for primary actions and the OK button. */
    val AccentGradient: Brush = Brush.linearGradient(listOf(Accent, Accent2))

    /** Page background: deep navy fading to a slightly lighter floor. */
    val PageGradient: Brush = Brush.verticalGradient(
        listOf(Color(0xFF070B14), Color(0xFF0B1424), Color(0xFF070B14))
    )
}

private val RemoteColorScheme = darkColorScheme(
    primary = Palette.Accent,
    onPrimary = Color(0xFF06222B),
    secondary = Palette.Accent2,
    onSecondary = Color.White,
    background = Palette.Bg,
    onBackground = Palette.TextPrimary,
    surface = Palette.Surface,
    onSurface = Palette.TextPrimary,
    surfaceVariant = Palette.SurfaceRaised,
    onSurfaceVariant = Palette.TextSecondary,
    outline = Palette.StrokeStrong,
    error = Palette.Danger,
    onError = Color.White
)

@Composable
fun AtvRemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = RemoteColorScheme, content = content)
}
