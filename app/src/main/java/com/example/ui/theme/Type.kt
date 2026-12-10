package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp

// Set of Material typography styles to start with
val Typography =
  Typography(
    bodyLarge =
      TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp,
      )
    /* Other default text styles to override
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp
    )
    */
  )

/** A password or other secret shown in clear: fixed-width, so l, I, 1 and O, 0 can be told apart. */
val Typography.secret: TextStyle
  get() = bodyLarge.copy(fontFamily = FontFamily.Monospace, letterSpacing = 0.sp)

/**
 * This typography with every style's size, line height and letter spacing multiplied by [scale] (the app's
 * text size setting). All of the app's text uses these styles, dialogs included.
 */
fun Typography.scaled(scale: Float): Typography {
  if (scale == 1f) return this
  fun TextStyle.scaled() =
    copy(
      fontSize = if (fontSize.isSpecified) fontSize * scale else fontSize,
      lineHeight = if (lineHeight.isSpecified) lineHeight * scale else lineHeight,
      letterSpacing = if (letterSpacing.isSpecified) letterSpacing * scale else letterSpacing,
    )
  return copy(
    displayLarge = displayLarge.scaled(),
    displayMedium = displayMedium.scaled(),
    displaySmall = displaySmall.scaled(),
    headlineLarge = headlineLarge.scaled(),
    headlineMedium = headlineMedium.scaled(),
    headlineSmall = headlineSmall.scaled(),
    titleLarge = titleLarge.scaled(),
    titleMedium = titleMedium.scaled(),
    titleSmall = titleSmall.scaled(),
    bodyLarge = bodyLarge.scaled(),
    bodyMedium = bodyMedium.scaled(),
    bodySmall = bodySmall.scaled(),
    labelLarge = labelLarge.scaled(),
    labelMedium = labelMedium.scaled(),
    labelSmall = labelSmall.scaled(),
  )
}
