package com.github.damontecres.wholphin.ui.theme.colors

import androidx.compose.ui.graphics.Color
import androidx.tv.material3.darkColorScheme
import com.github.damontecres.wholphin.ui.theme.ThemeColors

/**
 * The palette of the Avrana Media web app (its `tokens.css`), so the TV and the phone look like one product
 *
 * Its rules: Cream marks focus and progress. Yellow marks only the main action and what is selected, never focus.
 */
object AvranaPalette {
    val Depth = Color(0xFF0D0D0F)
    val Ink = Color(0xFF121214)
    val Surface = Color(0xFF161618)
    val Raised = Color(0xFF1E1E21)
    val Lens = Color(0xFF323236)
    val Control = Color(0xFF6E6C72)
    val Stone = Color(0xFFAEABA7)
    val Cream = Color(0xFFEDEAE4)
    val Yellow = Color(0xFFEADA6E)
    val Danger = Color(0xFFEF4444)
}

/**
 * The app is always dark, so the light schemes are the dark ones
 */
val AvranaThemeColors =
    with(AvranaPalette) {
        object : ThemeColors {
            override val darkSchemeMaterial =
                androidx.compose.material3.darkColorScheme(
                    primary = Yellow,
                    onPrimary = Ink,
                    primaryContainer = Lens,
                    onPrimaryContainer = Cream,
                    inversePrimary = Cream,
                    secondary = Stone,
                    onSecondary = Ink,
                    secondaryContainer = Lens,
                    onSecondaryContainer = Cream,
                    tertiary = Yellow,
                    onTertiary = Ink,
                    tertiaryContainer = Lens,
                    onTertiaryContainer = Cream,
                    background = Ink,
                    onBackground = Cream,
                    surface = Ink,
                    onSurface = Cream,
                    surfaceVariant = Lens,
                    onSurfaceVariant = Stone,
                    // Raised surfaces are lighter, not tinted yellow
                    surfaceTint = Cream,
                    inverseSurface = Cream,
                    inverseOnSurface = Ink,
                    error = Danger,
                    onError = Ink,
                    errorContainer = Color(0xFF4A1A1C),
                    onErrorContainer = Cream,
                    outline = Control,
                    outlineVariant = Lens,
                    scrim = Color.Black,
                    surfaceBright = Lens,
                    surfaceDim = Depth,
                    surfaceContainerLowest = Depth,
                    surfaceContainerLow = Surface,
                    surfaceContainer = Raised,
                    surfaceContainerHigh = Color(0xFF28282C),
                    surfaceContainerHighest = Lens,
                )

            override val darkScheme =
                darkColorScheme(
                    primary = Yellow,
                    onPrimary = Ink,
                    primaryContainer = Lens,
                    onPrimaryContainer = Cream,
                    inversePrimary = Cream,
                    secondary = Stone,
                    onSecondary = Ink,
                    secondaryContainer = Lens,
                    onSecondaryContainer = Cream,
                    tertiary = Yellow,
                    onTertiary = Ink,
                    tertiaryContainer = Lens,
                    onTertiaryContainer = Cream,
                    background = Ink,
                    onBackground = Cream,
                    surface = Ink,
                    onSurface = Cream,
                    surfaceVariant = Lens,
                    onSurfaceVariant = Stone,
                    surfaceTint = Cream,
                    inverseSurface = Cream,
                    inverseOnSurface = Ink,
                    error = Danger,
                    onError = Ink,
                    errorContainer = Color(0xFF4A1A1C),
                    onErrorContainer = Cream,
                    border = Cream,
                    borderVariant = Control,
                    scrim = Color.Black,
                )

            override val lightSchemeMaterial = darkSchemeMaterial
            override val lightScheme = darkScheme
        }
    }
