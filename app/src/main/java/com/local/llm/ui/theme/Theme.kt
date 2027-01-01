package com.local.llm.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkColors = darkColorScheme(
    primary = AccentSoft,
    onPrimary = Color(0xFF081226),
    primaryContainer = Color(0xFF263A6E),
    onPrimaryContainer = Color(0xFFDCE6FF),
    secondary = Color(0xFF4FD8EC),
    onSecondary = Color(0xFF04222A),
    secondaryContainer = Color(0xFF123A45),
    onSecondaryContainer = Color(0xFFC9F5FD),
    tertiary = Color(0xFFB79CFF),
    onTertiary = Color(0xFF1B0F45),
    background = DarkSurface,
    onBackground = Color(0xFFE9EEF9),
    surface = DarkSurface,
    onSurface = Color(0xFFE9EEF9),
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = Color(0xFF9AA6BE),
    surfaceContainerLowest = Color(0xFF070A12),
    surfaceContainerLow = Color(0xFF0E131F),
    surfaceContainer = Color(0xFF121828),
    surfaceContainerHigh = Color(0xFF1A2132),
    surfaceContainerHighest = Color(0xFF20293C),
    outline = Color(0xFF2B354B),
    outlineVariant = Color(0xFF222B3D),
    error = Danger,
    onError = Color(0xFF2A0509)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF3B63E8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE6FF),
    onPrimaryContainer = Color(0xFF11224F),
    secondary = Color(0xFF0E93AC),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC9F2FA),
    onSecondaryContainer = Color(0xFF052A33),
    tertiary = Color(0xFF6D4FE0),
    onTertiary = Color.White,
    background = LightSurface,
    onBackground = Color(0xFF131826),
    surface = LightSurface,
    onSurface = Color(0xFF131826),
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = Color(0xFF5D6880),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF0F4FB),
    surfaceContainer = Color(0xFFEEF2FA),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFFFFFFF),
    outline = Color(0xFFC9D2E3),
    outlineVariant = Color(0xFFE1E7F2),
    error = Color(0xFFD9485A),
    onError = Color.White
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun LocalLLMTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
