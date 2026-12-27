package com.github.damontecres.wholphin.ui.nav

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.toArgb
import coil3.size.Size
import coil3.size.pxOrElse
import coil3.transform.Transformation
import kotlin.math.min

/** The glow has no detail, so a small picture of it looks the same once it is stretched over the screen */
private const val GLOW_DOWNSCALE = 4

/**
 * The colors behind the backdrop image
 */
data class GlowColors(
    val background: Color,
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
)

/**
 * Avrana: the four gradients behind the backdrop as one small opaque picture.
 *
 * TVs have slow graphics chips. Drawing each gradient over the whole screen again took a Fire TV about 45 ms of
 * every frame, while something else was scrolling.
 */
fun GlowColors.toBitmap(
    screenWidth: Int,
    screenHeight: Int,
    isRtl: Boolean,
): Bitmap {
    val width = (screenWidth / GLOW_DOWNSCALE).coerceAtLeast(1)
    val height = (screenHeight / GLOW_DOWNSCALE).coerceAtLeast(1)
    val start = if (isRtl) width.toFloat() else 0f
    val end = width - start
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(background.copy(alpha = 1f).toArgb())
    val paint = Paint(Paint.DITHER_FLAG)

    fun glow(
        color: Color,
        x: Float,
        y: Float,
    ) {
        val argb = color.takeOrElse { Color.Transparent }.toArgb()
        paint.shader = RadialGradient(x, y, width * 0.8f, argb, 0, Shader.TileMode.CLAMP)
        canvas.drawPaint(paint)
    }
    // Top Left (Vibrant/Muted)
    glow(secondary, start, 0f)
    // Bottom Right (DarkVibrant/DarkMuted)
    glow(primary, end, height.toFloat())
    // Bottom Left (Dark / Bridge)
    glow(background, start, height.toFloat())
    // Top Right (Under Image - Vibrant/Bright)
    glow(tertiary, end, 0f)
    // Lets the graphics chip skip blending
    bitmap.setHasAlpha(false)
    return bitmap
}

/** What is on screen while fading from one glow to the next */
fun blendGlow(
    from: Bitmap,
    to: Bitmap,
    progress: Float,
): Bitmap {
    val bitmap = from.copy(Bitmap.Config.ARGB_8888, true)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    paint.alpha = (progress.coerceIn(0f, 1f) * 255).toInt()
    Canvas(bitmap).drawBitmap(to, null, RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat()), paint)
    bitmap.setHasAlpha(false)
    return bitmap
}

/**
 * Avrana: fades the edges of the backdrop image once when it is loaded, instead of in every frame it is drawn
 */
data class BackdropFadeTransformation(
    private val isRtl: Boolean,
    private val topScrim: Boolean,
) : Transformation() {
    override val cacheKey: String = "backdrop_fade_${isRtl}_$topScrim"

    override suspend fun transform(
        input: Bitmap,
        size: Size,
    ): Bitmap {
        // The size of the space for the image, which the fades are for, even if the image doesn't fill it
        val width = size.width.pxOrElse { input.width }
        val height = size.height.pxOrElse { input.height }
        val w = width.toFloat()
        val h = height.toFloat()
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)

        val scale = min(w / input.width, h / input.height)
        val imageWidth = input.width * scale
        val left = if (isRtl) 0f else w - imageWidth
        canvas.drawBitmap(
            input,
            null,
            RectF(left, 0f, left + imageWidth, input.height * scale),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )

        val paint = Paint(Paint.DITHER_FLAG)
        val black = Color.Black.toArgb()
        // Subtle top scrim for system UI readability (clock, tabs)
        if (topScrim) {
            val scrim = Color.Black.copy(alpha = TOP_SCRIM_ALPHA).toArgb()
            paint.shader = LinearGradient(0f, 0f, 0f, h * TOP_SCRIM_END_FRACTION, scrim, 0, Shader.TileMode.CLAMP)
            canvas.drawPaint(paint)
        }
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        paint.shader = LinearGradient(if (isRtl) w else 0f, 0f, w * 0.6f, 0f, 0, black, Shader.TileMode.CLAMP)
        canvas.drawPaint(paint)
        paint.shader = LinearGradient(0f, 0f, 0f, h, black, 0, Shader.TileMode.CLAMP)
        canvas.drawPaint(paint)

        // Moves it to graphics memory here instead of while drawing a frame
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            result.copy(Bitmap.Config.HARDWARE, false) ?: result
        } else {
            result
        }
    }
}
