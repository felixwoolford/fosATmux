package dev.tmuxremote

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

internal val tmuxGreen = Color(0xFF18B218)
internal val onTmuxGreen = Color(0xFF0D200D)

private val darkColors = darkColorScheme(
    primary = Color(0xFFB6D2FF),
    onPrimary = Color(0xFF172D48),
    primaryContainer = Color(0xFF344B68),
    onPrimaryContainer = Color(0xFFD8E6FF),
    secondaryContainer = Color(0xFF304056),
    onSecondaryContainer = Color(0xFFDBE7F7),
    background = Color(0xFF1A1F27),
    onBackground = Color(0xFFE4E8EE),
    surface = Color(0xFF1A1F27),
    onSurface = Color(0xFFE4E8EE),
    surfaceVariant = Color(0xFF2C3541),
    onSurfaceVariant = Color(0xFFC2CBD8),
    surfaceContainerLowest = Color(0xFF12161C),
    surfaceContainerLow = Color(0xFF1D232C),
    surfaceContainer = Color(0xFF232A34),
    surfaceContainerHigh = Color(0xFF29313D),
    surfaceContainerHighest = Color(0xFF313B49),
    outline = Color(0xFF8996A8),
    outlineVariant = Color(0xFF465262),
)

@Composable
internal fun TmuxRemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColors, content = content)
}
