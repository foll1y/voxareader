package com.voxareader.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.voxareader.app.data.prefs.ThemeMode

@Immutable
data class VoxaExtendedColors(
    val glassSurface: Color,
    val glassBorder: Color,
    val accentSoft: Color,
    val dimText: Color,
    val bookmark: Color,
    val cardElevated: Color,
)

private val DarkVoxaColors = VoxaExtendedColors(
    glassSurface = Color(0xE00F141D),
    glassBorder = Color(0x2694B3FF),
    accentSoft = Color(0x245EB2FF),
    dimText = Color(0x80D4E0F5),
    bookmark = Color(0xFF56E0C2),
    cardElevated = Color(0xFF161D2A),
)

private val LightVoxaColors = VoxaExtendedColors(
    glassSurface = Color(0xEBFFFFFF),
    glassBorder = Color(0x1F172B4D),
    accentSoft = Color(0x1A146EF5),
    dimText = Color(0x800F172A),
    bookmark = Color(0xFF0D9488),
    cardElevated = Color(0xFFF8FAFE),
)

val LocalVoxaColors = staticCompositionLocalOf { DarkVoxaColors }

val MaterialTheme.voxaColors: VoxaExtendedColors
    @Composable get() = LocalVoxaColors.current

private val DarkColors = darkColorScheme(
    primary = Color(0xFF5EB2FF),
    onPrimary = Color(0xFF041526),
    primaryContainer = Color(0xFF132842),
    onPrimaryContainer = Color(0xFFEEF3FB),
    secondary = Color(0xFF56E0C2),
    onSecondary = Color(0xFF04221C),
    background = Color(0xFF07090D),
    onBackground = Color(0xFFEEF3FB),
    surface = Color(0xFF11161F),
    onSurface = Color(0xFFEEF3FB),
    surfaceVariant = Color(0xFF19212F),
    onSurfaceVariant = Color(0xFF8B9BB4),
    outline = Color(0x2694B3FF),
    outlineVariant = Color(0x2694B3FF),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF146EF5),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF0B254A),
    secondary = Color(0xFF0D9488),
    onSecondary = Color.White,
    background = Color(0xFFF3F6FB),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFEBF1FA),
    onSurfaceVariant = Color(0xFF5B6B84),
    outline = Color(0x1F172B4D),
    outlineVariant = Color(0x1F172B4D),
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
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !useDark
            controller.isAppearanceLightNavigationBars = !useDark
        }
    }
    val extendedColors = if (useDark) DarkVoxaColors else LightVoxaColors
    CompositionLocalProvider(LocalVoxaColors provides extendedColors) {
        MaterialTheme(
            colorScheme = if (useDark) DarkColors else LightColors,
            content = content,
        )
    }
}
