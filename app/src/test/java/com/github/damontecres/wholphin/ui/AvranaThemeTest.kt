package com.github.damontecres.wholphin.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.github.damontecres.wholphin.BuildConfig
import com.github.damontecres.wholphin.preferences.AppPreference
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.AppThemeColors
import com.github.damontecres.wholphin.preferences.updateInterfacePreferences
import com.github.damontecres.wholphin.services.AppUpgradeHandler.Companion.withAvranaTheme
import com.github.damontecres.wholphin.ui.theme.DefaultAppTheme
import com.github.damontecres.wholphin.ui.theme.colors.AvranaThemeColors
import com.github.damontecres.wholphin.ui.theme.getThemeColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AvranaThemeTest {
    private fun prefs(theme: AppThemeColors) = AppPreferences.getDefaultInstance().updateInterfacePreferences { appThemeColors = theme }

    private fun contrast(
        a: Color,
        b: Color,
    ): Float {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + .05f) / (dark + .05f)
    }

    @Test
    fun `only the old default is replaced`() {
        AppThemeColors.entries.filter { it != AppThemeColors.UNRECOGNIZED }.forEach { theme ->
            val expected = if (theme == AppThemeColors.PURPLE) AppThemeColors.AVRANA else theme
            assertEquals(expected, prefs(theme).withAvranaTheme().interfacePreferences.appThemeColors)
        }
    }

    @Test
    fun `new installs and unknown themes use this build's default`() {
        val expected = if (BuildConfig.AVRANA_THEME) AppThemeColors.AVRANA else AppThemeColors.PURPLE
        assertEquals(expected, DefaultAppTheme)
        assertEquals(expected, AppPreference.ThemeColors.defaultValue)
        assertSame(getThemeColors(expected), getThemeColors(AppThemeColors.UNRECOGNIZED))
    }

    @Test
    fun `text is readable on what it is drawn on`() {
        with(AvranaThemeColors.darkScheme) {
            listOf(
                "background" to (onBackground to background),
                "surface" to (onSurface to surface),
                "secondary text" to (onSurfaceVariant to surface),
                "button" to (onSurface to surfaceVariant),
                "focused" to (inverseOnSurface to inverseSurface),
                "main action" to (onPrimary to primary),
                "container" to (onPrimaryContainer to primaryContainer),
                "selected" to (onSecondaryContainer to secondaryContainer),
                "translucent pill" to (onSurface to secondaryContainer.copy(alpha = .5f).compositeOver(background)),
                "error" to (error to background),
            ).forEach { (name, colors) ->
                val ratio = contrast(colors.first, colors.second)
                assertTrue("$name is only $ratio", ratio >= 4.5f)
            }
        }
    }

    @Test
    fun `focus does not look like selection`() {
        with(AvranaThemeColors.darkScheme) {
            assertTrue(border != primary)
            assertTrue(contrast(border, background) >= 3f)
        }
    }
}
