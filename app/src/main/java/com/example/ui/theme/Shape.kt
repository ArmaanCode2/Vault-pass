package com.example.ui.theme

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * The app's corner sizes, read as `MaterialTheme.shapes`: extraSmall (4 dp) for small tags, small (8 dp) for fields
 * and tiles inside a card, medium (12 dp) for list rows and buttons, large (16 dp) for cards. Screens take their
 * corners from here, not from a number. extraLarge is left at Material's value: dialogs read it.
 */
val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp)
)

/** The large cards of the lock and details screens, and the editor's category pills (24 dp). */
@Suppress("UnusedReceiverParameter")
val Shapes.largeCard: CornerBasedShape
    get() = RoundedCornerShape(24.dp)
