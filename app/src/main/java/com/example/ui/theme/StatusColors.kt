package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * Colours that say "good" and "middling" whatever the accent (the third, "bad", is the scheme's `error`). A password
 * strength drawn in the accent colour means nothing under some accents: with Red, "Strong" was the red of "Weak".
 * Each has a contrast of at least 4.5:1 on the surfaces and cards of the light, dark and AMOLED themes.
 */
object StatusColors {
    /** Strong passwords, a healthy share. */
    val good: Color
        @Composable @ReadOnlyComposable get() = if (isLightTheme()) Color(0xFF1B6E33) else Color(0xFF81C995)

    /** Medium strength, reused passwords: worth a look, not an error. */
    val fair: Color
        @Composable @ReadOnlyComposable get() = if (isLightTheme()) Color(0xFF8A5300) else Color(0xFFFFB95C)

    @Composable
    @ReadOnlyComposable
    private fun isLightTheme(): Boolean = MaterialTheme.colorScheme.background.luminance() > 0.5f
}
