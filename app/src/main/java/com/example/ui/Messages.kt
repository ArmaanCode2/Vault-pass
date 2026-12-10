package com.example.ui

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * How a screen tells the user something short ("Saved", "The import failed"). Inside the main app [VaultApp]
 * provides a snackbar here, so the message sits above the navigation bar and survives a change of screen. A screen
 * shown without that shell (the autofill screens, a test) has nothing provided and falls back to a toast.
 */
val LocalShowMessage = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** The message function for this screen: the shell's snackbar when there is one, else a toast. */
@Composable
fun rememberShowMessage(): (String) -> Unit {
    val provided = LocalShowMessage.current
    val context = LocalContext.current.applicationContext
    return remember(provided, context) {
        provided ?: { message -> Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }
}
