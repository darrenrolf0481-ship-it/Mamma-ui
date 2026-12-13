package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.ui.theme.ConversationBottomRight
import com.example.ui.theme.ConversationCyanGlow
import com.example.ui.theme.ConversationMid
import com.example.ui.theme.ConversationTopLeft
import com.example.ui.theme.ConversationVioletGlow
import com.example.ui.theme.SignalStarlight
import com.example.ui.theme.SignalWaveAqua
import com.example.ui.theme.SignalWaveCobalt
import com.example.ui.theme.SignalWaveCyan
import com.example.ui.theme.SignalWaveIndigo
import com.example.ui.theme.SignalWaveLavender
import com.example.ui.theme.StabilityEnd
import com.example.ui.theme.StabilityMid
import com.example.ui.theme.StabilityStart
import kotlin.math.PI
import kotlin.math.sin

private data class StarPoint(
    val x: Float,
    val y: Float,
    val radius: Float,
    val alpha: Float,
)

// Starlight coordinates ported directly from mama-ui-visuals/src/signal.svg (900x360 viewBox)
private val SIGNAL_STARS: List<StarPoint> = listOf(
    StarPoint(463f, 293f, 2.0f, 0.41f),
    StarPoint(601f, 152f, 1.0f, 0.59f),
    StarPoint(487f, 150f, 0.8f, 0.38f),
    StarPoint(145f, 101f, 0.8f, 0.47f),
    StarPoint(405f, 286f, 1.0f, 0.48f),
    StarPoint(194f, 178f, 0.8f, 0.57f),
    StarPoint(334f, 280f, 1.0f, 0.42f),
    StarPoint(87f, 289f, 1.5f, 0.36f),
    StarPoint(564f, 97f, 1.5f, 0.30f),
    StarPoint(297f, 252f, 0.8f, 0.68f),
    StarPoint(867f, 55f, 1.0f, 0.24f),
    StarPoint(53f, 295f, 2.0f, 0.69f),
    StarPoint(406f, 269f, 0.8f, 0.45f),
    StarPoint(340f, 62f, 2.0f, 0.56f),
    StarPoint(120f, 123f, 1.0f, 0.53f),
    StarPoint(11f, 85f, 2.0f, 0.58f),
    StarPoint(181f, 151f, 2.0f, 0.42f),
    StarPoint(749f, 122f, 2.0f, 0.49f),
    StarPoint(119f, 257f, 2.0f, 0.69f),
    StarPoint(20f, 162f, 1.0f, 0.35f),
    StarPoint(874f, 106f, 0.8f, 0.69f),
    StarPoint(624f, 223f, 1.5f, 0.34f),
    StarPoint(76f, 101f, 1.0f, 0.46f),
    StarPoint(248f, 62f, 1.5f, 0.34f),
    StarPoint(464f, 120f, 2.0f, 0.60f),
    StarPoint(138f, 252f, 1.0f, 0.48f),
    StarPoint(318f, 171f, 1.0f, 0.54f),
    StarPoint(162f, 155f, 2.0f, 0.63f),
    StarPoint(721f, 255f, 1.5f, 0.36f),
    StarPoint(610f, 306f, 1.5f, 0.42f),
    StarPoint(141f, 285f, 1.5f, 0.50f),
    StarPoint(707f, 322f, 1.0f, 0.46f),
    StarPoint(18f, 298f, 1.5f, 0.53f),
    StarPoint(74f, 93f, 2.0f, 0.44f),
    StarPoint(754f, 77f, 1.0f, 0.58f),
    StarPoint(349f, 235f, 0.8f, 0.52f),
    StarPoint(79f, 268f, 0.8f, 0.62f),
    StarPoint(586f, 62f, 2.0f, 0.34f),
    StarPoint(118f, 186f, 2.0f, 0.54f),
    StarPoint(397f, 289f, 2.0f, 0.39f),
    StarPoint(715f, 112f, 2.0f, 0.57f),
    StarPoint(675f, 303f, 1.5f, 0.64f),
    StarPoint(376f, 209f, 1.0f, 0.51f),
    StarPoint(207f, 320f, 1.0f, 0.56f),
    StarPoint(350f, 281f, 2.0f, 0.64f),
    StarPoint(508f, 234f, 0.8f, 0.53f),
    StarPoint(532f, 307f, 1.5f, 0.54f),
    StarPoint(287f, 236f, 1.5f, 0.50f),
    StarPoint(645f, 329f, 1.5f, 0.68f),
    StarPoint(700f, 156f, 1.0f, 0.60f),
    StarPoint(262f, 146f, 0.8f, 0.56f),
    StarPoint(797f, 232f, 1.0f, 0.35f),
    StarPoint(739f, 253f, 1.0f, 0.38f),
    StarPoint(201f, 58f, 2.0f, 0.44f),
    StarPoint(666f, 159f, 0.8f, 0.54f),
    StarPoint(399f, 99f, 1.5f, 0.43f),
    StarPoint(809f, 219f, 1.5f, 0.65f),
    StarPoint(876f, 63f, 1.5f, 0.41f),
    StarPoint(38f, 280f, 1.5f, 0.44f),
    StarPoint(786f, 195f, 2.0f, 0.65f),
    StarPoint(223f, 87f, 2.0f, 0.58f),
    StarPoint(177f, 327f, 1.5f, 0.52f),
    StarPoint(143f, 295f, 1.0f, 0.70f),
    StarPoint(740f, 320f, 2.0f, 0.67f),
    StarPoint(572f, 203f, 1.0f, 0.42f),
    StarPoint(863f, 186f, 1.5f, 0.51f),
)

