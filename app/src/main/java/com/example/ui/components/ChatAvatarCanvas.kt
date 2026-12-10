package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.avatar.AvatarAttire
import com.example.avatar.AvatarAura
import com.example.avatar.AvatarForm
import com.example.avatar.AvatarHairStyle
import com.example.avatar.AvatarMood
import com.example.avatar.AvatarState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun CompanionAvatar(
    state: AvatarState,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    isThinking: Boolean = false,
) {
    val activeMood = if (isThinking) AvatarMood.THINKING else state.mood
    val effectiveEnergy = if (isThinking) 0.95f else state.energy.coerceIn(0.2f, 1.0f)

    val primaryColor by animateColorAsState(
        targetValue = Color(state.palette.primaryHex),
        animationSpec = tween(durationMillis = 450),
        label = "avatar_primary",
    )
    val secondaryColor by animateColorAsState(
        targetValue = Color(state.palette.secondaryHex),
        animationSpec = tween(durationMillis = 450),
        label = "avatar_secondary",
    )

    val pulseDurationMs = (2400 - (effectiveEnergy * 1200f)).toInt().coerceIn(850, 2400)
    val orbitDurationMs = (9000 - (effectiveEnergy * 4500f)).toInt().coerceIn(2600, 9000)

    val infiniteTransition = rememberInfiniteTransition(label = "avatar_motion")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = pulseDurationMs, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "avatar_pulse",
    )
    val orbitAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = orbitDurationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "avatar_orbit",
    )
    val blinkCycle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "avatar_blink",
    )
    val blinkOpenness = when {
        blinkCycle in 0.93f..0.96f -> (0.96f - blinkCycle) / 0.03f
        blinkCycle in 0.96f..0.99f -> (blinkCycle - 0.96f) / 0.03f
        else -> 1f
    }.coerceIn(0.08f, 1f)

    Canvas(modifier = modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val minDim = this.size.minDimension
        val center = Offset(cx, cy)

        // Deep obsidian portrait disc with subtle luminous rim
        val backdropRadius = minDim * 0.48f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    lerp(Color(0xFF0E1320), primaryColor, 0.22f + 0.08f * pulse),
                    lerp(Color(0xFF090B12), secondaryColor, 0.14f),
                    Color(0xFF06070B),
                ),
                center = Offset(cx, cy - minDim * 0.06f),
                radius = backdropRadius,
            ),
            radius = backdropRadius,
            center = center,
        )

        // Subtle volumetric glow
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    primaryColor.copy(alpha = 0.28f + 0.14f * pulse),
                    secondaryColor.copy(alpha = 0.10f),
                    Color.Transparent,
                ),
                center = center,
                radius = minDim * 0.50f,
            ),
            radius = minDim * 0.50f,
            center = center,
        )

        // Aura layer behind figure/core
        drawAura(
            aura = state.aura,
            center = center,
            minDim = minDim,
            primary = primaryColor,
            secondary = secondaryColor,
            orbitAngle = orbitAngle,
            pulse = pulse,
        )

        if (state.form.isHuman) {
            val clipCircle = Path().apply {
                addOval(
                    Rect(
                        left = cx - backdropRadius,
                        top = cy - backdropRadius,
                        right = cx + backdropRadius,
                        bottom = cy + backdropRadius,
                    )
                )
            }
            clipPath(clipCircle) {
                drawHumanAvatar(
                    state = state,
                    activeMood = activeMood,
                    center = center,
                    minDim = minDim,
                    primary = primaryColor,
                    secondary = secondaryColor,
                    pulse = pulse,
                    orbitAngle = orbitAngle,
                    blinkOpenness = blinkOpenness,
                )
            }
        } else {
            val baseRadius = minDim * 0.33f
            val breathScale = 1f + (pulse - 0.5f) * (0.08f * effectiveEnergy)
            val radius = baseRadius * breathScale
            val tilt = when (activeMood) {
                AvatarMood.CURIOUS -> -8f + (pulse * 4f)
                AvatarMood.THINKING -> orbitAngle * 0.22f
                else -> 0f
            }
            rotate(degrees = tilt, pivot = center) {
                drawGeometricForm(
                    form = state.form,
                    center = center,
                    radius = radius,
                    primary = primaryColor,
                    secondary = secondaryColor,
                    pulse = pulse,
                )
            }
            drawGeometricMoodCore(
                mood = activeMood,
                center = center,
                radius = radius,
                orbitAngle = orbitAngle,
                pulse = pulse,
                blinkOpenness = blinkOpenness,
            )
        }

        // Precision outer specular glass border
        drawCircle(
            brush = Brush.linearGradient(
                colors = listOf(
                    primaryColor.copy(alpha = 0.55f),
                    Color.White.copy(alpha = 0.16f),
                    secondaryColor.copy(alpha = 0.45f),
                ),
                start = Offset(cx - backdropRadius, cy - backdropRadius),
                end = Offset(cx + backdropRadius, cy + backdropRadius),
            ),
            radius = backdropRadius,
            center = center,
            style = Stroke(width = (minDim * 0.026f).coerceAtLeast(1.2f)),
        )
    }
}

