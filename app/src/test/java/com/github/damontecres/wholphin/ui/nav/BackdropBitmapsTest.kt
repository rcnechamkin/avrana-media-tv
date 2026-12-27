package com.github.damontecres.wholphin.ui.nav

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import coil3.size.Size
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@Config(application = android.app.Application::class, sdk = [26])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class BackdropBitmapsTest {
    private val glow =
        GlowColors(
            background = Color.Black,
            primary = Color.Red.copy(alpha = .4f),
            secondary = Color.Blue.copy(alpha = .4f),
            tertiary = Color.Unspecified,
        )

    private fun Bitmap.at(
        x: Int,
        y: Int,
    ) = Color(getPixel(x, y))

    @Test
    fun `Glow puts each color in its corner`() {
        val bitmap = glow.toBitmap(1920, 1080, isRtl = false)
        assertFalse(bitmap.hasAlpha())
        assertEquals(480, bitmap.width)
        // Darkened a bit by the glow of the background from below
        assertEquals(.28f, bitmap.at(0, 0).blue, .03f)
        assertEquals(.4f, bitmap.at(479, 269).red, .03f)
        // Nothing for a color that is missing
        assertTrue(bitmap.at(479, 0).blue < .05f)

        val rtl = glow.toBitmap(1920, 1080, isRtl = true)
        assertEquals(.28f, rtl.at(479, 0).blue, .03f)
        assertEquals(.4f, rtl.at(0, 269).red, .03f)
    }

    @Test
    fun `Glow continues from what is on screen`() {
        val from = glow.copy(background = Color.Black, primary = Color.Unspecified, secondary = Color.Unspecified)
        val to = from.copy(background = Color.White)
        val blended = blendGlow(from.toBitmap(400, 400, false), to.toBitmap(400, 400, false), .5f)
        assertEquals(.5f, blended.at(50, 50).red, .03f)
        assertFalse(blended.hasAlpha())
    }

    private suspend fun fade(
        isRtl: Boolean,
        topScrim: Boolean = false,
    ): Bitmap {
        val square = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.White.toArgb()) }
        return BackdropFadeTransformation(isRtl, topScrim).transform(square, Size(400, 200))
    }

    @Test
    fun `Image is fitted in the top end corner and fades to the start and bottom`() =
        runTest {
            val bitmap = fade(isRtl = false)
            assertEquals(400, bitmap.width)
            assertEquals(200, bitmap.height)
            // The square is 200 wide, so it starts at 200
            assertEquals(0f, bitmap.at(190, 1).alpha, .01f)
            assertEquals(.875f, bitmap.at(210, 1).alpha, .03f)
            assertEquals(1f, bitmap.at(390, 1).alpha, .02f)
            assertEquals(.5f, bitmap.at(390, 100).alpha, .02f)
            assertTrue(bitmap.at(390, 199).alpha < .02f)

            val rtl = fade(isRtl = true)
            assertEquals(1f, rtl.at(10, 1).alpha, .02f)
            assertEquals(0f, rtl.at(399, 1).alpha, .02f)
        }

    @Test
    fun `Scrim only darkens the top`() =
        runTest {
            val bitmap = fade(isRtl = false, topScrim = true)
            assertEquals(1 - TOP_SCRIM_ALPHA, bitmap.at(390, 0).red, .03f)
            assertEquals(1f, bitmap.at(390, 60).red, .03f)
        }
}
