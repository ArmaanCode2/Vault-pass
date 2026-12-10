package com.example.ui.theme

/** The app's text size, from 85% to 130%, applied on top of the phone's own font size. */
enum class FontSize(val title: String, val scale: Float) {
    SMALL("Small", 0.85f),
    DEFAULT("Default", 1f),
    LARGE("Large", 1.15f),
    LARGEST("Largest", 1.3f);

    companion object {
        /** The stored name; a missing or unknown one reads as DEFAULT. */
        fun fromName(name: String?): FontSize = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}