private fun DrawScope.drawHumanAvatar(
    state: AvatarState,
    activeMood: AvatarMood,
    center: Offset,
    minDim: Float,
    primary: Color,
    secondary: Color,
    pulse: Float,
    orbitAngle: Float,
    blinkOpenness: Float,
) {
    val cx = center.x
    val breathY = (pulse - 0.5f) * minDim * 0.018f
    val headTilt = when (activeMood) {
        AvatarMood.CURIOUS -> -6f + pulse * 2.5f
        AvatarMood.HAPPY -> 2f - pulse * 2f
        else -> 0f
    }

    val isStructured = state.form == AvatarForm.HUMAN_MASC
    val isFemme = state.form == AvatarForm.HUMAN_FEMME
    val isCyber = state.form == AvatarForm.HUMAN_CYBER

    val shoulderHalfW = minDim * when {
        isStructured -> 0.41f
        isFemme -> 0.34f
        else -> 0.37f
    }
    val headRadiusX = minDim * when {
        isStructured -> 0.175f
        isFemme -> 0.165f
        else -> 0.17f
    }
    val headRadiusY = minDim * 0.205f
    val headCenter = Offset(cx, center.y - minDim * 0.08f + breathY)
    val shoulderTopY = center.y + minDim * 0.16f + breathY

    val skinLight = if (isCyber) {
        lerp(Color(0xFFD9E6F2), primary, 0.22f)
    } else {
        lerp(Color(0xFFF0D5C5), primary, 0.10f)
    }
    val skinShadow = if (isCyber) {
        lerp(Color(0xFF7B8FA6), secondary, 0.32f)
    } else {
        lerp(Color(0xFFC09684), secondary, 0.20f)
    }
    val hairDark = lerp(Color(0xFF131826), secondary, 0.42f)
    val hairHighlight = lerp(Color(0xFF283450), primary, 0.65f)
    val garmentDark = lerp(Color(0xFF0E1320), secondary, 0.34f)
    val garmentMid = lerp(Color(0xFF192236), primary, 0.26f)

    // Back hair layer behind neck & shoulders
    drawHumanBackHair(
        hair = state.hair,
        headCenter = headCenter,
        headRx = headRadiusX,
        headRy = headRadiusY,
        minDim = minDim,
        hairDark = hairDark,
        hairHighlight = hairHighlight,
    )

    // Upper body & attire
    drawHumanUpperBody(
        attire = state.attire,
        cx = cx,
        shoulderTopY = shoulderTopY,
        shoulderHalfW = shoulderHalfW,
        bottomY = center.y + minDim * 0.52f,
        minDim = minDim,
        garmentDark = garmentDark,
        garmentMid = garmentMid,
        primary = primary,
        secondary = secondary,
        pulse = pulse,
    )

    // Neck with soft chin shadow
    val neckHalfW = headRadiusX * (if (isStructured) 0.40f else 0.33f)
    val neckPath = Path().apply {
        moveTo(cx - neckHalfW, headCenter.y + headRadiusY * 0.65f)
        lineTo(cx + neckHalfW, headCenter.y + headRadiusY * 0.65f)
        lineTo(cx + neckHalfW * 1.18f, shoulderTopY + minDim * 0.08f)
        quadraticTo(cx, shoulderTopY + minDim * 0.13f, cx - neckHalfW * 1.18f, shoulderTopY + minDim * 0.08f)
        close()
    }
    drawPath(
        path = neckPath,
        brush = Brush.verticalGradient(
            colors = listOf(skinShadow, skinLight),
            startY = headCenter.y + headRadiusY * 0.65f,
            endY = shoulderTopY + minDim * 0.12f,
        ),
    )

    // Head, face, front hair, and mood expression (with subtle head tilt)
    rotate(degrees = headTilt, pivot = headCenter) {
        // Ears
        val earR = headRadiusX * 0.19f
        drawCircle(color = skinShadow, radius = earR, center = Offset(headCenter.x - headRadiusX * 0.96f, headCenter.y + headRadiusY * 0.06f))
        drawCircle(color = skinShadow, radius = earR, center = Offset(headCenter.x + headRadiusX * 0.96f, headCenter.y + headRadiusY * 0.06f))

        // Sculpted head & jawline
        val chinY = headCenter.y + headRadiusY * (if (isStructured) 0.96f else 1.00f)
        val jawWidth = headRadiusX * (if (isStructured) 0.84f else 0.72f)
        val facePath = Path().apply {
            moveTo(headCenter.x - headRadiusX, headCenter.y - headRadiusY * 0.15f)
            cubicTo(
                headCenter.x - headRadiusX, headCenter.y - headRadiusY * 1.05f,
                headCenter.x + headRadiusX, headCenter.y - headRadiusY * 1.05f,
                headCenter.x + headRadiusX, headCenter.y - headRadiusY * 0.15f,
            )
            cubicTo(
                headCenter.x + headRadiusX, headCenter.y + headRadiusY * 0.45f,
                headCenter.x + jawWidth, chinY - headRadiusY * 0.10f,
                headCenter.x, chinY,
            )
            cubicTo(
                headCenter.x - jawWidth, chinY - headRadiusY * 0.10f,
                headCenter.x - headRadiusX, headCenter.y + headRadiusY * 0.45f,
                headCenter.x - headRadiusX, headCenter.y - headRadiusY * 0.15f,
            )
            close()
        }

        drawPath(
            path = facePath,
            brush = Brush.radialGradient(
                colors = listOf(skinLight, lerp(skinLight, skinShadow, 0.55f), skinShadow),
                center = Offset(headCenter.x - headRadiusX * 0.22f, headCenter.y - headRadiusY * 0.18f),
                radius = headRadiusY * 1.35f,
            ),
        )
        // Rim light along cheek
        drawPath(
            path = facePath,
            color = primary.copy(alpha = 0.42f),
            style = Stroke(width = (minDim * 0.014f).coerceAtLeast(0.8f)),
        )

        // Subtle cybernetic cheek conduits if HUMAN_CYBER
        if (isCyber) {
            val lineW = (minDim * 0.012f).coerceAtLeast(0.8f)
            drawLine(
                color = primary.copy(alpha = 0.85f),
                start = Offset(headCenter.x - headRadiusX * 0.78f, headCenter.y + headRadiusY * 0.22f),
                end = Offset(headCenter.x - headRadiusX * 0.42f, headCenter.y + headRadiusY * 0.40f),
                strokeWidth = lineW,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = primary.copy(alpha = 0.85f),
                start = Offset(headCenter.x + headRadiusX * 0.78f, headCenter.y + headRadiusY * 0.22f),
                end = Offset(headCenter.x + headRadiusX * 0.42f, headCenter.y + headRadiusY * 0.40f),
                strokeWidth = lineW,
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = primary,
                radius = minDim * 0.016f,
                center = Offset(headCenter.x, headCenter.y - headRadiusY * 0.48f),
            )
        }

        // Expressive eyes, brows, nose glint, and mouth
        drawHumanExpression(
            mood = activeMood,
            headCenter = headCenter,
            headRx = headRadiusX,
            headRy = headRadiusY,
            primary = primary,
            pulse = pulse,
            orbitAngle = orbitAngle,
            blinkOpenness = blinkOpenness,
        )

        // Front hair bangs & luminous crown highlights
        drawHumanFrontHair(
            hair = state.hair,
            headCenter = headCenter,
            headRx = headRadiusX,
            headRy = headRadiusY,
            hairDark = hairDark,
            hairHighlight = hairHighlight,
            primary = primary,
        )
    }
}

