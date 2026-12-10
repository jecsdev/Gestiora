package com.jecsdev.gestiora.presentation.ui

import gestiora.shared.presentation.ui.generated.resources.*

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource

/** The closest earlier bundled illustration is an educational reference, not an ultrasound. */
@Composable
internal fun AnimatedBabyIllustration(
    referenceWeek: Int,
    modifier: Modifier,
    artworkPadding: Dp = 0.dp,
) {
    val reducedMotion = LocalReducedMotion.current
    val description = LocalUiCopy.current.s(
        Res.string.illustrative_fetal_image_for_the_stage_around_week,
        referenceWeek,
    )
    val colors = MaterialTheme.colorScheme
    val drift = if (reducedMotion) null else {
        rememberInfiniteTransition()
            .animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            )
    }

    Box(
        modifier = modifier.semantics { contentDescription = description },
    ) {
        Box(
            Modifier.matchParentSize()
                .drawWithCache {
                    val center = Offset(size.width * 0.5f, size.height * 0.51f)
                    val radius = (size.minDimension * 0.49f).coerceAtLeast(1f)
                    val halo = Brush.radialGradient(
                        0f to colors.surface.copy(alpha = 0.48f),
                        0.58f to colors.primary.copy(alpha = 0.24f),
                        0.76f to colors.primary.copy(alpha = 0.34f),
                        1f to Color.Transparent,
                        center = center,
                        radius = radius,
                    )
                    onDrawBehind {
                        drawCircle(halo, radius = radius, center = center, alpha = 0.82f + (drift?.value ?: 0f) * 0.18f)
                    }
                },
        )
        Box(
            Modifier.matchParentSize()
                .graphicsLayer {
                    val travel = (size.minDimension * 0.02f).coerceAtMost(5.dp.toPx())
                    translationY = -(drift?.value ?: 0f) * travel
                }
                .padding(artworkPadding),
        ) {
            if (reducedMotion) {
                FetalArtwork(referenceWeek)
            } else {
                Crossfade(referenceWeek, Modifier.fillMaxSize(), tween(260)) { week ->
                    FetalArtwork(week)
                }
            }
        }
    }
}

@Composable
private fun FetalArtwork(referenceWeek: Int) {
    Image(
        painter = painterResource(babyIllustrationResource(referenceWeek)),
        contentDescription = null,
        modifier = Modifier.fillMaxSize(),
    )
}

private fun babyIllustrationResource(referenceWeek: Int) =
    when (referenceWeek) {
        4 -> Res.drawable.embryo_week_04
        8 -> Res.drawable.embryo_week_08
        12 -> Res.drawable.fetus_week_12
        16 -> Res.drawable.fetus_week_16
        20 -> Res.drawable.fetus_week_20
        28 -> Res.drawable.fetus_week_28
        else -> Res.drawable.fetus_week_36
    }
