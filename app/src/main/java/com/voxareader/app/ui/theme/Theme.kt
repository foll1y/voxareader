package com.voxareader.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.voxareader.app.data.prefs.ThemeMode

private val DarkColors = darkColorScheme(
    primary = Color(0xFF82B1FF),
    onPrimary = Color(0xFF0A2444),
    primaryContainer = Color(0xFF1A3A63),
    onPrimaryContainer = Color(0xFFD6E4FF),
    secondary = Color(0xFF80CBC4),
    background = Color(0xFF0E1116),
    onBackground = Color(0xFFE6EBF2),
    surface = Color(0xFF161B22),
    onSurface = Color(0xFFE6EBF2),
    surfaceVariant = Color(0xFF212833),
    onSurfaceVariant = Color(0xFFABB6C6),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1B4F8A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE9FA),
    onPrimaryContainer = Color(0xFF0C2B4E),
    secondary = Color(0xFF00796B),
    background = Color(0xFFF7F8FA),
    onBackground = Color(0xFF181C22),
    surface = Color.White,
    onSurface = Color(0xFF181C22),
    surfaceVariant = Color(0xFFEBEEF3),
    onSurfaceVariant = Color(0xFF4F5969),
)

@Composable
fun VoxaReaderTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    MaterialTheme(
        colorScheme = if (useDark) DarkColors else LightColors,
        content = content,
    )
}