private fun DrawScope.drawHumanBackHair(
    hair: AvatarHairStyle,
    headCenter: Offset,
    headRx: Float,
    headRy: Float,
    minDim: Float,
    hairDark: Color,
    hairHighlight: Color,
) {
    val hairBrush = Brush.verticalGradient(
        colors = listOf(hairHighlight, hairDark),
        startY = headCenter.y - headRy * 1.25f,
        endY = headCenter.y + minDim * 0.45f,
    )
    when (hair) {
        AvatarHairStyle.FLOWING -> {
            val path = Path().apply {
                moveTo(headCenter.x - headRx * 1.18f, headCenter.y - headRy * 0.35f)
                cubicTo(
                    headCenter.x - headRx * 1.25f, headCenter.y - headRy * 1.32f,
                    headCenter.x + headRx * 1.25f, headCenter.y - headRy * 1.32f,
                    headCenter.x + headRx * 1.18f, headCenter.y - headRy * 0.35f,
                )
                cubicTo(
                    headCenter.x + headRx * 1.55f, headCenter.y + headRy * 0.90f,
                    headCenter.x + headRx * 1.65f, headCenter.y + headRy * 1.80f,
                    headCenter.x + headRx * 1.20f, headCenter.y + headRy * 2.10f,
                )
                lineTo(headCenter.x - headRx * 1.20f, headCenter.y + headRy * 2.10f)
                cubicTo(
                    headCenter.x - headRx * 1.65f, headCenter.y + headRy * 1.80f,
                    headCenter.x - headRx * 1.55f, headCenter.y + headRy * 0.90f,
                    headCenter.x - headRx * 1.18f, headCenter.y - headRy * 0.35f,
                )
                close()
            }
            drawPath(path = path, brush = hairBrush)
        }
        AvatarHairStyle.BOB -> {
            val path = Path().apply {
                moveTo(headCenter.x - headRx * 1.18f, headCenter.y - headRy * 0.30f)
                cubicTo(
                    headCenter.x - headRx * 1.20f, headCenter.y - headRy * 1.30f,
                    headCenter.x + headRx * 1.20f, headCenter.y - headRy * 1.30f,
                    headCenter.x + headRx * 1.18f, headCenter.y - headRy * 0.30f,
                )
                cubicTo(
                    headCenter.x + headRx * 1.35f, headCenter.y + headRy * 0.55f,
                    headCenter.x + headRx * 1.15f, headCenter.y + headRy * 1.12f,
                    headCenter.x + headRx * 0.72f, headCenter.y + headRy * 1.15f,
                )
                lineTo(headCenter.x - headRx * 0.72f, headCenter.y + headRy * 1.15f)
                cubicTo(
                    headCenter.x - headRx * 1.15f, headCenter.y + headRy * 1.12f,
                    headCenter.x - headRx * 1.35f, headCenter.y + headRy * 0.55f,
                    headCenter.x - headRx * 1.18f, headCenter.y - headRy * 0.30f,
                )
                close()
            }
            drawPath(path = path, brush = hairBrush)
        }
        AvatarHairStyle.BUN -> {
            // High sculpted updo bun
            drawCircle(
                brush = hairBrush,
                radius = headRx * 0.56f,
                center = Offset(headCenter.x, headCenter.y - headRy * 1.24f),
            )
            drawCircle(
                color = hairHighlight.copy(alpha = 0.6f),
                radius = headRx * 0.56f,
                center = Offset(headCenter.x, headCenter.y - headRy * 1.24f),
                style = Stroke(width = (minDim * 0.015f).coerceAtLeast(1f)),
            )
            drawOval(
                brush = hairBrush,
                topLeft = Offset(headCenter.x - headRx * 1.10f, headCenter.y - headRy * 1.05f),
                size = Size(headRx * 2.20f, headRy * 1.35f),
            )
        }
        AvatarHairStyle.SPIKED, AvatarHairStyle.SHORT -> {
            drawOval(
                brush = hairBrush,
                topLeft = Offset(headCenter.x - headRx * 1.12f, headCenter.y - headRy * 1.14f),
                size = Size(headRx * 2.24f, headRy * 1.45f),
            )
        }
    }
}