/**
 * Pure Jetpack Compose Canvas port of mama-ui-visuals' `.conversation` backdrop and `src/signal.svg`:
 * deep midnight-navy gradient, subtle cyan/violet corner glows, 36-strand cyan-to-violet wave ribbon
 * with luminous lead ridge, and soft drifting starlight motes. Strictly cosmetic.
 */
@Composable
fun SignalWaveBackdrop(
    modifier: Modifier = Modifier,
    animated: Boolean = true,
) {
    val paths = androidx.compose.runtime.remember { Array(36) { Path() } }
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val isResumed = lifecycleState == Lifecycle.State.RESUMED
    // Static when backgrounded, reduced-motion, or explicitly frozen.
    val moving = animated && isResumed && !LocalReduceMotion.current
    val breathValue = if (moving) {
        val transition = rememberInfiniteTransition(label = "mama_signal_wave")
        val breath by transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 12000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "signal_breath",
        )
        breath
    } else {
        0f
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // 1. Base diagonal midnight gradient (.conversation)
        drawRect(
            brush = Brush.linearGradient(
                0.0f to ConversationTopLeft,
                0.65f to ConversationMid,
                1.0f to ConversationBottomRight,
                start = Offset(0f, 0f),
                end = Offset(w, h),
            )
        )

        // 2. Corner ambient radial glows (cyan bottom-left, violet bottom-right)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(ConversationCyanGlow, Color.Transparent),
                center = Offset(0f, h * 0.75f),
                radius = w.coerceAtLeast(h) * 0.60f,
            ),
            radius = w.coerceAtLeast(h) * 0.60f,
            center = Offset(0f, h * 0.75f),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(ConversationVioletGlow, Color.Transparent),
                center = Offset(w, h * 0.80f),
                radius = w.coerceAtLeast(h) * 0.58f,
            ),
            radius = w.coerceAtLeast(h) * 0.58f,
            center = Offset(w, h * 0.80f),
        )

        // Map 900x360 signal.svg viewBox into the lower 54% of the conversation area
        val bandHeight = (h * 0.56f).coerceAtMost(430.dp.toPx()).coerceAtLeast(h * 0.36f)
        val topY = h - bandHeight
        val sx = w / 900f
        val sy = bandHeight / 360f
        val waveDrift = sin(breathValue.toDouble()).toFloat() * 4.5f

        fun mapX(vx: Float): Float = vx * sx
        fun mapY(vy: Float): Float = topY + vy * sy

        // Exact 5-stop horizontal wave gradient from signal.svg
        val waveBrush = Brush.linearGradient(
            0.00f to SignalWaveCyan,
            0.28f to SignalWaveAqua,
            0.52f to SignalWaveCobalt,
            0.82f to SignalWaveLavender,
            1.00f to SignalWaveIndigo,
            start = Offset(0f, topY),
            end = Offset(w, topY),
        )

        // Helper for the SVG smooth cubic path: M x0 y0 C c1x c1y c2x c2y mx my S c4x c4y x1 y1
        fun buildWavePath(step: Int): Path {
            val s = step.toFloat()
            val y0 = 112f + s * 5f + waveDrift * (1f - s / 42f)
            val c1x = 164f + s * 3f
            val c1y = 81f - s * 3f + waveDrift * 0.8f
            val c2x = 220f + s * 4f
            val c2y = 323f + s * 1f - waveDrift * 0.6f
            val mx = 461f
            val my = 190f + s * 2f + waveDrift * 0.4f
            // Reflected first control point for SVG `S` command
            val rc1x = 2f * mx - c2x
            val rc1y = 2f * my - c2y
            val c4x = 752f - s * 2f
            val c4y = 57f + s * 6f - waveDrift * 0.7f
            val x1 = 920f
            val y1 = 184f - s * 3f + waveDrift * 0.5f

            return paths[step].apply {
                reset()
                moveTo(mapX(-20f), mapY(y0))
                cubicTo(
                    mapX(c1x), mapY(c1y),
                    mapX(c2x), mapY(c2y),
                    mapX(mx), mapY(my),
                )
                cubicTo(
                    mapX(rc1x), mapY(rc1y),
                    mapX(c4x), mapY(c4y),
                    mapX(x1), mapY(y1),
                )
            }
        }

        // 3. Soft layered glow behind lead ridge (replaces SVG feGaussianBlur cleanly on Canvas)
        val leadPath = buildWavePath(0)
        drawPath(
            path = leadPath,
            brush = waveBrush,
            alpha = 0.08f,
            style = Stroke(width = 24.dp.toPx(), cap = StrokeCap.Round),
        )
        drawPath(
            path = leadPath,
            brush = waveBrush,
            alpha = 0.14f,
            style = Stroke(width = 11.dp.toPx(), cap = StrokeCap.Round),
        )

        // 4. 35 cascading ribbon strands from signal.svg
        for (step in 1..35) {
            val strandAlpha = (0.43f - (step - 1) * (0.31f / 34f)).coerceIn(0.11f, 0.43f)
            drawPath(
                path = buildWavePath(step),
                brush = waveBrush,
                alpha = strandAlpha * 0.72f,
                style = Stroke(width = 0.9.dp.toPx(), cap = StrokeCap.Round),
            )
        }

        // 5. Crisp glowing lead ridge
        drawPath(
            path = leadPath,
            brush = waveBrush,
            alpha = 0.82f,
            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
        )

        // 6. Soft starlight dust motes from signal.svg
        SIGNAL_STARS.forEachIndexed { idx, star ->
            val twinkle = 0.75f + 0.25f * sin((breathValue + idx * 0.7f).toDouble()).toFloat()
            drawCircle(
                color = SignalStarlight.copy(alpha = (star.alpha * twinkle * 0.85f).coerceIn(0.08f, 0.75f)),
                radius = (star.radius * 0.95f).dp.toPx(),
                center = Offset(mapX(star.x), mapY(star.y)),
            )
        }
    }
}

/**
 * Slim cyan-to-mint accent gradient bar inspired by `.stability-meter` in mama-ui-visuals.
 */
@Composable
fun StabilityAccentBar(
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(2.dp)
            .clip(CircleShape)
            .background(
                Brush.horizontalGradient(
                    colors = listOf(
                        StabilityStart.copy(alpha = 0.85f),
                        StabilityMid.copy(alpha = 0.95f),
                        StabilityEnd.copy(alpha = 0.80f),
                    )
                )
            )
    )
}

/**
 * Rounded pill status badge with glowing indicator dot, inspired by `.sage-header span.rounded`.
 */
@Composable
fun GlowingStatusPill(
    label: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = accentColor.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.30f)),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier.size(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.35f))
                )
                Box(
                    modifier = Modifier
                        .size(4.5.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = accentColor,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
    }
}
