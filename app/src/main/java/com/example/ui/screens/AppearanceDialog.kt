package com.example.ui.screens

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.AccentColor
import com.example.ui.theme.AmoledThemeBackground
import com.example.ui.theme.DarkThemeBackground
import com.example.ui.theme.FontSize
import com.example.ui.theme.LightThemeBackground

/** The stored theme modes (SettingsRepository.THEME_MODE), in the order the card lists them. */
private val THEME_MODES = listOf(0, 1, 2, 3)

/** The name of a stored theme mode; an unknown value is shown as System Default, which is how it's applied. */
@Composable
fun themeModeLabel(themeMode: Int): String = stringResource(
    when (themeMode) {
        1 -> R.string.appearance_theme_light
        2 -> R.string.appearance_theme_dark
        3 -> R.string.appearance_theme_amoled
        else -> R.string.appearance_theme_system
    }
)

// Ease-out: the selection ring settles instead of snapping.
private val SelectionEasing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

/**
 * The Appearance card. Each choice is passed on the moment it's tapped, and the caller saves it right away,
 * so the app (this card included) changes at once; Close only closes it.
 */
@Composable
fun AppearanceDialog(
    themeMode: Int,
    accentColor: AccentColor,
    fontSize: FontSize,
    onThemeModeChange: (Int) -> Unit,
    onAccentColorChange: (AccentColor) -> Unit,
    onFontSizeChange: (FontSize) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.appearance_title)) },
        text = {
            AppearanceOptions(
                themeMode = themeMode,
                accentColor = accentColor,
                fontSize = fontSize,
                onThemeModeChange = onThemeModeChange,
                onAccentColorChange = onAccentColorChange,
                onFontSizeChange = onFontSizeChange
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        }
    )
}

/** The card's content: theme, accent color and text size. Scrolls when the screen is short or the text large. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceOptions(
    themeMode: Int,
    accentColor: AccentColor,
    fontSize: FontSize,
    onThemeModeChange: (Int) -> Unit,
    onAccentColorChange: (AccentColor) -> Unit,
    onFontSizeChange: (FontSize) -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedMode = themeMode.takeIf { it in THEME_MODES } ?: 0
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeading(stringResource(R.string.settings_theme))
            Column(modifier = Modifier.selectableGroup()) {
                THEME_MODES.forEach { mode ->
                    ThemeModeRow(
                        themeMode = mode,
                        selected = mode == selectedMode,
                        onClick = { onThemeModeChange(mode) }
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeading(stringResource(R.string.settings_accent_color), value = accentColor.title)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                AccentColor.entries.forEach { accent ->
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        AccentSwatch(
                            color = if (isDark) accent.darkPrimary else accent.lightPrimary,
                            name = accent.title,
                            selected = accent == accentColor,
                            onClick = { onAccentColorChange(accent) }
                        )
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeading(stringResource(R.string.settings_text_size), value = fontSize.title)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                FontSize.entries.forEachIndexed { index, size ->
                    SegmentedButton(
                        selected = size == fontSize,
                        onClick = { onFontSizeChange(size) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = FontSize.entries.size),
                        modifier = Modifier.semantics { contentDescription = size.title },
                        // The accent, like the selected theme row: the schemes' secondary colors (cyan, dark red)
                        // clash with it, and a surface fill shows as black boxes on the AMOLED card.
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            activeContentColor = MaterialTheme.colorScheme.primary,
                            inactiveContainerColor = Color.Transparent
                        ),
                        // No check mark: the size's name is shown above, and the glyph needs the width.
                        icon = {}
                    ) {
                        // A fixed size per option, so the four glyphs show the steps whatever is selected.
                        Text("A", fontSize = (14 * size.scale).sp, modifier = Modifier.clearAndSetSemantics {})
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeading(title: String, value: String? = null) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() }
        )
        if (value != null) {
            Spacer(modifier = Modifier.width(12.dp))
            Text(text = value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** A row like the other pickers in Settings: radio button, name, and a swatch of the theme's background. */
@Composable
private fun ThemeModeRow(themeMode: Int, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            // Tinted with the accent: a gray step barely shows on the AMOLED dialog.
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // The row is the control; the button only shows the state.
        RadioButton(selected = selected, onClick = null)
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(themeModeLabel(themeMode), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            if (themeMode == 3) {
                Text(
                    stringResource(R.string.appearance_theme_amoled_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        ThemeSwatch(themeMode)
    }
}

/** The background the mode paints; System shows light and dark halves. */
@Composable
private fun ThemeSwatch(themeMode: Int) {
    Row(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f), CircleShape)
    ) {
        when (themeMode) {
            1 -> Box(modifier = Modifier.fillMaxSize().background(LightThemeBackground))
            2 -> Box(modifier = Modifier.fillMaxSize().background(DarkThemeBackground))
            3 -> Box(modifier = Modifier.fillMaxSize().background(AmoledThemeBackground))
            else -> {
                Box(modifier = Modifier.weight(1f).fillMaxHeight().background(LightThemeBackground))
                Box(modifier = Modifier.weight(1f).fillMaxHeight().background(DarkThemeBackground))
            }
        }
    }
}

/** One accent color circle. The selected one carries a check and a ring, so the choice doesn't rest on color alone. */
@Composable
private fun AccentSwatch(color: Color, name: String, selected: Boolean, onClick: () -> Unit) {
    val shown by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(durationMillis = 150, easing = SelectionEasing),
        label = "accentSelection"
    )
    val checkColor = if (color.luminance() > 0.4f) Color(0xFF1B1B1F) else Color.White
    val ringColor = MaterialTheme.colorScheme.onSurface

    Box(
        modifier = Modifier
            // 48dp touch target, smaller only if five don't fit across.
            .widthIn(max = 48.dp)
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center
    ) {
        // Read in the draw phase only, so the 150 ms change redraws without recomposing.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = shown
                    scaleX = 0.85f + 0.15f * shown
                    scaleY = 0.85f + 0.15f * shown
                }
                .border(2.dp, ringColor, CircleShape)
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(5.dp)
                .clip(CircleShape)
                .background(color),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.Check,
                contentDescription = null,
                tint = checkColor,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer {
                        alpha = shown
                        scaleX = 0.6f + 0.4f * shown
                        scaleY = 0.6f + 0.4f * shown
                    }
            )
        }
    }
}
