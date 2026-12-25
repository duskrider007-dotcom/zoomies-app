package com.example.zoomies.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val NightDashScheme = darkColorScheme(
    primary = SwitchbackPine,
    onPrimary = SwitchbackOnPine,
    primaryContainer = Color(0xFF3A1519),
    onPrimaryContainer = Color(0xFFFFDADB),
    secondary = SwitchbackAccent,
    onSecondary = SwitchbackOnAccent,
    secondaryContainer = SwitchbackBg2,
    onSecondaryContainer = SwitchbackInk,
    tertiary = SwitchbackIce,
    onTertiary = SwitchbackOnAccent,
    background = SwitchbackBg,
    onBackground = SwitchbackInk,
    surface = SwitchbackChip,
    onSurface = SwitchbackInk,
    surfaceVariant = SwitchbackBg2,
    onSurfaceVariant = SwitchbackMuted,
    surfaceTint = Color.Transparent,
    inverseSurface = SwitchbackInk,
    inverseOnSurface = SwitchbackBg,
    inversePrimary = SwitchbackPineDark,
    error = SwitchbackAlert,
    onError = SwitchbackOnAccent,
    errorContainer = Color(0xFF3D2A0E),
    onErrorContainer = SwitchbackAlert,
    outline = SwitchbackLine,
    outlineVariant = SwitchbackLine,
    scrim = Color.Black,
    surfaceBright = Color(0xFF2A2E33),
    surfaceDim = SwitchbackBg,
    surfaceContainerLowest = Color(0xFF0C0D0F),
    surfaceContainerLow = Color(0xFF16181B),
    surfaceContainer = SwitchbackChip,
    surfaceContainerHigh = Color(0xFF22262A),
    surfaceContainerHighest = Color(0xFF2A2E33)
)

@Composable
fun ZoomiesTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = NightDashScheme,
        typography = Typography,
        content = content
    )
}
