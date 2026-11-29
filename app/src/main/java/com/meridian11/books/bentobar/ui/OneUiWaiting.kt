package com.meridian11.books.bentobar.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * One UI 9 four-dot waiting animation, re-implemented in Compose Canvas from decoded system
 * progress_dot keyframes:
 * - 2000 ms loop, parent rotates 0° -> 720° continuously.
 * - 4 dots at 0°/90°/180°/270° orbit inward (0..633 ms), bloom outward (633..1099 ms: scale 1->2,
 *   alpha 1->0.45), contract back (1099..1799 ms: scale 2->1, alpha 0.45->1), and rest (1799..2000 ms).
 */
@Composable
fun OneUiWaiting(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    primaryDot: Color = Color(0xFF387AFF),
    secondaryDot: Color = Color(0xFF00C4B4),
    description: String? = null,
) {
    val transition = rememberInfiniteTransition(label = "oneui-waiting")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "oneui-waiting-progress",
    )

    val eased = CubicBezierEasing(0.33f, 0f, 0.67f, 1f)
    val tMs = progress * 2000f

    // Normalized orbit radius (fraction of half-size), dot scale, and dot alpha across the 4 decoded phases.
    val orbitFraction: Float
    val dotScale: Float
    val dotAlpha: Float
    when {
        tMs < 633f -> {
            val f = eased.transform(tMs / 633f)
            orbitFraction = 0.56f - 0.34f * f
            dotScale = 1f
            dotAlpha = 1f
        }
        tMs < 1099f -> {
            val f = eased.transform((tMs - 633f) / 466f)
            orbitFraction = 0.22f + 0.42f * f
            dotScale = 1f + 0.85f * f
            dotAlpha = 1f - 0.55f * f
        }
        tMs < 1799f -> {
            val f = eased.transform((tMs - 1099f) / 700f)
            orbitFraction = 0.64f - 0.08f * f
            dotScale = 1.85f - 0.85f * f
            dotAlpha = 0.45f + 0.55f * f
        }
        else -> {
            orbitFraction = 0.56f
            dotScale = 1f
            dotAlpha = 1f
        }
    }

    val rotationDeg = progress * 720f
    val semMod = if (description != null) modifier.semantics { contentDescription = description } else modifier

    Canvas(semMod.size(size)) {
        val half = this.size.minDimension / 2f
        val baseRadius = this.size.minDimension * 0.115f
        val radius = baseRadius * dotScale
        val orbit = half * orbitFraction

        rotate(degrees = rotationDeg, pivot = center) {
            for (i in 0 until 4) {
                val angle = Math.toRadians(i * 90.0 + 45.0)
                val cx = center.x + (orbit * cos(angle)).toFloat()
                val cy = center.y + (orbit * sin(angle)).toFloat()
                val color = if (i % 2 == 0) primaryDot else secondaryDot
                drawCircle(
                    color = color.copy(alpha = dotAlpha),
                    radius = radius,
                    center = Offset(cx, cy),
                )
            }
        }
    }
}