private fun DrawScope.drawHumanFrontHair(
    hair: AvatarHairStyle,
    headCenter: Offset,
    headRx: Float,
    headRy: Float,
    hairDark: Color,
    hairHighlight: Color,
    primary: Color,
) {
    val brush = Brush.linearGradient(
        colors = listOf(hairHighlight, hairDark),
        start = Offset(headCenter.x - headRx, headCenter.y - headRy),
        end = Offset(headCenter.x + headRx, headCenter.y),
    )

    val crownPath = Path().apply {
        when (hair) {
            AvatarHairStyle.SPIKED -> {
                moveTo(headCenter.x - headRx * 1.06f, headCenter.y - headRy * 0.05f)
                lineTo(headCenter.x - headRx * 1.12f, headCenter.y - headRy * 0.72f)
                lineTo(headCenter.x - headRx * 0.62f, headCenter.y - headRy * 1.26f)
                lineTo(headCenter.x - headRx * 0.15f, headCenter.y - headRy * 1.02f)
                lineTo(headCenter.x + headRx * 0.25f, headCenter.y - headRy * 1.34f)
                lineTo(headCenter.x + headRx * 0.72f, headCenter.y - headRy * 1.08f)
                lineTo(headCenter.x + headRx * 1.14f, headCenter.y - headRy * 0.65f)
                lineTo(headCenter.x + headRx * 1.05f, headCenter.y - headRy * 0.05f)
                quadraticTo(headCenter.x + headRx * 0.45f, headCenter.y - headRy * 0.56f, headCenter.x, headCenter.y - headRy * 0.34f)
                quadraticTo(headCenter.x - headRx * 0.45f, headCenter.y - headRy * 0.56f, headCenter.x - headRx * 1.06f, headCenter.y - headRy * 0.05f)
                close()
            }
            AvatarHairStyle.SHORT -> {
                moveTo(headCenter.x - headRx * 1.02f, headCenter.y - headRy * 0.18f)
                cubicTo(
                    headCenter.x - headRx * 1.08f, headCenter.y - headRy * 1.16f,
                    headCenter.x + headRx * 1.08f, headCenter.y - headRy * 1.16f,
                    headCenter.x + headRx * 1.02f, headCenter.y - headRy * 0.18f,
                )
                quadraticTo(headCenter.x, headCenter.y - headRy * 0.62f, headCenter.x - headRx * 1.02f, headCenter.y - headRy * 0.18f)
                close()
            }
            else -> {
                // Sweeping side-part bangs framing forehead
                moveTo(headCenter.x - headRx * 1.08f, headCenter.y + headRy * 0.10f)
                cubicTo(
                    headCenter.x - headRx * 1.16f, headCenter.y - headRy * 1.24f,
                    headCenter.x + headRx * 1.16f, headCenter.y - headRy * 1.24f,
                    headCenter.x + headRx * 1.08f, headCenter.y + headRy * 0.10f,
                )
                quadraticTo(
                    headCenter.x + headRx * 0.72f, headCenter.y - headRy * 0.48f,
                    headCenter.x + headRx * 0.18f, headCenter.y - headRy * 0.30f,
                )
                quadraticTo(
                    headCenter.x - headRx * 0.28f, headCenter.y - headRy * 0.52f,
                    headCenter.x - headRx * 1.08f, headCenter.y + headRy * 0.10f,
                )
                close()
            }
        }
    }

    drawPath(path = crownPath, brush = brush)
    // Luminous hair sheen arc
    drawArc(
        color = primary.copy(alpha = 0.50f),
        startAngle = 215f,
        sweepAngle = 110f,
        useCenter = false,
        topLeft = Offset(headCenter.x - headRx * 0.82f, headCenter.y - headRy * 0.92f),
        size = Size(headRx * 1.64f, headRy * 0.90f),
        style = Stroke(width = (headRx * 0.10f).coerceAtLeast(1.0f), cap = StrokeCap.Round),
    )
}

