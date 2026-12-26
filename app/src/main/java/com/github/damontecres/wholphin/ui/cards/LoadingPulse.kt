package com.github.damontecres.wholphin.ui.cards

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.tv.material3.MaterialTheme

/**
 * Avrana: a softly pulsing block shown where something is still loading, so it can't be mistaken for a
 * poster that is missing. The animation only redraws, it never recomposes.
 */
@Composable
fun LoadingPulse(
    modifier: Modifier = Modifier,
    shape: Shape = RectangleShape,
) {
    val transition = rememberInfiniteTransition(label = "loadingPulse")
    val pulse by transition.animateFloat(
        initialValue = .25f,
        targetValue = .8f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 800), RepeatMode.Reverse),
        label = "loadingPulseAlpha",
    )
    Box(
        modifier =
            modifier
                .graphicsLayer { alpha = pulse }
                .background(MaterialTheme.colorScheme.surfaceVariant, shape),
    )
}
