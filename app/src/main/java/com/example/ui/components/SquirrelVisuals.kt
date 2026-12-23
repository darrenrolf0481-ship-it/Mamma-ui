package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AmberTertiary
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.IndigoSecondary
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure Jetpack Compose Canvas emblem of Mama's little woodland squirrel in profile:
 * plush curled tail with warm chestnut-to-amber shimmer, perked ear, warm amber eye glint,
 * and a tiny golden acorn held in its paws. Cosmetic only; zero external assets.
 */
@Composable
fun SquirrelCrestEmblem(
    modifier: Modifier = Modifier,
    size: Dp = 30.dp,
    showHalo: Boolean = true,
    animated: Boolean = showHalo,
) {
    val moving = animated && !LocalReduceMotion.current
    val shimmer = if (moving) {
        val transition = rememberInfiniteTransition(label = "squirrel_shimmer")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "tail_shimmer",
        ).value
    } else {
        0.5f
    }

    val amber = AmberTertiary
    val chestnut = Color(0xFFC47A42)
    val russetDark = Color(0xFF6B3C1E)
    val cream = Color(0xFFF5D8B0)
    val cyan = CyanPrimary

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val minDim = this.size.minDimension
        val center = Offset(w / 2f, h / 2f)

        if (showHalo) {
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to lerp(amber, cyan, shimmer * 0.35f).copy(alpha = 0.22f),
                    0.7f to IndigoSecondary.copy(alpha = 0.08f),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.48f, h * 0.46f),
                    radius = minDim * 0.50f,
                ),
                radius = minDim * 0.50f,
                center = center,
            )
            drawArc(
                brush = Brush.linearGradient(
                    colors = listOf(amber.copy(alpha = 0.72f), cyan.copy(alpha = 0.58f), IndigoSecondary.copy(alpha = 0.55f)),
                    start = Offset(0f, 0f),
                    end = Offset(w, h),
                ),
                startAngle = 195f,
                sweepAngle = 210f,
                useCenter = false,
                topLeft = Offset(minDim * 0.06f, minDim * 0.06f),
                size = Size(minDim * 0.88f, minDim * 0.88f),
                style = Stroke(width = (minDim * 0.045f).coerceAtLeast(1.1f), cap = StrokeCap.Round),
            )
        }

        // Plush signature curled squirrel tail sweeping up behind the back
        val tailSway = (shimmer - 0.5f) * w * 0.03f
        val tailPath = Path().apply {
            moveTo(w * 0.40f, h * 0.72f)
            cubicTo(
                w * 0.16f + tailSway, h * 0.68f,
                w * 0.12f + tailSway, h * 0.34f,
                w * 0.28f + tailSway, h * 0.22f,
            )
            cubicTo(
                w * 0.42f + tailSway, h * 0.14f,
                w * 0.52f, h * 0.26f,
                w * 0.42f, h * 0.38f,
            )
            cubicTo(
                w * 0.34f, h * 0.46f,
                w * 0.34f, h * 0.58f,
                w * 0.46f, h * 0.64f,
            )
            close()
        }
        drawPath(
            path = tailPath,
            brush = Brush.linearGradient(
                colors = listOf(lerp(amber, chestnut, 0.45f), russetDark),
                start = Offset(w * 0.22f, h * 0.20f),
                end = Offset(w * 0.44f, h * 0.72f),
            ),
        )

        // Tail highlight plume
        drawArc(
            color = cream.copy(alpha = 0.42f + shimmer * 0.16f),
            startAngle = 155f,
            sweepAngle = 110f,
            useCenter = false,
            topLeft = Offset(w * 0.18f + tailSway, h * 0.22f),
            size = Size(w * 0.24f, h * 0.34f),
            style = Stroke(width = (minDim * 0.042f).coerceAtLeast(1.0f), cap = StrokeCap.Round),
        )

        // Perched squirrel body & rounded haunch
        val bodyPath = Path().apply {
            moveTo(w * 0.44f, h * 0.76f)
            cubicTo(w * 0.38f, h * 0.60f, w * 0.44f, h * 0.44f, w * 0.58f, h * 0.38f)
            cubicTo(w * 0.70f, h * 0.36f, w * 0.78f, h * 0.48f, w * 0.72f, h * 0.64f)
            cubicTo(w * 0.68f, h * 0.74f, w * 0.56f, h * 0.78f, w * 0.44f, h * 0.76f)
            close()
        }
        drawPath(
            path = bodyPath,
            brush = Brush.linearGradient(
                colors = listOf(chestnut, russetDark),
                start = Offset(w * 0.54f, h * 0.38f),
                end = Offset(w * 0.44f, h * 0.76f),
            ),
        )

        // Warm cream belly patch
        drawOval(
            color = cream.copy(alpha = 0.72f),
            topLeft = Offset(w * 0.57f, h * 0.52f),
            size = Size(w * 0.14f, h * 0.18f),
        )

        // Head & little snout
        val headPath = Path().apply {
            moveTo(w * 0.56f, h * 0.32f)
            cubicTo(w * 0.66f, h * 0.24f, w * 0.80f, h * 0.28f, w * 0.84f, h * 0.38f)
            cubicTo(w * 0.85f, h * 0.44f, w * 0.76f, h * 0.47f, w * 0.66f, h * 0.45f)
            cubicTo(w * 0.56f, h * 0.44f, w * 0.52f, h * 0.37f, w * 0.56f, h * 0.32f)
            close()
        }
        drawPath(path = headPath, color = chestnut)

        // Perked squirrel ear
        val earPath = Path().apply {
            moveTo(w * 0.58f, h * 0.31f)
            lineTo(w * 0.56f, h * 0.19f)
            lineTo(w * 0.67f, h * 0.27f)
            close()
        }
        drawPath(path = earPath, color = lerp(chestnut, amber, 0.3f))

        // Bright dark eye + warm glint
        drawCircle(
            color = Color(0xFF0E1018),
            radius = (minDim * 0.044f).coerceAtLeast(1.3f),
            center = Offset(w * 0.73f, h * 0.35f),
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.90f),
            radius = (minDim * 0.017f).coerceAtLeast(0.7f),
            center = Offset(w * 0.718f, h * 0.338f),
        )

        // Tiny golden acorn held in front paws
        drawCircle(
            color = amber,
            radius = (minDim * 0.056f).coerceAtLeast(1.6f),
            center = Offset(w * 0.76f, h * 0.56f),
        )
        drawArc(
            color = russetDark,
            startAngle = 190f,
            sweepAngle = 160f,
            useCenter = true,
            topLeft = Offset(w * 0.70f, h * 0.495f),
            size = Size(w * 0.12f, h * 0.08f),
        )
    }
}