private fun DrawScope.drawHumanUpperBody(
    attire: AvatarAttire,
    cx: Float,
    shoulderTopY: Float,
    shoulderHalfW: Float,
    bottomY: Float,
    minDim: Float,
    garmentDark: Color,
    garmentMid: Color,
    primary: Color,
    secondary: Color,
    pulse: Float,
) {
    val bodyBrush = Brush.verticalGradient(
        colors = listOf(garmentMid, garmentDark),
        startY = shoulderTopY - minDim * 0.05f,
        endY = bottomY,
    )
    val accentStroke = (minDim * 0.018f).coerceAtLeast(1.1f)

    // Base torso silhouette
    val torsoPath = Path().apply {
        moveTo(cx - shoulderHalfW * 1.08f, bottomY)
        cubicTo(
            cx - shoulderHalfW * 1.06f, shoulderTopY + minDim * 0.05f,
            cx - shoulderHalfW * 0.72f, shoulderTopY - minDim * 0.02f,
            cx, shoulderTopY - minDim * 0.01f,
        )
        cubicTo(
            cx + shoulderHalfW * 0.72f, shoulderTopY - minDim * 0.02f,
            cx + shoulderHalfW * 1.06f, shoulderTopY + minDim * 0.05f,
            cx + shoulderHalfW * 1.08f, bottomY,
        )
        close()
    }
    drawPath(path = torsoPath, brush = bodyBrush)

    when (attire) {
        AvatarAttire.CLOAK -> {
            // High collar mantle + glowing V lapel
            val collarPath = Path().apply {
                moveTo(cx - shoulderHalfW * 0.42f, shoulderTopY - minDim * 0.04f)
                lineTo(cx, shoulderTopY + minDim * 0.18f)
                lineTo(cx + shoulderHalfW * 0.42f, shoulderTopY - minDim * 0.04f)
            }
            drawPath(
                path = collarPath,
                color = primary.copy(alpha = 0.75f),
                style = Stroke(width = accentStroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            // Glowing clasp gem
            drawCircle(
                color = primary.copy(alpha = 0.8f + 0.2f * pulse),
                radius = minDim * 0.028f,
                center = Offset(cx, shoulderTopY + minDim * 0.19f),
            )
        }
        AvatarAttire.JACKET -> {
            // Structured cyber lapels & vertical glowing seams
            drawLine(
                color = primary.copy(alpha = 0.72f),
                start = Offset(cx - shoulderHalfW * 0.34f, shoulderTopY + minDim * 0.01f),
                end = Offset(cx - shoulderHalfW * 0.18f, bottomY),
                strokeWidth = accentStroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = primary.copy(alpha = 0.72f),
                start = Offset(cx + shoulderHalfW * 0.34f, shoulderTopY + minDim * 0.01f),
                end = Offset(cx + shoulderHalfW * 0.18f, bottomY),
                strokeWidth = accentStroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = secondary.copy(alpha = 0.55f),
                start = Offset(cx - shoulderHalfW * 0.76f, shoulderTopY + minDim * 0.07f),
                end = Offset(cx - shoulderHalfW * 0.52f, shoulderTopY + minDim * 0.16f),
                strokeWidth = accentStroke * 0.85f,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = secondary.copy(alpha = 0.55f),
                start = Offset(cx + shoulderHalfW * 0.76f, shoulderTopY + minDim * 0.07f),
                end = Offset(cx + shoulderHalfW * 0.52f, shoulderTopY + minDim * 0.16f),
                strokeWidth = accentStroke * 0.85f,
                cap = StrokeCap.Round,
            )
        }
        AvatarAttire.TUNIC -> {
            // Clean glowing sternum crystal & subtle neckline
            drawArc(
                color = primary.copy(alpha = 0.60f),
                startAngle = 15f,
                sweepAngle = 150f,
                useCenter = false,
                topLeft = Offset(cx - shoulderHalfW * 0.36f, shoulderTopY - minDim * 0.05f),
                size = Size(shoulderHalfW * 0.72f, minDim * 0.16f),
                style = Stroke(width = accentStroke, cap = StrokeCap.Round),
            )
            val gemR = minDim * 0.036f
            val gemY = shoulderTopY + minDim * 0.17f
            val gem = Path().apply {
                moveTo(cx, gemY - gemR)
                lineTo(cx + gemR * 0.75f, gemY)
                lineTo(cx, gemY + gemR)
                lineTo(cx - gemR * 0.75f, gemY)
                close()
            }
            drawPath(path = gem, color = primary.copy(alpha = 0.85f + 0.15f * pulse))
        }
        AvatarAttire.ARMOR -> {
            // Layered holographic shoulder pauldrons & chest core
            drawRoundRect(
                color = lerp(garmentMid, primary, 0.25f),
                topLeft = Offset(cx - shoulderHalfW * 0.96f, shoulderTopY - minDim * 0.01f),
                size = Size(shoulderHalfW * 0.56f, minDim * 0.14f),
                cornerRadius = CornerRadius(minDim * 0.05f, minDim * 0.05f),
            )
            drawRoundRect(
                color = lerp(garmentMid, primary, 0.25f),
                topLeft = Offset(cx + shoulderHalfW * 0.40f, shoulderTopY - minDim * 0.01f),
                size = Size(shoulderHalfW * 0.56f, minDim * 0.14f),
                cornerRadius = CornerRadius(minDim * 0.05f, minDim * 0.05f),
            )
            drawCircle(
                color = primary.copy(alpha = 0.85f),
                radius = minDim * (0.042f + 0.008f * pulse),
                center = Offset(cx, shoulderTopY + minDim * 0.17f),
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.85f),
                radius = minDim * 0.018f,
                center = Offset(cx, shoulderTopY + minDim * 0.17f),
            )
        }
    }
}

private fun DrawScope.drawHumanExpression(
    mood: AvatarMood,
    headCenter: Offset,
    headRx: Float,
    headRy: Float,
    primary: Color,
    pulse: Float,
    orbitAngle: Float,
    blinkOpenness: Float,
) {
    val eyeDx = headRx * 0.36f
    val eyeY = headCenter.y + headRy * 0.06f
    val browY = eyeY - headRy * 0.22f
    val mouthY = headCenter.y + headRy * 0.54f
    val strokeW = (headRx * 0.085f).coerceAtLeast(1.0f)
    val darkInk = Color(0xFF0B111E)

    // Eyebrows
    val leftBrowTilt = when (mood) {
        AvatarMood.CURIOUS -> -headRy * 0.06f
        AvatarMood.FOCUSED, AvatarMood.PROTECTIVE -> headRy * 0.05f
        else -> 0f
    }
    val rightBrowTilt = when (mood) {
        AvatarMood.CURIOUS -> headRy * 0.02f
        AvatarMood.FOCUSED, AvatarMood.PROTECTIVE -> headRy * 0.05f
        else -> 0f
    }
    drawLine(
        color = darkInk.copy(alpha = 0.72f),
        start = Offset(headCenter.x - eyeDx - headRx * 0.14f, browY + leftBrowTilt),
        end = Offset(headCenter.x - eyeDx + headRx * 0.14f, browY - leftBrowTilt * 0.6f),
        strokeWidth = strokeW * 0.85f,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = darkInk.copy(alpha = 0.72f),
        start = Offset(headCenter.x + eyeDx - headRx * 0.14f, browY - rightBrowTilt * 0.6f),
        end = Offset(headCenter.x + eyeDx + headRx * 0.14f, browY + rightBrowTilt),
        strokeWidth = strokeW * 0.85f,
        cap = StrokeCap.Round,
    )

    // Eyes
    when (mood) {
        AvatarMood.HAPPY -> {
            drawArc(
                color = darkInk,
                startAngle = 200f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(headCenter.x - eyeDx - headRx * 0.16f, eyeY - headRy * 0.10f),
                size = Size(headRx * 0.32f, headRy * 0.22f),
                style = Stroke(width = strokeW * 1.1f, cap = StrokeCap.Round),
            )
            drawArc(
                color = darkInk,
                startAngle = 200f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(headCenter.x + eyeDx - headRx * 0.16f, eyeY - headRy * 0.10f),
                size = Size(headRx * 0.32f, headRy * 0.22f),
                style = Stroke(width = strokeW * 1.1f, cap = StrokeCap.Round),
            )
        }
        AvatarMood.FOCUSED -> {
            // Sleek luminous visor across eyes
            drawRoundRect(
                color = darkInk.copy(alpha = 0.88f),
                topLeft = Offset(headCenter.x - headRx * 0.76f, eyeY - headRy * 0.12f),
                size = Size(headRx * 1.52f, headRy * 0.24f),
                cornerRadius = CornerRadius(headRy * 0.12f, headRy * 0.12f),
            )
            drawLine(
                color = primary.copy(alpha = 0.92f),
                start = Offset(headCenter.x - headRx * 0.58f, eyeY),
                end = Offset(headCenter.x + headRx * 0.58f, eyeY),
                strokeWidth = strokeW * 1.1f,
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = Color.White,
                radius = headRx * 0.06f,
                center = Offset(headCenter.x + (pulse - 0.5f) * headRx * 0.55f, eyeY),
            )
        }
        else -> {
            val eyeH = (headRy * 0.20f) * blinkOpenness
            val eyeW = headRx * 0.25f
            val gazeX = when (mood) {
                AvatarMood.THINKING -> cos(Math.toRadians(orbitAngle.toDouble())).toFloat() * headRx * 0.05f
                AvatarMood.CURIOUS -> headRx * 0.04f
                else -> 0f
            }
            for (side in listOf(-1f, 1f)) {
                val ex = headCenter.x + side * eyeDx
                // Sclera / luminous iris
                drawOval(
                    color = darkInk,
                    topLeft = Offset(ex - eyeW / 2f, eyeY - eyeH / 2f),
                    size = Size(eyeW, eyeH),
                )
                if (blinkOpenness > 0.35f) {
                    drawCircle(
                        color = primary,
                        radius = (eyeH * 0.38f).coerceAtLeast(1.2f),
                        center = Offset(ex + gazeX, eyeY),
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.92f),
                        radius = (eyeH * 0.16f).coerceAtLeast(0.8f),
                        center = Offset(ex + gazeX - eyeW * 0.12f, eyeY - eyeH * 0.16f),
                    )
                }
            }
        }
    }

    // Subtle nose highlight
    drawLine(
        color = darkInk.copy(alpha = 0.22f),
        start = Offset(headCenter.x, eyeY + headRy * 0.14f),
        end = Offset(headCenter.x - headRx * 0.03f, eyeY + headRy * 0.28f),
        strokeWidth = strokeW * 0.6f,
        cap = StrokeCap.Round,
    )

    // Mouth expression
    when (mood) {
        AvatarMood.HAPPY -> {
            drawArc(
                color = darkInk.copy(alpha = 0.85f),
                startAngle = 15f,
                sweepAngle = 150f,
                useCenter = false,
                topLeft = Offset(headCenter.x - headRx * 0.24f, mouthY - headRy * 0.12f),
                size = Size(headRx * 0.48f, headRy * 0.24f),
                style = Stroke(width = strokeW * 0.95f, cap = StrokeCap.Round),
            )
        }
        AvatarMood.CURIOUS -> {
            drawCircle(
                color = darkInk.copy(alpha = 0.75f),
                radius = headRx * 0.08f,
                center = Offset(headCenter.x + headRx * 0.04f, mouthY),
                style = Stroke(width = strokeW * 0.85f),
            )
        }
        AvatarMood.PROTECTIVE, AvatarMood.FOCUSED -> {
            drawLine(
                color = darkInk.copy(alpha = 0.80f),
                start = Offset(headCenter.x - headRx * 0.18f, mouthY),
                end = Offset(headCenter.x + headRx * 0.18f, mouthY),
                strokeWidth = strokeW * 0.95f,
                cap = StrokeCap.Round,
            )
        }
        AvatarMood.THINKING -> {
            drawLine(
                color = darkInk.copy(alpha = 0.72f),
                start = Offset(headCenter.x - headRx * 0.14f, mouthY + headRy * 0.02f),
                end = Offset(headCenter.x + headRx * 0.16f, mouthY - headRy * 0.03f),
                strokeWidth = strokeW * 0.85f,
                cap = StrokeCap.Round,
            )
        }
        AvatarMood.CALM -> {
            drawArc(
                color = darkInk.copy(alpha = 0.78f),
                startAngle = 25f,
                sweepAngle = 130f,
                useCenter = false,
                topLeft = Offset(headCenter.x - headRx * 0.19f, mouthY - headRy * 0.08f),
                size = Size(headRx * 0.38f, headRy * 0.16f),
                style = Stroke(width = strokeW * 0.85f, cap = StrokeCap.Round),
            )
        }
    }
}

