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

// The neutral roles of each scheme: surfaces, text on them, outlines and errors. The roles that carry colour
// (primary, secondary, tertiary and their containers) come from the chosen accent, see withAccent() below.
// Every role a Material component reads is set here: one left out falls back to Material's purple-grey baseline,
// which is what dialogs, menus and the search view used to show.
private val DarkColorScheme = darkColorScheme(
    background = Color(0xFF1B1B1F),
    onBackground = Color(0xFFE2E2E6),
    surface = Color(0xFF1B1B1F),
    onSurface = Color(0xFFE2E2E6),
    surfaceVariant = Color(0xFF44474F),
    onSurfaceVariant = Color(0xFFE1E2EC),
    surfaceDim = Color(0xFF131316),
    surfaceBright = Color(0xFF39393E),
    surfaceContainerLowest = Color(0xFF0E0E11),
    surfaceContainerLow = Color(0xFF1B1B1F),
    surfaceContainer = Color(0xFF1F1F23),
    surfaceContainerHigh = Color(0xFF2A2A2F),
    surfaceContainerHighest = Color(0xFF35353A),
    inverseSurface = Color(0xFFE2E2E6),
    inverseOnSurface = Color(0xFF303034),
    // Field and button borders: 5.4:1 on the surface (the first value, #C4C6D0, was as bright as text).
    outline = Color(0xFF8E9099),
    outlineVariant = Color(0xFF44474F),
    scrim = Color.Black,
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6)
)

private val LightColorScheme = lightColorScheme(
    background = Color(0xFFFDFBFF),
    onBackground = Color(0xFF1B1B1F),
    surface = Color(0xFFFDFBFF),
    onSurface = Color(0xFF1B1B1F),
    surfaceVariant = Color(0xFFF3F3FA),
    onSurfaceVariant = Color(0xFF44474F),
    surfaceDim = Color(0xFFDCDCE2),
    surfaceBright = Color(0xFFFDFBFF),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8F8FD),
    surfaceContainer = Color(0xFFF3F3FA),
    surfaceContainerHigh = Color(0xFFEDEDF4),
    surfaceContainerHighest = Color(0xFFE7E8EE),
    inverseSurface = Color(0xFF303034),
    inverseOnSurface = Color(0xFFF2F0F4),
    // Field and button borders: 4.4:1 on the surface (the first value, #E1E2EC, could hardly be seen).
    outline = Color(0xFF74777F),
    outlineVariant = Color(0xFFC4C6D0),
    scrim = Color.Black,
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002)
)

/** [this] with the roles of [accent] for the light or dark scheme. */
private fun androidx.compose.material3.ColorScheme.withAccent(accent: AccentRoles) = copy(
    primary = accent.primary,
    onPrimary = accent.onPrimary,
    primaryContainer = accent.primaryContainer,
    onPrimaryContainer = accent.onPrimaryContainer,
    secondary = accent.secondary,
    onSecondary = accent.onSecondary,
    secondaryContainer = accent.secondaryContainer,
    onSecondaryContainer = accent.onSecondaryContainer,
    tertiary = accent.tertiary,
    onTertiary = accent.onTertiary,
    tertiaryContainer = accent.tertiaryContainer,
    onTertiaryContainer = accent.onTertiaryContainer,
    inversePrimary = accent.inversePrimary,
    surfaceTint = accent.primary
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

    val colorScheme = remember(baseColorScheme, accentColor, darkTheme) {
        baseColorScheme.withAccent(if (darkTheme) accentColor.dark else accentColor.light)
    }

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
        shapes = AppShapes,
        content = content
    )
}

