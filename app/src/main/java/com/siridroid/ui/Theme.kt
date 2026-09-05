package com.siridroid.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val SiriColorScheme = darkColorScheme(
    primary = Color(0xFF4FC3F7),
    onPrimary = Color.Black,
    secondary = Color(0xFF80DEEA),
    onSecondary = Color.Black,
    background = Color(0xFF0B1020),
    onBackground = Color(0xFFE8EEF7),
    surface = Color(0xFF111A2E),
    onSurface = Color(0xFFE8EEF7),
    surfaceVariant = Color(0xFF1A2540),
    onSurfaceVariant = Color(0xFFAAB6CF),
    error = Color(0xFFFF8A80),
    onError = Color.Black,
)

@Composable
fun SiriDroidTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) SiriColorScheme else SiriColorScheme,
        content = content,
    )
}