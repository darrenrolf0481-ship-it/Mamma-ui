package com.example.ui.components

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import com.example.avatar.AvatarAura
import com.example.avatar.AvatarForm
import com.example.avatar.AvatarMood
import com.example.avatar.AvatarState
import kotlin.math.PI
import kotlin.math.sin

/**
 * Pure Jetpack Compose Canvas port of mama-ui-avatar's `SageAvatar.tsx` (160x160 SVG viewBox):
 * pearlescent metallic shell, side ear-pods, cosmic-glass face visor with reflection & diamond jewel,
 * Halo / Lynx / Crown headpieces, glowing mood eyes, blush marks, animated equalizer bars, and stars.
 */
internal fun DrawScope.drawSageVisorAvatar(
    state: AvatarState,
    activeMood: AvatarMood,
    center: Offset,
    minDim: Float,
    light: Color,
    shade: Color,
    pulse: Float,
    sway: Float,
    energy: Float,
    orbitAngle: Float,
    blinkOpenness: Float,
    isThinking: Boolean,
    highDetail: Boolean,
    motion: AvatarMotionFrame = AvatarMotionFrame(),
) {
    val scaleFactor = minDim / 160f
    val originX = center.x - 80f * scaleFactor
    val originY = center.y - 80f * scaleFactor
    fun px(x: Float): Float = originX + x * scaleFactor
    fun py(y: Float): Float = originY + y * scaleFactor
    fun ps(v: Float): Float = v * scaleFactor

    val bloom = (energy + motion.glowBoost * 0.35f).coerceIn(0.2f, 1.0f)

    // 1. Ambient mist aura + floating ground shadow
    val mistBrush = Brush.radialGradient(
        colors = listOf(
            light.copy(alpha = (0.55f * bloom).coerceIn(0.12f, 0.65f)),
            shade.copy(alpha = 0f),
        ),
        center = Offset(px(80f), py(81f)),
        radius = ps(79f),
    )
    drawCircle(
        brush = mistBrush,
        radius = ps(79f),
        center = Offset(px(80f), py(81f)),
    )
    drawOval(
        brush = Brush.radialGradient(
            colors = listOf(light.copy(alpha = 0.32f * bloom), Color.Transparent),
            center = Offset(px(80f), py(148f)),
            radius = ps(34f),
        ),
        topLeft = Offset(px(48f), py(144f)),
        size = Size(ps(64f), ps(8f)),
    )

    // 2. Gleam stars & floating dots (shown when aura != NONE and size has room)
    if (state.aura != AvatarAura.NONE) {
        val gleamAlpha = (0.45f + 0.50f * pulse).coerceIn(0.30f, 0.98f)
        drawFourPointStar(cx = px(19f), cy = py(40f), rx = ps(9f), ry = ps(10f), color = light.copy(alpha = gleamAlpha))
        drawFourPointStar(cx = px(136f), cy = py(120f), rx = ps(10.5f), ry = ps(11.5f), color = light.copy(alpha = gleamAlpha * 0.92f))
        if (highDetail) {
            drawCircle(color = light.copy(alpha = gleamAlpha * 0.85f), radius = ps(2.0f), center = Offset(px(31f), py(128f)))
            drawCircle(color = light.copy(alpha = gleamAlpha * 0.90f), radius = ps(2.5f), center = Offset(px(146f), py(47f)))
            drawCircle(color = light.copy(alpha = gleamAlpha * 0.80f), radius = ps(1.8f), center = Offset(px(113f), py(19f)))
        }
    }

    // 3. Head float + dynamic reaction motion (bounce, sway, nod, shake, tilt)
    val floatOffsetX = (motion.bodySwayX + motion.headShakeX) * minDim
    val floatOffsetY = ps(-4.2f * pulse) + (motion.bodyBounceY + motion.headNodY) * minDim
    val baseRotation = when {
        isThinking -> sway * 5.2f
        activeMood == AvatarMood.CURIOUS -> -3.2f + sway * 1.4f
        activeMood == AvatarMood.HAPPY -> sway * 1.8f
        else -> sway * 1.0f
    }
    val headRotation = baseRotation + motion.bodyTiltDeg * 0.65f + motion.headTiltDeg

    val shellBrush = Brush.linearGradient(
        0.00f to Color.White,
        0.27f to light,
        0.78f to shade,
        1.00f to Color(0xFF20254C),
        start = Offset(px(21f), py(12f)),
        end = Offset(px(76f), py(140f)),
    )

    scale(scale = motion.bodyScale, pivot = Offset(px(80f), py(86f))) {
    withTransform({
        translate(left = floatOffsetX, top = floatOffsetY)
        rotate(degrees = headRotation, pivot = Offset(px(80f), py(86f)))
    }) {
        // 3a. Headpiece (Halo / Lynx / Crown)
        when (state.form) {
            AvatarForm.SAGE_HALO -> {
                rotate(degrees = -8f, pivot = Offset(px(80f), py(29f))) {
                    // Outer bloom
                    drawOval(
                        color = light.copy(alpha = 0.28f * bloom),
                        topLeft = Offset(px(46f), py(20f)),
                        size = Size(ps(68f), ps(18f)),
                        style = Stroke(width = ps(10f)),
                    )
                    drawOval(
                        color = light,
                        topLeft = Offset(px(46f), py(20f)),
                        size = Size(ps(68f), ps(18f)),
                        style = Stroke(width = ps(4.8f)),
                    )
                }
            }
            AvatarForm.SAGE_CROWN -> {
                val crown = Path().apply {
                    moveTo(px(51f), py(50f))
                    lineTo(px(44f), py(17f))
                    lineTo(px(66f), py(32f))
                    lineTo(px(80f), py(8f))
                    lineTo(px(94f), py(32f))
                    lineTo(px(116f), py(17f))
                    lineTo(px(109f), py(50f))
                    close()
                }
                drawPath(path = crown, brush = shellBrush)
                drawPath(
                    path = crown,
                    color = light,
                    style = Stroke(width = ps(2f), join = StrokeJoin.Round),
                )
            }
            AvatarForm.SAGE_LYNX -> {
                for (mirror in listOf(false, true)) {
                    fun mx(x: Float): Float = if (mirror) px(160f - x) else px(x)
                    val outerEar = Path().apply {
                        moveTo(mx(28f), py(76f))
                        quadraticTo(mx(20f), py(41f), mx(29f), py(15f))
                        quadraticTo(mx(51f), py(21f), mx(66f), py(49f))
                        close()
                    }
                    drawPath(path = outerEar, brush = shellBrush)
                    drawPath(
                        path = outerEar,
                        color = light,
                        style = Stroke(width = ps(2f), join = StrokeJoin.Round),
                    )
                    val innerEar = Path().apply {
                        moveTo(mx(34f), py(56f))
                        lineTo(mx(34f), py(28f))
                        lineTo(mx(56f), py(44f))
                        close()
                    }
                    drawPath(path = innerEar, color = Color(0xFF202043))
                }
            }
            AvatarForm.SAGE_VEIL -> {
                val drape = Path().apply {
                    moveTo(px(48f), py(46f))
                    quadraticTo(px(34f), py(18f), px(80f), py(12f))
                    quadraticTo(px(126f), py(18f), px(112f), py(46f))
                    quadraticTo(px(98f), py(28f), px(80f), py(26f))
                    quadraticTo(px(62f), py(28f), px(48f), py(46f))
                    close()
                }
                drawPath(path = drape, color = light.copy(alpha = 0.28f * bloom))
                drawLine(
                    color = light.copy(alpha = 0.55f),
                    start = Offset(px(42f), py(58f)),
                    end = Offset(px(36f), py(124f)),
                    strokeWidth = ps(3.2f),
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = light.copy(alpha = 0.55f),
                    start = Offset(px(118f), py(58f)),
                    end = Offset(px(124f), py(124f)),
                    strokeWidth = ps(3.2f),
                    cap = StrokeCap.Round,
                )
            }
            AvatarForm.SAGE_CREST -> {
                val leftFin = Path().apply {
                    moveTo(px(58f), py(48f))
                    lineTo(px(46f), py(16f))
                    quadraticTo(px(62f), py(28f), px(70f), py(46f))
                    close()
                }
                val rightFin = Path().apply {
                    moveTo(px(102f), py(48f))
                    lineTo(px(114f), py(16f))
                    quadraticTo(px(98f), py(28f), px(90f), py(46f))
                    close()
                }
                val spike = Path().apply {
                    moveTo(px(72f), py(44f))
                    lineTo(px(80f), py(8f))
                    lineTo(px(88f), py(44f))
                    close()
                }
                drawPath(path = leftFin, brush = shellBrush)
                drawPath(path = rightFin, brush = shellBrush)
                drawPath(path = leftFin, color = light, style = Stroke(width = ps(1.6f), join = StrokeJoin.Round))
                drawPath(path = rightFin, color = light, style = Stroke(width = ps(1.6f), join = StrokeJoin.Round))
                drawPath(path = spike, color = light)
            }
            else -> Unit
        }

        // 3b. Left & right side ear-pods
        for (mirror in listOf(false, true)) {
            val leftX = if (mirror) px(125f) else px(10f)
            drawRoundRect(
                brush = shellBrush,
                topLeft = Offset(leftX, py(68f)),
                size = Size(ps(25f), ps(39f)),
                cornerRadius = CornerRadius(ps(12f), ps(12f)),
            )
            val highlightX = if (mirror) px(145f) else px(15f)
            drawLine(
                color = Color.White.copy(alpha = 0.92f),
                start = Offset(highlightX, py(82f)),
                end = Offset(highlightX, py(93f)),
                strokeWidth = ps(3f),
                cap = StrokeCap.Round,
            )
        }

        // 3c. Main pearlescent head shell
        drawRoundRect(
            brush = shellBrush,
            topLeft = Offset(px(21f), py(40f)),
            size = Size(ps(118f), ps(94f)),
            cornerRadius = CornerRadius(ps(43f), ps(43f)),
        )
        drawRoundRect(
            color = light,
            topLeft = Offset(px(21f), py(40f)),
            size = Size(ps(118f), ps(94f)),
            cornerRadius = CornerRadius(ps(43f), ps(43f)),
            style = Stroke(width = ps(1.6f)),
        )

        // 3d. Deep cosmic-glass face visor
        val glassBrush = Brush.radialGradient(
            0.00f to Color(0xFF394877),
            0.66f to Color(0xFF080E25),
            1.00f to Color(0xFF161638),
            center = Offset(px(80f), py(61f)),
            radius = ps(68f),
        )
        drawRoundRect(
            brush = glassBrush,
            topLeft = Offset(px(29f), py(53f)),
            size = Size(ps(102f), ps(71f)),
            cornerRadius = CornerRadius(ps(33f), ps(33f)),
        )
        drawRoundRect(
            color = Color(0x99FFFFFF),
            topLeft = Offset(px(29f), py(53f)),
            size = Size(ps(102f), ps(71f)),
            cornerRadius = CornerRadius(ps(33f), ps(33f)),
            style = Stroke(width = ps(1.5f)),
        )

        // 3e. Curved glass reflection + forehead diamond jewel
        val reflection = Path().apply {
            moveTo(px(41f), py(73f))
            quadraticTo(px(50f), py(53f), px(98f), py(59f))
            quadraticTo(px(59f), py(60f), px(41f), py(73f))
            close()
        }
        drawPath(path = reflection, color = Color(0x66FFFFFF))

        val jewel = Path().apply {
            moveTo(px(80f), py(36f))
            lineTo(px(86f), py(46f))
            lineTo(px(80f), py(55f))
            lineTo(px(74f), py(46f))
            close()
        }
        drawPath(path = jewel, color = Color.White)
        val jewelCore = Path().apply {
            moveTo(px(80f), py(40f))
            lineTo(px(83f), py(46f))
            lineTo(px(80f), py(51f))
            lineTo(px(77f), py(46f))
            close()
        }
        drawPath(path = jewelCore, color = light.copy(alpha = 0.85f))

        // 3f. Illuminated eyes. The core takes the chosen eye color; the halo stays with the palette.
        val eyeXs = listOf(59f, 101f)
        val eyeGlowColor = light.copy(alpha = (0.34f * bloom).coerceIn(0.12f, 0.42f))
        val eyeFill = lerp(light, Color(state.eyeColor.irisHex), 0.72f)
        val eyeHot = lerp(Color.White, Color(state.eyeColor.lightHex), 0.62f)
        val effectiveMood = if (isThinking) AvatarMood.FOCUSED else activeMood

        for (ex in eyeXs) {
            when (effectiveMood) {
                AvatarMood.HAPPY -> {
                    val arc = Path().apply {
                        moveTo(px(ex - 9f), py(88f))
                        quadraticTo(px(ex), py(73f), px(ex + 9f), py(88f))
                    }
                    drawPath(path = arc, color = eyeGlowColor, style = Stroke(width = ps(11f), cap = StrokeCap.Round))
                    drawPath(path = arc, color = eyeFill, style = Stroke(width = ps(5.8f), cap = StrokeCap.Round))
                    drawPath(path = arc, color = eyeHot, style = Stroke(width = ps(2.2f), cap = StrokeCap.Round))
                }
                AvatarMood.CALM -> {
                    val arc = Path().apply {
                        moveTo(px(ex - 9f), py(85f))
                        quadraticTo(px(ex), py(94f), px(ex + 9f), py(85f))
                    }
                    drawPath(path = arc, color = eyeGlowColor, style = Stroke(width = ps(11f), cap = StrokeCap.Round))
                    drawPath(path = arc, color = eyeFill, style = Stroke(width = ps(5.8f), cap = StrokeCap.Round))
                    drawPath(path = arc, color = eyeHot, style = Stroke(width = ps(2.2f), cap = StrokeCap.Round))
                }
                else -> {
                    val rx = if (effectiveMood == AvatarMood.SURPRISED) 9f else 6f
                    val baseRy = when {
                        effectiveMood == AvatarMood.FOCUSED || effectiveMood == AvatarMood.PROTECTIVE -> 5f
                        effectiveMood == AvatarMood.CURIOUS && ex == 101f -> 8.5f
                        else -> 12f
                    }
                    val ry = (baseRy * blinkOpenness).coerceAtLeast(1.4f)
                    drawOval(
                        color = eyeGlowColor,
                        topLeft = Offset(px(ex - rx - 3f), py(84f - ry - 3f)),
                        size = Size(ps((rx + 3f) * 2f), ps((ry + 3f) * 2f)),
                    )
                    drawOval(
                        color = eyeFill,
                        topLeft = Offset(px(ex - rx), py(84f - ry)),
                        size = Size(ps(rx * 2f), ps(ry * 2f)),
                    )
                    drawOval(
                        color = eyeHot,
                        topLeft = Offset(px(ex - rx * 0.45f), py(84f - ry * 0.55f)),
                        size = Size(ps(rx * 0.9f), ps(ry * 0.7f)),
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.9f),
                        radius = ps(1.3f),
                        center = Offset(px(ex - 1.6f), py(81.5f)),
                    )
                }
            }
        }

        // 3g. Illuminated mouth / animated equalizer bars when thinking
        if (isThinking || activeMood == AvatarMood.THINKING) {
            val phaseRad = orbitAngle * (PI.toFloat() / 30f)
            for (i in 0 until 5) {
                val barScale = 0.45f + 0.55f * ((sin((phaseRad + i * 1.15f).toDouble()).toFloat() + 1f) * 0.5f)
                val barH = ps(12f * barScale).coerceAtLeast(ps(3.5f))
                val barX = px(66f + i * 6f)
                val barCenterY = py(104f)
                drawRoundRect(
                    color = light,
                    topLeft = Offset(barX, barCenterY - barH / 2f),
                    size = Size(ps(4f), barH),
                    cornerRadius = CornerRadius(ps(2f), ps(2f)),
                )
            }
        } else if (effectiveMood == AvatarMood.SURPRISED) {
            drawCircle(color = eyeGlowColor, radius = ps(8f), center = Offset(px(80f), py(104f)))
            drawCircle(color = light, radius = ps(5f), center = Offset(px(80f), py(104f)))
        } else {
            val smile = Path().apply {
                moveTo(px(72f), py(102f))
                quadraticTo(px(80f), py(111f), px(88f), py(102f))
            }
            drawPath(path = smile, color = eyeGlowColor, style = Stroke(width = ps(8f), cap = StrokeCap.Round))
            drawPath(path = smile, color = light, style = Stroke(width = ps(4f), cap = StrokeCap.Round))
        }

        // 3h. Rosy cheek blush dashes
        val blush = Color(0xB3FF9CCF)
        drawLine(
            color = blush,
            start = Offset(px(44f), py(100f)),
            end = Offset(px(53f), py(100f)),
            strokeWidth = ps(4f),
            cap = StrokeCap.Round,
        )
        drawLine(
            color = blush,
            start = Offset(px(107f), py(100f)),
            end = Offset(px(116f), py(100f)),
            strokeWidth = ps(4f),
            cap = StrokeCap.Round,
        )

        val collar = Path().apply {
            moveTo(px(46f), py(128f))
            quadraticTo(px(80f), py(142f), px(114f), py(128f))
        }
        drawPath(
            path = collar,
            color = light.copy(alpha = 0.7f),
            style = Stroke(width = ps(2.4f), cap = StrokeCap.Round),
        )
    }
    }
}

private fun DrawScope.drawFourPointStar(
    cx: Float,
    cy: Float,
    rx: Float,
    ry: Float,
    color: Color,
) {
    val innerX = rx * 0.24f
    val innerY = ry * 0.24f
    val path = Path().apply {
        moveTo(cx, cy - ry)
        lineTo(cx + innerX, cy - innerY)
        lineTo(cx + rx, cy)
        lineTo(cx + innerX, cy + innerY)
        lineTo(cx, cy + ry)
        lineTo(cx - innerX, cy + innerY)
        lineTo(cx - rx, cy)
        lineTo(cx - innerX, cy - innerY)
        close()
    }
    drawPath(path = path, color = color)
}