private fun DrawScope.drawAura(
    aura: AvatarAura,
    center: Offset,
    minDim: Float,
    primary: Color,
    secondary: Color,
    orbitAngle: Float,
    pulse: Float,
) {
    val strokeW = (minDim * 0.028f).coerceAtLeast(1.2f)
    when (aura) {
        AvatarAura.NONE -> Unit
        AvatarAura.HALO -> {
            drawCircle(
                color = primary.copy(alpha = 0.28f + 0.25f * pulse),
                radius = minDim * (0.43f + 0.02f * pulse),
                center = center,
                style = Stroke(width = strokeW),
            )
        }
        AvatarAura.SPARKS -> {
            for (i in 0 until 6) {
                val rad = Math.toRadians((orbitAngle + i * 60f).toDouble())
                val dist = minDim * (0.42f + (if (i % 2 == 0) 0.035f else -0.02f) * pulse)
                val px = center.x + (cos(rad) * dist).toFloat()
                val py = center.y + (sin(rad) * dist).toFloat()
                drawCircle(
                    color = if (i % 2 == 0) primary else secondary,
                    radius = (minDim * 0.030f) * (0.7f + 0.4f * pulse),
                    center = Offset(px, py),
                )
            }
        }
        AvatarAura.ORBIT -> {
            rotate(degrees = orbitAngle, pivot = center) {
                drawOval(
                    color = primary.copy(alpha = 0.45f),
                    topLeft = Offset(center.x - minDim * 0.46f, center.y - minDim * 0.19f),
                    size = Size(minDim * 0.92f, minDim * 0.38f),
                    style = Stroke(width = strokeW),
                )
            }
            rotate(degrees = -orbitAngle * 0.7f + 60f, pivot = center) {
                drawOval(
                    color = secondary.copy(alpha = 0.38f),
                    topLeft = Offset(center.x - minDim * 0.44f, center.y - minDim * 0.17f),
                    size = Size(minDim * 0.88f, minDim * 0.34f),
                    style = Stroke(width = strokeW * 0.85f),
                )
            }
        }
        AvatarAura.GRID -> {
            drawCircle(
                color = primary.copy(alpha = 0.18f),
                radius = minDim * 0.44f,
                center = center,
                style = Stroke(width = strokeW * 0.8f),
            )
            rotate(degrees = orbitAngle, pivot = center) {
                drawArc(
                    color = primary.copy(alpha = 0.65f),
                    startAngle = 0f,
                    sweepAngle = 70f,
                    useCenter = false,
                    topLeft = Offset(center.x - minDim * 0.44f, center.y - minDim * 0.44f),
                    size = Size(minDim * 0.88f, minDim * 0.88f),
                    style = Stroke(width = strokeW * 1.1f, cap = StrokeCap.Round),
                )
                drawArc(
                    color = secondary.copy(alpha = 0.55f),
                    startAngle = 180f,
                    sweepAngle = 70f,
                    useCenter = false,
                    topLeft = Offset(center.x - minDim * 0.44f, center.y - minDim * 0.44f),
                    size = Size(minDim * 0.88f, minDim * 0.88f),
                    style = Stroke(width = strokeW * 1.1f, cap = StrokeCap.Round),
                )
            }
        }
    }
}