/**
 * Delicate horizontal cyan-to-amber shimmer divider with a tiny central golden acorn.
 */
@Composable
fun AcornDivider(
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(10.dp),
    ) {
        val cy = size.height / 2f
        val cx = size.width / 2f
        drawLine(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    CyanPrimary.copy(alpha = 0.45f),
                    AmberTertiary.copy(alpha = 0.65f),
                    IndigoSecondary.copy(alpha = 0.48f),
                    Color.Transparent,
                )
            ),
            start = Offset(0f, cy),
            end = Offset(size.width, cy),
            strokeWidth = 1.4f,
            cap = StrokeCap.Round,
        )
        // Central tiny acorn emblem
        drawCircle(
            color = AmberTertiary.copy(alpha = 0.90f),
            radius = 3.2f,
            center = Offset(cx, cy + 0.6f),
        )
        drawArc(
            color = Color(0xFF9E5A28),
            startAngle = 190f,
            sweepAngle = 160f,
            useCenter = true,
            topLeft = Offset(cx - 3.6f, cy - 3.0f),
            size = Size(7.2f, 4.4f),
        )
    }
}

/**
 * Ultra-subtle woodland twilight canopy & drifting golden acorns/leaves backdrop for Mama's UI,
 * with a quiet resting squirrel silhouette perched on a branch near the lower corner.
 */
