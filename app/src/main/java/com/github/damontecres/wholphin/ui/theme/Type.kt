package com.github.damontecres.wholphin.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.tv.material3.Typography
import com.github.damontecres.wholphin.R

val AppTypography = Typography()

/**
 * Plus Jakarta Sans, as in the Avrana Media web app. Nothing is heavier than SemiBold there, so bolder text uses that.
 *
 * One file per weight, since Android before 8.0 can't vary the weight of a single file.
 */
val PlusJakartaSans =
    FontFamily(
        Font(R.font.plus_jakarta_sans_light, FontWeight.Light),
        Font(R.font.plus_jakarta_sans_regular, FontWeight.Normal),
        Font(R.font.plus_jakarta_sans_medium, FontWeight.Medium),
        Font(R.font.plus_jakarta_sans_semibold, FontWeight.SemiBold),
    )

// Digits of equal width, so clocks and playback times don't jitter
private fun TextStyle.avrana(weight: FontWeight? = null) =
    copy(fontFamily = PlusJakartaSans, fontFeatureSettings = "tnum", fontWeight = weight ?: fontWeight)

/**
 * [AppTypography] in [PlusJakartaSans], with the big sizes in Light like the web app
 */
val AvranaTypography =
    with(AppTypography) {
        Typography(
            displayLarge = displayLarge.avrana(FontWeight.Light),
            displayMedium = displayMedium.avrana(FontWeight.Light),
            displaySmall = displaySmall.avrana(FontWeight.Light),
            headlineLarge = headlineLarge.avrana(FontWeight.Light),
            headlineMedium = headlineMedium.avrana(FontWeight.Light),
            headlineSmall = headlineSmall.avrana(FontWeight.Light),
            titleLarge = titleLarge.avrana(),
            titleMedium = titleMedium.avrana(),
            titleSmall = titleSmall.avrana(),
            bodyLarge = bodyLarge.avrana(),
            bodyMedium = bodyMedium.avrana(),
            bodySmall = bodySmall.avrana(),
            labelLarge = labelLarge.avrana(),
            labelMedium = labelMedium.avrana(),
            labelSmall = labelSmall.avrana(),
        )
    }

/**
 * The same for the few Material (non-TV) components, such as text fields and menus
 */
val AvranaMaterialTypography =
    with(androidx.compose.material3.Typography()) {
        androidx.compose.material3.Typography(
            displayLarge = displayLarge.avrana(FontWeight.Light),
            displayMedium = displayMedium.avrana(FontWeight.Light),
            displaySmall = displaySmall.avrana(FontWeight.Light),
            headlineLarge = headlineLarge.avrana(FontWeight.Light),
            headlineMedium = headlineMedium.avrana(FontWeight.Light),
            headlineSmall = headlineSmall.avrana(FontWeight.Light),
            titleLarge = titleLarge.avrana(),
            titleMedium = titleMedium.avrana(),
            titleSmall = titleSmall.avrana(),
            bodyLarge = bodyLarge.avrana(),
            bodyMedium = bodyMedium.avrana(),
            bodySmall = bodySmall.avrana(),
            labelLarge = labelLarge.avrana(),
            labelMedium = labelMedium.avrana(),
            labelSmall = labelSmall.avrana(),
        )
    }