private fun DrawScope.drawGeometricForm(
    form: AvatarForm,
    center: Offset,
    radius: Float,
    primary: Color,
    secondary: Color,
    pulse: Float,
) {
    val fillBrush = Brush.linearGradient(
        colors = listOf(lerp(primary, Color.White, 0.18f), primary, secondary),
        start = Offset(center.x - radius, center.y - radius),
        end = Offset(center.x + radius, center.y + radius),
    )
    val rimColor = Color.White.copy(alpha = 0.50f)
    val rimWidth = (radius * 0.085f).coerceAtLeast(1.2f)

    when (form) {
        AvatarForm.CRYSTAL -> {
            val path = Path().apply {
                moveTo(center.x, center.y - radius * 1.12f)
                lineTo(center.x + radius * 0.92f, center.y - radius * 0.12f)
                lineTo(center.x, center.y + radius * 1.12f)
                lineTo(center.x - radius * 0.92f, center.y - radius * 0.12f)
                close()
            }
            drawPath(path = path, brush = fillBrush)
            // Upper-left bright crystal facet
            val facet = Path().apply {
                moveTo(center.x, center.y - radius * 1.12f)
                lineTo(center.x, center.y - radius * 0.12f)
                lineTo(center.x - radius * 0.92f, center.y - radius * 0.12f)
                close()
            }
            drawPath(path = facet, color = Color.White.copy(alpha = 0.22f))
            drawPath(path = path, color = rimColor, style = Stroke(width = rimWidth))
        }
        AvatarForm.ORB -> {
            drawCircle(brush = fillBrush, radius = radius, center = center)
            drawCircle(color = rimColor, radius = radius, center = center, style = Stroke(width = rimWidth))
            drawCircle(
                color = Color.White.copy(alpha = 0.28f),
                radius = radius * 0.28f,
                center = Offset(center.x - radius * 0.30f, center.y - radius * 0.32f),
            )
        }
        AvatarForm.STAR -> {
            val path = Path()
            for (i in 0 until 8) {
                val angle = (i * PI / 4.0) - (PI / 2.0)
                val r = if (i % 2 == 0) radius * 1.15f else radius * 0.50f
                val x = center.x + (cos(angle) * r).toFloat()
                val y = center.y + (sin(angle) * r).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path = path, brush = fillBrush)
            drawPath(path = path, color = rimColor, style = Stroke(width = rimWidth))
        }
        AvatarForm.HEX -> {
            val path = Path()
            for (i in 0 until 6) {
                val angle = (i * PI / 3.0) - (PI / 6.0)
                val x = center.x + (cos(angle) * radius * 1.05f).toFloat()
                val y = center.y + (sin(angle) * radius * 1.05f).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path = path, brush = fillBrush)
            drawPath(path = path, color = rimColor, style = Stroke(width = rimWidth))
        }
        AvatarForm.PULSE_RING -> {
            val ringW = radius * 0.34f
            drawCircle(brush = fillBrush, radius = radius * 0.85f, center = center, style = Stroke(width = ringW))
            drawCircle(color = Color(0xFF08080C).copy(alpha = 0.88f), radius = radius * 0.68f, center = center)
            drawCircle(
                color = primary.copy(alpha = 0.45f + 0.35f * pulse),
                radius = radius * (0.28f + 0.12f * pulse),
                center = center,
            )
        }
        else -> Unit
    }
}

