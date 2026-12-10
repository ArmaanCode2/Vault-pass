package com.example.ui.screens

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Test tag of the title text of [AppTopBar]. */
const val TOP_BAR_TITLE_TAG = "top_bar_title"

/**
 * The top bar of a screen that lays itself out below the status bar (so the bar adds no inset of its own): the
 * screen's title with an optional icon, the way back or close ([navigationIcon]; the four tab screens have none)
 * and its actions. Title and icon are in the accent colour, as on the Vault and Security tabs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppTopBar(
    title: String,
    modifier: Modifier = Modifier,
    titleIcon: ImageVector? = null,
    titleColor: Color = MaterialTheme.colorScheme.primary,
    /** Told whether the title is cut off (it has one line), so a screen can show a long one in full elsewhere. */
    onTitleCutOff: ((Boolean) -> Unit)? = null,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {}
) {
    TopAppBar(
        title = {
            // In a row: the title slot stacks what it is given, which put the icon on top of the text.
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (titleIcon != null) {
                    Icon(titleIcon, contentDescription = null, tint = titleColor)
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.Bold,
                    color = titleColor,
                    // Shortened with "…" (that is not an overflow to the layout, which made room with the dots).
                    onTextLayout = { onTitleCutOff?.invoke(it.lineCount > 0 && it.isLineEllipsized(it.lineCount - 1)) },
                    modifier = Modifier.testTag(TOP_BAR_TITLE_TAG)
                )
            }
        },
        modifier = modifier,
        navigationIcon = navigationIcon,
        actions = actions,
        windowInsets = WindowInsets(0, 0, 0, 0),
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            scrolledContainerColor = MaterialTheme.colorScheme.background
        )
    )
}
