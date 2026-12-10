package com.example.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * The colour roles that follow the chosen accent, for one of the light or dark schemes. The primary colours are
 * the accent itself; secondary is the same hue with little colour and tertiary a neighbouring hue, so selected
 * tabs, chips and tinted icons match the accent instead of a fixed teal or red.
 */
data class AccentRoles(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val inversePrimary: Color
)

/**
 * The accent colours of the Appearance card. The constant names are stored in the settings. Each on-colour has a
 * contrast of at least 4.5:1 on its colour, and primary, secondary and tertiary have it on every surface of the
 * light, dark and AMOLED themes (background, cards, dialogs). The light Green and Orange primaries are darker than
 * their first versions (#1E8E3E, #D95D1E) for that.
 */
enum class AccentColor(val title: String, val light: AccentRoles, val dark: AccentRoles) {
    BLUE(
        "Blue",
        light = AccentRoles(
            primary = Color(0xFF005FB0),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFD7E3FF),
            onPrimaryContainer = Color(0xFF002042),
            secondary = Color(0xFF535E7B),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFDAE2FD),
            onSecondaryContainer = Color(0xFF1A2337),
            tertiary = Color(0xFF814E6F),
            onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFFFD7EF),
            onTertiaryContainer = Color(0xFF38192E),
            inversePrimary = Color(0xFFA4C8FF),
        ),
        dark = AccentRoles(
            primary = Color(0xFFA4C8FF),
            onPrimary = Color(0xFF00315F),
            primaryContainer = Color(0xFF004786),
            onPrimaryContainer = Color(0xFFE4EBFF),
            secondary = Color(0xFFBEC6E0),
            onSecondary = Color(0xFF273044),
            secondaryContainer = Color(0xFF3C465F),
            onSecondaryContainer = Color(0xFFDBE2F9),
            tertiary = Color(0xFFE7BAD5),
            onTertiary = Color(0xFF48243C),
            tertiaryContainer = Color(0xFF603B53),
            onTertiaryContainer = Color(0xFFFED8EF),
            inversePrimary = Color(0xFF005FB0),
        )
    ),
    RED(
        "Red",
        light = AccentRoles(
            primary = Color(0xFFB3261E),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFF9DEDC),
            onPrimaryContainer = Color(0xFF420B00),
            secondary = Color(0xFF7B554E),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFFEDBD3),
            onSecondaryContainer = Color(0xFF361D19),
            tertiary = Color(0xFF685F30),
            onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFEDE2BD),
            onTertiaryContainer = Color(0xFF292402),
            inversePrimary = Color(0xFFF2B8B5),
        ),
        dark = AccentRoles(
            primary = Color(0xFFF2B8B5),
            onPrimary = Color(0xFF630F09),
            primaryContainer = Color(0xFF8C1D18),
            onPrimaryContainer = Color(0xFFFFE5E0),
            secondary = Color(0xFFE2BFB7),
            onSecondary = Color(0xFF442A25),
            secondaryContainer = Color(0xFF5E3F39),
            onSecondaryContainer = Color(0xFFFBDCD5),
            tertiary = Color(0xFFD2C69E),
            onTertiary = Color(0xFF36310F),
            tertiaryContainer = Color(0xFF4E4724),
            onTertiaryContainer = Color(0xFFECE2C0),
            inversePrimary = Color(0xFFB3261E),
        )
    ),
    GREEN(
        "Green",
        light = AccentRoles(
            primary = Color(0xFF00782E),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFE6F4EA),
            onPrimaryContainer = Color(0xFF002604),
            secondary = Color(0xFF4B654D),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFD2E8D3),
            onSecondaryContainer = Color(0xFF162818),
            tertiary = Color(0xFF00696F),
            onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFB0EDF2),
            onTertiaryContainer = Color(0xFF00292B),
            inversePrimary = Color(0xFF81C995),
        ),
        dark = AccentRoles(
            primary = Color(0xFF81C995),
            onPrimary = Color(0xFF003912),
            primaryContainer = Color(0xFF137333),
            onPrimaryContainer = Color(0xFFDAF1DB),
            secondary = Color(0xFFB6CCB7),
            onSecondary = Color(0xFF233524),
            secondaryContainer = Color(0xFF364C38),
            onSecondaryContainer = Color(0xFFD4E8D5),
            tertiary = Color(0xFF8ED2D7),
            onTertiary = Color(0xFF00373A),
            tertiaryContainer = Color(0xFF004F54),
            onTertiaryContainer = Color(0xFFB6ECF0),
            inversePrimary = Color(0xFF00782E),
        )
    ),
    PURPLE(
        "Purple",
        light = AccentRoles(
            primary = Color(0xFF6750A4),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFEADDFF),
            onPrimaryContainer = Color(0xFF21154D),
            secondary = Color(0xFF645A76),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFE8DEF8),
            onSecondaryContainer = Color(0xFF272034),
            tertiary = Color(0xFF894C5B),
            onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFFFD9E1),
            onTertiaryContainer = Color(0xFF3D1722),
            inversePrimary = Color(0xFFD0BCFF),
        ),
        dark = AccentRoles(
            primary = Color(0xFFD0BCFF),
            onPrimary = Color(0xFF342467),
            primaryContainer = Color(0xFF4F378B),
            onPrimaryContainer = Color(0xFFF0E7FF),
            secondary = Color(0xFFCCC2DC),
            onSecondary = Color(0xFF342D41),
            secondaryContainer = Color(0xFF4B435B),
            onSecondaryContainer = Color(0xFFE7DFF5),
            tertiary = Color(0xFFF0B8C4),
            onTertiary = Color(0xFF4E222E),
            tertiaryContainer = Color(0xFF673944),
            onTertiaryContainer = Color(0xFFFFD9E1),
            inversePrimary = Color(0xFF6750A4),
        )
    ),
    ORANGE(
        "Orange",
        light = AccentRoles(
            primary = Color(0xFFB74200),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFFFDBCF),
            onPrimaryContainer = Color(0xFF381600),
            secondary = Color(0xFF785748),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFFCDCCE),
            onSecondaryContainer = Color(0xFF341F15),
            tertiary = Color(0xFF5D6232),
            onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFE3E5BF),
            onTertiaryContainer = Color(0xFF232604),
            inversePrimary = Color(0xFFFFB598),
        ),
        dark = AccentRoles(
            primary = Color(0xFFFFB598),
            onPrimary = Color(0xFF571F00),
            primaryContainer = Color(0xFF8C2C00),
            onPrimaryContainer = Color(0xFFFFE6DB),
            secondary = Color(0xFFDFC0B3),
            onSecondary = Color(0xFF412B21),
            secondaryContainer = Color(0xFF5C4034),
            onSecondaryContainer = Color(0xFFF8DDD1),
            tertiary = Color(0xFFC7CAA0),
            onTertiary = Color(0xFF2F3311),
            tertiaryContainer = Color(0xFF464926),
            onTertiaryContainer = Color(0xFFE3E5C2),
            inversePrimary = Color(0xFFB74200),
        )
    );

    val lightPrimary: Color get() = light.primary
    val lightPrimaryContainer: Color get() = light.primaryContainer
    val darkPrimary: Color get() = dark.primary
    val darkPrimaryContainer: Color get() = dark.primaryContainer
}
