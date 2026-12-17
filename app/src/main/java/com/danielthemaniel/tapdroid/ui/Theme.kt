package com.danielthemaniel.tapdroid.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val scheme = darkColorScheme(
    primary = Color(0xFF4FC3F7),
    onPrimary = Color(0xFF00222E),
    primaryContainer = Color(0xFF0D3A4A),
    onPrimaryContainer = Color(0xFFCDEFFF),
    secondary = Color(0xFF9CCC65),
    tertiary = Color(0xFFFFB74D),
    error = Color(0xFFEF5350),
    background = Color(0xFF101318),
    surface = Color(0xFF101318),
    surfaceVariant = Color(0xFF1C2129),
    surfaceContainer = Color(0xFF181C23),
    surfaceContainerHigh = Color(0xFF1F242C),
    surfaceContainerHighest = Color(0xFF262C35),
    onSurface = Color(0xFFE3E6EA),
    onSurfaceVariant = Color(0xFFA9B0BA),
    outline = Color(0xFF3A414B),
)

@Composable
fun TapDroidTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