@Composable
fun SquirrelCanopyBackdrop(
    modifier: Modifier = Modifier,
    animated: Boolean = true,
) {
    val moving = animated && !LocalReduceMotion.current
    val drift: Float
    val breathe: Float
    if (moving) {
        val transition = rememberInfiniteTransition(label = "squirrel_canopy")
        drift = transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 18000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "leaf_drift",
        ).value
        breathe = transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 5600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "canopy_breathe",
        ).value
    } else {
        drift = 0f
        breathe = 0.5f
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height

        // Subtle warm amber & twilight cyan canopy glow
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to AmberTertiary.copy(alpha = 0.08f + 0.03f * breathe),
                0.55f to IndigoSecondary.copy(alpha = 0.04f),
                1.0f to Color.Transparent,
                center = Offset(w * 0.85f, h * 0.12f),
                radius = w * 0.65f,
            ),
            radius = w * 0.65f,
            center = Offset(w * 0.85f, h * 0.12f),
        )

        // Quiet curved branch + tiny perched squirrel silhouette near lower right
        val branchY = h * 0.92f
        val branch = Path().apply {
            moveTo(w * 0.55f, branchY + 8f)
            quadraticTo(w * 0.78f, branchY - 10f, w, branchY + 2f)
        }
        drawPath(
            path = branch,
            color = AmberTertiary.copy(alpha = 0.12f),
            style = Stroke(width = 1.6f, cap = StrokeCap.Round),
        )
        drawPerchedSquirrelSilhouette(
            perch = Offset(w * 0.82f, branchY - 3f),
            scale = (w * 0.052f).coerceIn(16f, 28f),
            color = AmberTertiary.copy(alpha = 0.12f),
        )

        // 4 slow drifting tiny golden leaves/acorns
        for (i in 0 until 4) {
            val phase = (drift + i * 0.26f) % 1f
            val baseX = w * (0.12f + i * 0.24f)
            val swayX = sin((phase * 2.0 * PI) + i).toFloat() * 20f
            val ly = h * (0.06f + phase * 0.80f)
            val angle = -24f + cos((phase * 2.0 * PI) + i).toFloat() * 20f
            val tint = if (i % 2 == 0) AmberTertiary else CyanPrimary
            val fade = sin(phase * PI).toFloat().coerceIn(0f, 1f)
            drawDriftingLeaf(
                center = Offset(baseX + swayX, ly),
                length = 18f + (i % 2) * 6f,
                angleDeg = angle,
                color = tint.copy(alpha = 0.10f * fade),
            )
        }
    }
}

private fun DrawScope.drawDriftingLeaf(
    center: Offset,
    length: Float,
    angleDeg: Float,
    color: Color,
) {
    rotate(degrees = angleDeg, pivot = center) {
        val half = length / 2f
        val w = length * 0.34f
        val leaf = Path().apply {
            moveTo(center.x - half, center.y)
            quadraticTo(center.x, center.y - w, center.x + half, center.y)
            quadraticTo(center.x, center.y + w, center.x - half, center.y)
            close()
        }
        drawPath(path = leaf, color = color)
    }
}

private fun DrawScope.drawPerchedSquirrelSilhouette(
    perch: Offset,
    scale: Float,
    color: Color,
) {
    val px = perch.x
    val py = perch.y
    // Curled tail
    val tail = Path().apply {
        moveTo(px + scale * 0.12f, py)
        cubicTo(
            px + scale * 0.56f, py - scale * 0.06f,
            px + scale * 0.64f, py - scale * 0.72f,
            px + scale * 0.28f, py - scale * 0.88f,
        )
        cubicTo(
            px + scale * 0.08f, py - scale * 0.94f,
            px + scale * 0.06f, py - scale * 0.64f,
            px + scale * 0.24f, py - scale * 0.50f,
        )
        close()
    }
    drawPath(path = tail, color = color)
    // Body + head facing left
    val body = Path().apply {
        moveTo(px + scale * 0.16f, py)
        cubicTo(px + scale * 0.22f, py - scale * 0.44f, px - scale * 0.14f, py - scale * 0.62f, px - scale * 0.34f, py - scale * 0.50f)
        cubicTo(px - scale * 0.48f, py - scale * 0.40f, px - scale * 0.34f, py - scale * 0.16f, px - scale * 0.18f, py)
        close()
    }
    drawPath(path = body, color = color)
}
