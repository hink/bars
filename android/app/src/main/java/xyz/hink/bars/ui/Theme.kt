package xyz.hink.bars.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The desktop app's palette (crates/bars/src/theme.rs).
val Accent = Color(0xFF8A5CFF)
val RecordingRed = Color(0xFFFF5A4E)
val Success = Color(0xFF3DD68C)
val Warning = Color(0xFFF5B84A)

private val Dark = darkColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF2A2140),
    onPrimaryContainer = Color(0xFFB79CFF),
    secondary = Color(0xFFB79CFF),
    background = Color(0xFF0F0F12),
    onBackground = Color(0xFFEDEDF0),
    surface = Color(0xFF0F0F12),
    onSurface = Color(0xFFEDEDF0),
    surfaceVariant = Color(0xFF1E1E24),
    onSurfaceVariant = Color(0xFF9A9AA6),
    surfaceContainerLowest = Color(0xFF0F0F12),
    surfaceContainerLow = Color(0xFF131317),
    surfaceContainer = Color(0xFF17171C),
    surfaceContainerHigh = Color(0xFF1B1B21),
    surfaceContainerHighest = Color(0xFF1E1E24),
    outline = Color(0xFF3A3A44),
    outlineVariant = Color(0xFF26262D),
    error = Color(0xFFFF6369),
)

private val Light = lightColorScheme(
    primary = Color(0xFF7646F5),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEDE6FF),
    onPrimaryContainer = Color(0xFF4B23B8),
    secondary = Color(0xFF7646F5),
    background = Color(0xFFFBFBFC),
    onBackground = Color(0xFF131316),
    surface = Color(0xFFFBFBFC),
    onSurface = Color(0xFF131316),
    surfaceVariant = Color(0xFFF1F1F4),
    onSurfaceVariant = Color(0xFF63636E),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F7F9),
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFF4F4F6),
    surfaceContainerHighest = Color(0xFFF1F1F4),
    outline = Color(0xFFC9C9D1),
    outlineVariant = Color(0xFFE4E4E9),
    error = Color(0xFFD93A40),
)

@Composable
fun BarsTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
