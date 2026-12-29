package com.local.llm.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColors = darkColorScheme(
    primary = AccentSoft,
    onPrimary = Color(0xFF0B1528),
    secondary = Accent,
    background = DarkSurface,
    surface = DarkSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurface = Color(0xFFE8ECF5),
    onSurfaceVariant = Color(0xFFA6B0C4),
    error = Danger
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF2F6BE0),
    onPrimary = Color.White,
    secondary = Accent,
    background = LightSurface,
    surface = LightSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurface = Color(0xFF1A1F2B),
    onSurfaceVariant = Color(0xFF5C667A),
    error = Danger
)

@Composable
fun LocalLLMTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        content = content
    )
}
