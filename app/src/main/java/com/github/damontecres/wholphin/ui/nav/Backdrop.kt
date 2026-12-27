@file:OptIn(ExperimentalCoilApi::class)

package com.github.damontecres.wholphin.ui.nav

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.AsyncImage
import coil3.compose.useExistingImageAsPlaceholder
import coil3.request.ImageRequest
import coil3.request.transformations
import coil3.request.transitionFactory
import com.github.damontecres.wholphin.preferences.BackdropStyle
import com.github.damontecres.wholphin.services.BackdropResult
import com.github.damontecres.wholphin.ui.CrossFadeFactory
import com.github.damontecres.wholphin.util.WholphinDispatchers
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.withContext

/**
 * Shows the current backdrop images provided by [com.github.damontecres.wholphin.services.BackdropService]
 */
@Composable
fun Backdrop(
    drawerIsOpen: Boolean,
    backdropStyle: BackdropStyle,
    viewModel: ApplicationContentViewModel = hiltViewModel(),
    modifier: Modifier = Modifier,
    enableTopScrim: Boolean = true,
    useExistingImageAsPlaceholder: Boolean = false,
    crossfadeDuration: Duration = 800.milliseconds,
) {
    val backdrop by viewModel.backdropService.backdropFlow.collectAsStateWithLifecycle()
    Backdrop(
        backdrop = backdrop,
        drawerIsOpen = drawerIsOpen,
        backdropStyle = backdropStyle,
        modifier = modifier,
        enableTopScrim = enableTopScrim,
        useExistingImageAsPlaceholder = useExistingImageAsPlaceholder,
        crossfadeDuration = crossfadeDuration,
    )
}

/**
 * Shows the current backdrop images provided by the [BackdropResult]
 */
@Composable
fun Backdrop(
    backdrop: BackdropResult,
    drawerIsOpen: Boolean,
    backdropStyle: BackdropStyle,
    modifier: Modifier = Modifier,
    enableTopScrim: Boolean = true,
    useExistingImageAsPlaceholder: Boolean = false,
    crossfadeDuration: Duration = 800.milliseconds,
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val baseBackgroundColor = MaterialTheme.colorScheme.background
    if (backdrop.hasColors &&
        (backdropStyle == BackdropStyle.BACKDROP_DYNAMIC_COLOR || backdropStyle == BackdropStyle.UNRECOGNIZED)
    ) {
        BackdropGlow(
            colors =
                GlowColors(
                    background = baseBackgroundColor,
                    primary = backdrop.primaryColor,
                    secondary = backdrop.secondaryColor,
                    tertiary = backdrop.tertiaryColor,
                ),
            isRtl = isRtl,
            modifier = modifier.fillMaxSize(),
        )
    }
    if (backdropStyle != BackdropStyle.BACKDROP_NONE) {
        Box(
            modifier = modifier.fillMaxSize(),
        ) {
            val context = LocalContext.current
            val request =
                remember(context, backdrop.imageUrl, useExistingImageAsPlaceholder, crossfadeDuration, isRtl, enableTopScrim) {
                    ImageRequest
                        .Builder(context)
                        .data(backdrop.imageUrl)
                        .useExistingImageAsPlaceholder(useExistingImageAsPlaceholder)
                        .transitionFactory(CrossFadeFactory(crossfadeDuration))
                        .transformations(BackdropFadeTransformation(isRtl, enableTopScrim))
                        .build()
                }
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                alignment = Alignment.TopEnd,
                colorFilter = if (drawerIsOpen) DrawerOpenFilter else null,
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .fillMaxHeight(.7f)
                        .fillMaxWidth(.7f),
            )
        }
    }
}

/** Darkens the image, but not what is behind its faded edges */
private val DrawerOpenFilter = ColorFilter.tint(Color.Black.copy(alpha = .75f), BlendMode.SrcAtop)

/**
 * The colors behind the backdrop image, which fade when they change
 */
@Composable
private fun BackdropGlow(
    colors: GlowColors,
    isRtl: Boolean,
    modifier: Modifier = Modifier,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    // The previous glow, only while fading
    var from by remember { mutableStateOf<ImageBitmap?>(null) }
    var current by remember { mutableStateOf<ImageBitmap?>(null) }
    val progress = remember { Animatable(1f) }

    LaunchedEffect(colors, isRtl, size) {
        if (size == IntSize.Zero) return@LaunchedEffect
        val previous = current
        val fadingFrom = from
        val (visible, next) =
            withContext(WholphinDispatchers.Default) {
                // If this interrupts a fade, continue from what is on screen
                val visible =
                    if (previous != null && fadingFrom != null) {
                        blendGlow(fadingFrom.asAndroidBitmap(), previous.asAndroidBitmap(), progress.value).asImageBitmap()
                    } else {
                        previous
                    }
                visible to colors.toBitmap(size.width, size.height, isRtl).asImageBitmap()
            }
        if (visible != null) {
            progress.snapTo(0f)
        }
        Snapshot.withMutableSnapshot {
            from = visible
            current = next
        }
        if (visible != null) {
            progress.animateTo(1f, tween(1250))
            from = null
        }
    }
    Box(
        modifier =
            modifier
                .onSizeChanged { size = it }
                .drawBehind {
                    val previous = from
                    val next = current
                    val screen = IntSize(this.size.width.toInt(), this.size.height.toInt())
                    if (next == null) {
                        drawRect(colors.background)
                    } else if (previous == null) {
                        drawImage(next, dstSize = screen)
                    } else {
                        drawImage(previous, dstSize = screen)
                        drawImage(next, dstSize = screen, alpha = progress.value)
                    }
                },
    )
}
