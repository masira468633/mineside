package com.masira.mineside.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val MineSideColors = darkColorScheme(
    primary = Color(0xFF4ADE80),
    onPrimary = Color(0xFF04220F),
    primaryContainer = Color(0xFF14532D),
    onPrimaryContainer = Color(0xFFBBF7D0),
    secondary = Color(0xFF38BDF8),
    onSecondary = Color(0xFF04202E),
    secondaryContainer = Color(0xFF0C4A6E),
    onSecondaryContainer = Color(0xFFBAE6FD),
    tertiary = Color(0xFFFBBF24),
    onTertiary = Color(0xFF2B1D00),
    tertiaryContainer = Color(0xFF4A3300),
    onTertiaryContainer = Color(0xFFFDE68A),
    background = Color(0xFF0D1014),
    onBackground = Color(0xFFE5E7EB),
    surface = Color(0xFF141920),
    onSurface = Color(0xFFE5E7EB),
    surfaceVariant = Color(0xFF1E2630),
    onSurfaceVariant = Color(0xFF9CA3AF),
    outline = Color(0xFF3A4452),
    outlineVariant = Color(0xFF28313C),
    error = Color(0xFFF87171),
    onError = Color(0xFF3B0808),
    errorContainer = Color(0xFF5B1515),
    onErrorContainer = Color(0xFFFECACA),
    surfaceContainerLow = Color(0xFF12171E),
    surfaceContainer = Color(0xFF171D25),
    surfaceContainerHigh = Color(0xFF1C232D),
    surfaceContainerHighest = Color(0xFF222A36),
)

@Composable
fun MineSideTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = MineSideColors, content = content)
}
