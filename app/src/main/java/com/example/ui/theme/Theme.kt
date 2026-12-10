package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFA4C8FF),
    onPrimary = Color(0xFF00315F),
    primaryContainer = Color(0xFF004786),
    onPrimaryContainer = Color(0xFFD7E3FF),
    secondary = Color(0xFFFFB4A9),
    onSecondary = Color(0xFF690002),
    secondaryContainer = Color(0xFF930006),
    onSecondaryContainer = Color(0xFFFFDAD6),
    background = Color(0xFF1B1B1F),
    onBackground = Color(0xFFE2E2E6),
    surface = Color(0xFF1B1B1F),
    onSurface = Color(0xFFE2E2E6),
    surfaceVariant = Color(0xFF44474F),
    onSurfaceVariant = Color(0xFFE1E2EC),
    outline = Color(0xFFC4C6D0),
    outlineVariant = Color(0xFF44474F),
    error = Color(0xFFFFB4AB),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF005FB0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD7E3FF),
    onPrimaryContainer = Color(0xFF001B3E),
    secondary = Color(0xFF006874),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF97F0FF),
    onSecondaryContainer = Color(0xFF001F24),
    background = Color(0xFFFDFBFF),
    onBackground = Color(0xFF1B1B1F),
    surface = Color(0xFFFDFBFF),
    onSurface = Color(0xFF1B1B1F),
    surfaceVariant = Color(0xFFF3F3FA),
    onSurfaceVariant = Color(0xFF44474F),
    outline = Color(0xFFE1E2EC),
    outlineVariant = Color(0xFFC4C6D0),
    error = Color(0xFFBA1A1A),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002)
)

// AMOLED: the dark scheme on true black, so the pixels behind the app stay off on OLED screens. Cards,
// dialogs and menus sit a step above black so their edges still show.
private val AmoledColorScheme = DarkColorScheme.copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceVariant = Color(0xFF222226),
    surfaceDim = Color.Black,
    surfaceBright = Color(0xFF2A2A2E),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF101012),
    surfaceContainer = Color(0xFF141416),
    surfaceContainerHigh = Color(0xFF18181B),
    surfaceContainerHighest = Color(0xFF1E1E21)
)

// Each scheme's background, for the theme previews in the Appearance card.
internal val LightThemeBackground: Color get() = LightColorScheme.background
internal val DarkThemeBackground: Color get() = DarkColorScheme.background
internal val AmoledThemeBackground: Color get() = AmoledColorScheme.background

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    /** Dark theme on a pure black background; only used when [darkTheme] is true. */
    amoled: Boolean = false,
    accentColor: AccentColor = AccentColor.BLUE,
    fontSize: FontSize = FontSize.DEFAULT,
    content: @Composable () -> Unit
) {
    val baseColorScheme = when {
        darkTheme && amoled -> AmoledColorScheme
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    val colorScheme = baseColorScheme.copy(
        primary = if (darkTheme) accentColor.darkPrimary else accentColor.lightPrimary,
        primaryContainer = if (darkTheme) accentColor.darkPrimaryContainer else accentColor.lightPrimaryContainer
    )

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val context = view.context
            val window = generateSequence(context) { if (it is android.content.ContextWrapper) it.baseContext else null }
                .filterIsInstance<Activity>()
                .firstOrNull()?.window
            if (window != null) {
                window.statusBarColor = colorScheme.background.toArgb()
                window.navigationBarColor = colorScheme.background.toArgb()
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
                // The app's theme, not the phone's: otherwise dark icons sit on a dark or AMOLED black bar
                // (and on Android 15+ the system's nav bar scrim follows these icons).
                WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    // The app's text size multiplies the phone's font size. Together they stop at 2x (Android's largest font
    // size), so text in fixed-height buttons and headers doesn't overflow.
    val systemFontScale = LocalDensity.current.fontScale
    val textScale = if (fontSize.scale > 1f) minOf(fontSize.scale, maxOf(1f, 2f / systemFontScale)) else fontSize.scale
    // Built once per scale, not on every recomposition.
    val typography = remember(textScale) { Typography.scaled(textScale) }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = typography,
        content = content
    )
}