private fun DrawScope.drawGeometricMoodCore(
    mood: AvatarMood,
    center: Offset,
    radius: Float,
    orbitAngle: Float,
    pulse: Float,
    blinkOpenness: Float,
) {
    val ink = Color(0xFF06101A)
    val highlight = Color.White.copy(alpha = 0.94f)
    val eyeOffsetX = radius * 0.28f
    val eyeY = center.y - radius * 0.04f
    val strokeW = (radius * 0.12f).coerceAtLeast(1.5f)

    when (mood) {
        AvatarMood.CALM -> {
            val eyeH = radius * 0.22f * blinkOpenness
            drawOval(
                color = highlight,
                topLeft = Offset(center.x - eyeOffsetX - radius * 0.11f, eyeY - eyeH / 2f),
                size = Size(radius * 0.22f, eyeH),
            )
            drawOval(
                color = highlight,
                topLeft = Offset(center.x + eyeOffsetX - radius * 0.11f, eyeY - eyeH / 2f),
                size = Size(radius * 0.22f, eyeH),
            )
            drawLine(
                color = highlight.copy(alpha = 0.72f),
                start = Offset(center.x - radius * 0.16f, center.y + radius * 0.26f),
                end = Offset(center.x + radius * 0.16f, center.y + radius * 0.26f),
                strokeWidth = strokeW * 0.75f,
                cap = StrokeCap.Round,
            )
        }
        AvatarMood.HAPPY -> {
            drawArc(
                color = highlight,
                startAngle = 200f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(center.x - eyeOffsetX - radius * 0.14f, eyeY - radius * 0.10f),
                size = Size(radius * 0.28f, radius * 0.24f),
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
            )
            drawArc(
                color = highlight,
                startAngle = 200f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(center.x + eyeOffsetX - radius * 0.14f, eyeY - radius * 0.10f),
                size = Size(radius * 0.28f, radius * 0.24f),
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
            )
            drawArc(
                color = highlight,
                startAngle = 20f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(center.x - radius * 0.22f, center.y + radius * 0.08f),
                size = Size(radius * 0.44f, radius * 0.28f),
                style = Stroke(width = strokeW * 0.9f, cap = StrokeCap.Round),
            )
        }
        AvatarMood.CURIOUS -> {
            drawCircle(color = highlight, radius = radius * 0.15f, center = Offset(center.x - eyeOffsetX, eyeY - radius * 0.04f))
            drawCircle(color = ink, radius = radius * 0.055f, center = Offset(center.x - eyeOffsetX + radius * 0.03f, eyeY - radius * 0.05f))
            drawCircle(color = highlight, radius = radius * 0.10f, center = Offset(center.x + eyeOffsetX, eyeY + radius * 0.02f))
        }
        AvatarMood.FOCUSED -> {
            drawLine(
                color = highlight,
                start = Offset(center.x - radius * 0.42f, eyeY),
                end = Offset(center.x + radius * 0.42f, eyeY),
                strokeWidth = strokeW * 1.15f,
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = ink,
                radius = radius * 0.07f,
                center = Offset(center.x + (pulse - 0.5f) * radius * 0.35f, eyeY),
            )
        }
        AvatarMood.PROTECTIVE -> {
            val chevron = Path().apply {
                moveTo(center.x - radius * 0.34f, center.y - radius * 0.10f)
                lineTo(center.x, center.y + radius * 0.28f)
                lineTo(center.x + radius * 0.34f, center.y - radius * 0.10f)
            }
            drawPath(
                path = chevron,
                color = highlight,
                style = Stroke(width = strokeW * 1.1f, cap = StrokeCap.Round),
            )
            drawCircle(
                color = highlight,
                radius = radius * 0.09f,
                center = Offset(center.x, center.y - radius * 0.24f),
            )
        }
        AvatarMood.THINKING -> {
            for (i in 0 until 3) {
                val rad = Math.toRadians((orbitAngle * 1.5f + i * 120f).toDouble())
                val dx = (cos(rad) * radius * 0.28f).toFloat()
                val dy = (sin(rad) * radius * 0.28f).toFloat()
                drawCircle(
                    color = highlight.copy(alpha = 0.65f + 0.35f * pulse),
                    radius = radius * 0.095f,
                    center = Offset(center.x + dx, center.y + dy),
                )
            }
        }
    }
}
