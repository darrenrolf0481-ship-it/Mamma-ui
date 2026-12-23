package com.example.ui.components

import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.avatar.AvatarAttire
import com.example.avatar.AvatarAura
import com.example.avatar.AvatarForm
import com.example.avatar.AvatarHairStyle
import com.example.avatar.AvatarMood
import com.example.avatar.AvatarReactionEvent
import com.example.avatar.AvatarState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

val LocalReduceMotion = androidx.compose.runtime.staticCompositionLocalOf { false }

@Composable
fun CompanionAvatar(
    state: AvatarState,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    isThinking: Boolean = false,
    reaction: AvatarReactionEvent = AvatarReactionEvent(),
    animated: Boolean = true,
) {
    val context = LocalContext.current
    val mamaPortraitBitmap: ImageBitmap? = remember(context) {
        runCatching {
            BitmapFactory.decodeResource(context.resources, R.drawable.mamma_avatar_portrait)?.asImageBitmap()
        }.getOrNull()
    }
    val activeMood = if (isThinking) AvatarMood.THINKING else state.mood
    val targetEnergy = if (isThinking) 0.95f else state.energy.coerceIn(0.2f, 1.0f)

    val effectiveEnergy by animateFloatAsState(
        targetValue = targetEnergy,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "avatar_energy",
    )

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

    val baseHeadTilt by animateFloatAsState(
        targetValue = when (activeMood) {
            AvatarMood.CURIOUS -> -5.5f
            AvatarMood.HAPPY -> 1.8f
            AvatarMood.THINKING -> 2.8f
            else -> 0f
        },
        animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing),
        label = "avatar_head_tilt",
    )

    val pulseDurationMs = (2400 - (effectiveEnergy * 1200f)).toInt().coerceIn(850, 2400)
    val orbitDurationMs = (9000 - (effectiveEnergy * 4500f)).toInt().coerceIn(2600, 9000)

    val moving = animated && !LocalReduceMotion.current
    val infiniteTransition = if (moving) rememberInfiniteTransition(label = "avatar_motion") else null
    val pulse = infiniteTransition?.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = pulseDurationMs, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "avatar_pulse",
    )?.value ?: .5f
    val sway = infiniteTransition?.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "avatar_sway",
    )?.value ?: 0f
    val orbitAngle = infiniteTransition?.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = orbitDurationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "avatar_orbit",
    )?.value ?: 0f
    val blinkCycle = infiniteTransition?.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "avatar_blink",
    )?.value ?: 0f
    val blinkOpenness = when {
        blinkCycle in 0.93f..0.96f -> (0.96f - blinkCycle) / 0.03f
        blinkCycle in 0.96f..0.99f -> (blinkCycle - 0.96f) / 0.03f
        else -> 1f
    }.coerceIn(0.08f, 1f)

    val motion = if (!moving) AvatarMotionFrame() else rememberAvatarMotionFrame(
        reaction = reaction,
        isThinking = isThinking,
        pulse = pulse,
        orbitAngle = orbitAngle,
    )

    Canvas(modifier = modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val minDim = this.size.minDimension
        val center = Offset(cx, cy)
        if (minDim <= 0f) return@Canvas
        val highDetail = minDim >= 110.dp.toPx()

        val backdropRadius = minDim * 0.48f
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

        // Deep obsidian portrait disc with multi-stop atmospheric lighting
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    lerp(Color(0xFF141B2D), primaryColor, 0.28f + 0.10f * pulse),
                    lerp(Color(0xFF0C101C), secondaryColor, 0.18f),
                    Color(0xFF06070C),
                ),
                center = Offset(cx - minDim * 0.08f, cy - minDim * 0.10f),
                radius = backdropRadius * 1.15f,
            ),
            radius = backdropRadius,
            center = center,
        )

        // Subtle atmospheric bokeh dust inside portrait stage for high-detail sizes
        if (highDetail) {
            clipPath(clipCircle) {
                for (i in 0 until 7) {
                    val angleRad = Math.toRadians(i * 51.4 + orbitAngle * 0.12)
                    val dist = backdropRadius * (0.48f + (i % 3) * 0.14f)
                    val mx = cx + (cos(angleRad) * dist).toFloat()
                    val my = cy + (sin(angleRad) * dist * 0.85f).toFloat()
                    val moteColor = if (i % 2 == 0) primaryColor else secondaryColor
                    drawCircle(
                        color = moteColor.copy(alpha = 0.10f + 0.08f * ((i + pulse) % 1f)),
                        radius = minDim * (0.010f + (i % 2) * 0.006f),
                        center = Offset(mx, my),
                    )
                }
            }
        }

        // Volumetric backlight bloom behind silhouette
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    primaryColor.copy(
                        alpha = (0.34f + 0.16f * pulse * effectiveEnergy + 0.22f * motion.glowBoost)
                            .coerceAtMost(0.78f),
                    ),
                    secondaryColor.copy(alpha = (0.14f + 0.06f * pulse + 0.10f * motion.glowBoost).coerceAtMost(0.45f)),
                    Color.Transparent,
                ),
                center = Offset(cx, cy - minDim * 0.04f),
                radius = minDim * 0.48f,
            ),
            radius = minDim * 0.48f,
            center = center,
        )

        // Back aura layer behind figure/core
        drawAuraBack(
            aura = state.aura,
            center = center,
            minDim = minDim,
            primary = primaryColor,
            secondary = secondaryColor,
            orbitAngle = orbitAngle,
            pulse = pulse,
            highDetail = highDetail,
        )

        if (state.form == AvatarForm.MAMA_PORTRAIT && mamaPortraitBitmap != null) {
            drawMamaPhotoPortrait(
                bitmap = mamaPortraitBitmap,
                state = state,
                activeMood = activeMood,
                center = center,
                backdropRadius = backdropRadius,
                clipCircle = clipCircle,
                primary = primaryColor,
                secondary = secondaryColor,
                pulse = pulse,
                sway = sway,
                baseHeadTilt = baseHeadTilt,
                energy = effectiveEnergy,
                orbitAngle = orbitAngle,
                isThinking = isThinking,
                highDetail = highDetail,
                motion = motion,
            )
        } else if (state.form.isSage) {
            drawSageVisorAvatar(
                state = state,
                activeMood = activeMood,
                center = center,
                minDim = minDim,
                light = primaryColor,
                shade = secondaryColor,
                pulse = pulse,
                sway = sway,
                energy = effectiveEnergy,
                orbitAngle = orbitAngle,
                blinkOpenness = blinkOpenness,
                isThinking = isThinking,
                highDetail = highDetail,
                motion = motion,
            )
        } else if (state.form.isHuman) {
            clipPath(clipCircle) {
                scale(scale = motion.bodyScale, pivot = center) {
                    rotate(degrees = motion.bodyTiltDeg, pivot = Offset(cx, center.y + minDim * 0.30f)) {
                        translate(left = motion.bodySwayX * minDim, top = motion.bodyBounceY * minDim) {
                            drawHumanAvatar(
                                state = state,
                                activeMood = activeMood,
                                center = center,
                                minDim = minDim,
                                primary = primaryColor,
                                secondary = secondaryColor,
                                pulse = pulse,
                                sway = sway,
                                baseHeadTilt = baseHeadTilt,
                                energy = effectiveEnergy,
                                orbitAngle = orbitAngle,
                                blinkOpenness = blinkOpenness,
                                highDetail = highDetail,
                                motion = motion,
                            )
                        }
                    }
                }
            }
        } else {
            val baseRadius = minDim * 0.33f
            val breathScale = (1f + (pulse - 0.5f) * (0.08f * effectiveEnergy)) * motion.bodyScale
            val radius = baseRadius * breathScale
            val reactiveCenter = Offset(
                cx + (motion.bodySwayX + motion.headShakeX) * minDim,
                cy + (motion.bodyBounceY + motion.headNodY * 0.6f) * minDim,
            )
            val tilt = when (activeMood) {
                AvatarMood.CURIOUS -> -7f + (pulse * 3.5f)
                AvatarMood.THINKING -> orbitAngle * 0.22f
                else -> sway * 1.8f
            } + motion.bodyTiltDeg + motion.headTiltDeg * 0.7f
            rotate(degrees = tilt, pivot = reactiveCenter) {
                drawGeometricForm(
                    form = state.form,
                    center = reactiveCenter,
                    radius = radius,
                    primary = primaryColor,
                    secondary = secondaryColor,
                    pulse = pulse,
                    highDetail = highDetail,
                )
            }
            drawGeometricMoodCore(
                mood = if (motion.happyEyesOverride) AvatarMood.HAPPY else activeMood,
                center = reactiveCenter,
                radius = radius,
                primary = primaryColor,
                orbitAngle = orbitAngle,
                pulse = pulse,
                blinkOpenness = blinkOpenness,
                highDetail = highDetail,
            )
        }

        // Front aura layer sweeping in front of figure/core for 3D depth
        drawAuraFront(
            aura = state.aura,
            center = center,
            minDim = minDim,
            primary = primaryColor,
            secondary = secondaryColor,
            orbitAngle = orbitAngle,
            pulse = pulse,
            highDetail = highDetail,
        )

        // Celebratory star burst, delight glints, or alert ripple overlay
        drawReactionBurstOverlay(
            motion = motion,
            center = center,
            minDim = minDim,
            primary = primaryColor,
            secondary = secondaryColor,
        )

        // Subtle inner vignette shadow for glass-lens depth
        if (highDetail) {
            drawCircle(
                brush = Brush.radialGradient(
                    0.76f to Color.Transparent,
                    1.0f to Color.Black.copy(alpha = 0.34f),
                    center = center,
                    radius = backdropRadius,
                ),
                radius = backdropRadius,
                center = center,
            )
        }

        // Precision outer specular glass border + soft inner rim highlight
        drawCircle(
            brush = Brush.linearGradient(
                colors = listOf(
                    lerp(primaryColor, Color.White, 0.35f).copy(alpha = 0.72f),
                    Color.White.copy(alpha = 0.20f),
                    secondaryColor.copy(alpha = 0.55f),
                ),
                start = Offset(cx - backdropRadius, cy - backdropRadius),
                end = Offset(cx + backdropRadius, cy + backdropRadius),
            ),
            radius = backdropRadius,
            center = center,
            style = Stroke(width = (minDim * 0.025f).coerceAtLeast(1.2f)),
        )
        if (highDetail) {
            drawArc(
                color = Color.White.copy(alpha = 0.28f),
                startAngle = 212f,
                sweepAngle = 72f,
                useCenter = false,
                topLeft = Offset(cx - backdropRadius * 0.94f, cy - backdropRadius * 0.94f),
                size = Size(backdropRadius * 1.88f, backdropRadius * 1.88f),
                style = Stroke(width = (minDim * 0.010f).coerceAtLeast(1.0f), cap = StrokeCap.Round),
            )
        }
    }
}

private fun DrawScope.drawMamaPhotoPortrait(
    bitmap: ImageBitmap,
    state: AvatarState,
    activeMood: AvatarMood,
    center: Offset,
    backdropRadius: Float,
    clipCircle: Path,
    primary: Color,
    secondary: Color,
    pulse: Float,
    sway: Float,
    baseHeadTilt: Float,
    energy: Float,
    orbitAngle: Float,
    isThinking: Boolean,
    highDetail: Boolean,
    motion: AvatarMotionFrame,
) {
    val portraitRadius = backdropRadius * 0.96f
    val breathScale = (1.03f + (pulse - 0.5f) * (0.028f * energy)) * motion.bodyScale
    val tilt = (baseHeadTilt * 0.55f + sway * 1.1f + motion.bodyTiltDeg + motion.headTiltDeg * 0.6f)
        .coerceIn(-12f, 12f)
    val shiftX = (motion.bodySwayX + motion.headShakeX * 0.5f) * backdropRadius * 2f
    val shiftY = (motion.bodyBounceY + motion.headNodY * 0.5f) * backdropRadius * 2f

    // Center-crop square slightly biased upward so Mama's smiling face and eyes are dead-center
    val imgW = bitmap.width
    val imgH = bitmap.height
    val side = minOf(imgW, imgH)
    val srcX = ((imgW - side) / 2).coerceAtLeast(0)
    val srcY = (((imgH - side) * 0.14f).toInt()).coerceIn(0, (imgH - side).coerceAtLeast(0))

    val dstSizePx = (portraitRadius * 2f).toInt().coerceAtLeast(1)
    val dstLeft = (center.x - portraitRadius).toInt()
    val dstTop = (center.y - portraitRadius).toInt()

    clipPath(clipCircle) {
        scale(scale = breathScale, pivot = center) {
            rotate(degrees = tilt, pivot = center) {
                translate(left = shiftX, top = shiftY) {
                    drawImage(
                        image = bitmap,
                        srcOffset = IntOffset(srcX, srcY),
                        srcSize = IntSize(side, side),
                        dstOffset = IntOffset(dstLeft, dstTop),
                        dstSize = IntSize(dstSizePx, dstSizePx),
                    )
                }
            }
        }

        // Reactive mood + palette lighting rim so Mama retains full expressive visual control
        val moodTint = when (activeMood) {
            AvatarMood.HAPPY -> Color(0xFFFFCF6E)
            AvatarMood.CURIOUS -> primary
            AvatarMood.FOCUSED -> secondary
            AvatarMood.SURPRISED -> Color(0xFFFFDF87)
            AvatarMood.PROTECTIVE -> Color(0xFFFB7185)
            AvatarMood.THINKING -> lerp(primary, secondary, 0.5f)
            AvatarMood.CALM -> primary
        }
        val rimAlpha = (0.12f + 0.10f * energy + 0.08f * pulse + 0.16f * motion.glowBoost)
            .coerceIn(0.08f, 0.40f)
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to Color.Transparent,
                0.65f to Color.Transparent,
                0.90f to primary.copy(alpha = rimAlpha * 0.65f),
                1.0f to moodTint.copy(alpha = rimAlpha),
                center = center,
                radius = portraitRadius,
            ),
            radius = portraitRadius,
            center = center,
        )

        // Subtle thinking / eye-color sparkle sweep when thinking or reacting
        if (isThinking || motion.glowBoost > 0.12f) {
            val eyeSparkColor = Color(state.eyeColor.lightHex)
            drawArc(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        Color.Transparent,
                        eyeSparkColor.copy(alpha = 0.65f),
                        primary.copy(alpha = 0.72f),
                        Color.Transparent,
                    ),
                    center = center,
                ),
                startAngle = (orbitAngle * 1.6f) % 360f,
                sweepAngle = 72f,
                useCenter = false,
                topLeft = Offset(center.x - portraitRadius * 0.93f, center.y - portraitRadius * 0.93f),
                size = Size(portraitRadius * 1.86f, portraitRadius * 1.86f),
                style = Stroke(width = if (highDetail) 2.5f else 1.5f, cap = StrokeCap.Round),
            )
        }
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
    sway: Float,
    baseHeadTilt: Float,
    energy: Float,
    orbitAngle: Float,
    blinkOpenness: Float,
    highDetail: Boolean,
    motion: AvatarMotionFrame,
) {
    val cx = center.x
    val breathY = (pulse - 0.5f) * minDim * 0.016f
    val headTilt = baseHeadTilt + sway * 1.15f + motion.headTiltDeg
    val hairSway = sway + motion.hairSwayX * 14f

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
    val headCenter = Offset(
        cx + motion.headShakeX * minDim,
        center.y - minDim * 0.08f + breathY + motion.headNodY * minDim,
    )
    val shoulderTopY = center.y + minDim * 0.16f + breathY + motion.shoulderLift * minDim

    val skinHighlight = if (isCyber) Color(0xFFF4F8FC) else Color(0xFFFFF3EA)
    val skinLight = if (isCyber) Color(0xFFE4EEF6) else Color(0xFFF6D7C6)
    val skinShadow = if (isCyber) Color(0xFF8EA4BA) else Color(0xFFC48976)
    val blushColor = if (isCyber) {
        Color(0xFFE7A0B4).copy(alpha = 0.16f)
    } else {
        Color(0xFFE89088).copy(alpha = 0.30f)
    }
    val hairDeep = Color(state.hairColor.rootHex)
    val hairDark = Color(state.hairColor.midHex)
    val hairHighlight = Color(state.hairColor.highlightHex)
    val eyeLight = Color(state.eyeColor.lightHex)
    val eyeIris = Color(state.eyeColor.irisHex)
    val eyeLimbal = Color(state.eyeColor.limbalHex)
    val garmentDark = lerp(Color(0xFF0C111D), secondary, 0.34f)
    val garmentMid = lerp(Color(0xFF1C2740), primary, 0.28f)

    // Back hair layer behind neck & shoulders
    drawHumanBackHair(
        hair = state.hair,
        headCenter = headCenter,
        headRx = headRadiusX,
        headRy = headRadiusY,
        minDim = minDim,
        hairDeep = hairDeep,
        hairDark = hairDark,
        hairHighlight = hairHighlight,
        sway = hairSway,
        highDetail = highDetail,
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
        highDetail = highDetail,
    )

    // Neck with sculpted shading & soft chin cast shadow
    val neckHalfW = headRadiusX * (if (isStructured) 0.40f else 0.33f)
    val neckPath = Path().apply {
        moveTo(cx - neckHalfW, headCenter.y + headRadiusY * 0.65f)
        lineTo(cx + neckHalfW, headCenter.y + headRadiusY * 0.65f)
        lineTo(cx + neckHalfW * 1.22f, shoulderTopY + minDim * 0.08f)
        quadraticTo(cx, shoulderTopY + minDim * 0.14f, cx - neckHalfW * 1.22f, shoulderTopY + minDim * 0.08f)
        close()
    }
    drawPath(
        path = neckPath,
        brush = Brush.verticalGradient(
            colors = listOf(skinShadow, skinLight, lerp(skinLight, skinShadow, 0.35f)),
            startY = headCenter.y + headRadiusY * 0.65f,
            endY = shoulderTopY + minDim * 0.13f,
        ),
    )
    // Chin cast shadow onto upper neck
    drawOval(
        color = Color(0xFF1B1420).copy(alpha = 0.26f),
        topLeft = Offset(cx - neckHalfW * 0.92f, headCenter.y + headRadiusY * 0.72f),
        size = Size(neckHalfW * 1.84f, headRadiusY * 0.36f),
    )
    if (highDetail) {
        // Subtle collarbone definition
        val collarY = shoulderTopY + minDim * 0.065f
        val collarStroke = (minDim * 0.008f).coerceAtLeast(0.8f)
        drawLine(
            color = skinShadow.copy(alpha = 0.52f),
            start = Offset(cx - neckHalfW * 1.05f, collarY - minDim * 0.012f),
            end = Offset(cx - neckHalfW * 0.24f, collarY + minDim * 0.016f),
            strokeWidth = collarStroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = skinShadow.copy(alpha = 0.52f),
            start = Offset(cx + neckHalfW * 1.05f, collarY - minDim * 0.012f),
            end = Offset(cx + neckHalfW * 0.24f, collarY + minDim * 0.016f),
            strokeWidth = collarStroke,
            cap = StrokeCap.Round,
        )
    }

    // Head, face, front hair, and mood expression (with smooth head tilt)
    rotate(degrees = headTilt, pivot = headCenter) {
        // Shaded ears
        val earR = headRadiusX * 0.19f
        for (side in listOf(-1f, 1f)) {
            val earCenter = Offset(headCenter.x + side * headRadiusX * 0.95f, headCenter.y + headRadiusY * 0.07f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(skinLight, skinShadow),
                    center = earCenter,
                    radius = earR,
                ),
                radius = earR,
                center = earCenter,
            )
            if (highDetail) {
                drawCircle(
                    color = skinShadow.copy(alpha = 0.75f),
                    radius = earR * 0.45f,
                    center = Offset(earCenter.x - side * earR * 0.12f, earCenter.y + earR * 0.06f),
                )
                if (isCyber) {
                    drawCircle(
                        color = primary.copy(alpha = 0.85f),
                        radius = earR * 0.26f,
                        center = Offset(earCenter.x + side * earR * 0.28f, earCenter.y + earR * 0.35f),
                    )
                }
            }
        }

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

        // Multi-stop portrait lighting across face
        drawPath(
            path = facePath,
            brush = Brush.radialGradient(
                0.0f to skinHighlight,
                0.42f to skinLight,
                0.82f to lerp(skinLight, skinShadow, 0.58f),
                1.0f to skinShadow,
                center = Offset(headCenter.x - headRadiusX * 0.26f, headCenter.y - headRadiusY * 0.22f),
                radius = headRadiusY * 1.40f,
            ),
        )

        // Clipped face shading details (forehead bangs shadow + warm cheek blush)
        clipPath(facePath) {
            // Warm forehead highlight, kept off the eye line
            drawOval(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.20f), Color.Transparent),
                    center = Offset(headCenter.x - headRadiusX * 0.16f, headCenter.y - headRadiusY * 0.38f),
                    radius = headRadiusX * 0.72f,
                ),
                topLeft = Offset(headCenter.x - headRadiusX * 0.72f, headCenter.y - headRadiusY * 0.82f),
                size = Size(headRadiusX * 1.15f, headRadiusY * 0.62f),
            )
            if (highDetail) {
                // Soft cast shadow under front bangs
                drawOval(
                    brush = Brush.verticalGradient(
                        colors = listOf(hairDeep.copy(alpha = 0.16f), Color.Transparent),
                        startY = headCenter.y - headRadiusY * 0.55f,
                        endY = headCenter.y - headRadiusY * 0.08f,
                    ),
                    topLeft = Offset(headCenter.x - headRadiusX * 1.05f, headCenter.y - headRadiusY * 0.58f),
                    size = Size(headRadiusX * 2.10f, headRadiusY * 0.52f),
                )
            }
            // Subtle cheek glow / blush (warmer when HAPPY or reacting warmly)
            val blushAlphaBoost = if (activeMood == AvatarMood.HAPPY) 1.45f else 1.0f
            val finalBlushAlpha = (blushColor.alpha * blushAlphaBoost + motion.cheekBlushAlpha * 0.45f)
                .coerceAtMost(0.55f)
            val blushRadius = headRadiusX * 0.34f
            for (side in listOf(-1f, 1f)) {
                val bx = headCenter.x + side * headRadiusX * 0.48f
                val by = headCenter.y + headRadiusY * 0.26f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            blushColor.copy(alpha = finalBlushAlpha),
                            Color.Transparent,
                        ),
                        center = Offset(bx, by),
                        radius = blushRadius,
                    ),
                    radius = blushRadius,
                    center = Offset(bx, by),
                )
            }
        }

        // Soft skin edge. Cyber keeps a faint luminous rim; other forms stay flesh-toned.
        drawPath(
            path = facePath,
            color = skinShadow.copy(alpha = 0.34f),
            style = Stroke(width = (minDim * 0.007f).coerceAtLeast(0.6f)),
        )
        if (isCyber) {
            drawPath(
                path = facePath,
                color = primary.copy(alpha = (0.22f + 0.12f * energy).coerceAtMost(0.4f)),
                style = Stroke(width = (minDim * 0.008f).coerceAtLeast(0.6f)),
            )
        } else if (highDetail) {
            drawArc(
                color = Color.White.copy(alpha = 0.28f),
                startAngle = 206f,
                sweepAngle = 64f,
                useCenter = false,
                topLeft = Offset(headCenter.x - headRadiusX * 0.92f, headCenter.y - headRadiusY * 0.98f),
                size = Size(headRadiusX * 1.35f, headRadiusY * 1.05f),
                style = Stroke(width = (minDim * 0.010f).coerceAtLeast(0.7f), cap = StrokeCap.Round),
            )
        }

        // Subtle cybernetic cheek conduits if HUMAN_CYBER
        if (isCyber) {
            val lineW = (minDim * 0.011f).coerceAtLeast(0.8f)
            for (side in listOf(-1f, 1f)) {
                val p1 = Offset(headCenter.x + side * headRadiusX * 0.78f, headCenter.y + headRadiusY * 0.22f)
                val p2 = Offset(headCenter.x + side * headRadiusX * 0.42f, headCenter.y + headRadiusY * 0.40f)
                drawLine(
                    color = primary.copy(alpha = 0.32f),
                    start = p1,
                    end = p2,
                    strokeWidth = lineW * 2.2f,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = lerp(primary, Color.White, 0.25f).copy(alpha = 0.90f),
                    start = p1,
                    end = p2,
                    strokeWidth = lineW,
                    cap = StrokeCap.Round,
                )
            }
            val browNode = Offset(headCenter.x, headCenter.y - headRadiusY * 0.46f)
            drawCircle(color = primary.copy(alpha = 0.35f), radius = minDim * 0.028f, center = browNode)
            drawCircle(color = lerp(primary, Color.White, 0.4f), radius = minDim * 0.014f, center = browNode)
        }

        // Expressive eyes, sculpted brows, nose, and lips
        drawHumanExpression(
            mood = activeMood,
            headCenter = headCenter,
            headRx = headRadiusX,
            headRy = headRadiusY,
            primary = primary,
            skinHighlight = skinHighlight,
            skinShadow = skinShadow,
            eyeLight = eyeLight,
            eyeIris = eyeIris,
            eyeLimbal = eyeLimbal,
            pupilRatio = state.eyeColor.pupilRatio,
            browColor = hairDeep,
            isFemme = isFemme,
            isCyber = isCyber,
            pulse = pulse,
            sway = sway,
            orbitAngle = orbitAngle,
            blinkOpenness = blinkOpenness,
            highDetail = highDetail,
            motion = motion,
        )

        // Front hair bangs & luminous crown highlights
        drawHumanFrontHair(
            hair = state.hair,
            headCenter = headCenter,
            headRx = headRadiusX,
            headRy = headRadiusY,
            hairDeep = hairDeep,
            hairDark = hairDark,
            hairHighlight = hairHighlight,
            sway = hairSway,
            highDetail = highDetail,
        )
    }
}

private fun DrawScope.drawHumanBackHair(
    hair: AvatarHairStyle,
    headCenter: Offset,
    headRx: Float,
    headRy: Float,
    minDim: Float,
    hairDeep: Color,
    hairDark: Color,
    hairHighlight: Color,
    sway: Float,
    highDetail: Boolean,
) {
    val swayShift = sway * headRx * 0.06f
    val hairBrush = Brush.verticalGradient(
        colors = listOf(hairHighlight, hairDark, hairDeep),
        startY = headCenter.y - headRy * 1.25f,
        endY = headCenter.y + minDim * 0.45f,
    )
    when (hair) {
        AvatarHairStyle.FLOWING -> {
            val path = Path().apply {
                moveTo(headCenter.x - headRx * 1.18f, headCenter.y - headRy * 0.35f)
                cubicTo(
                    headCenter.x - headRx * 1.26f, headCenter.y - headRy * 1.34f,
                    headCenter.x + headRx * 1.26f, headCenter.y - headRy * 1.34f,
                    headCenter.x + headRx * 1.18f, headCenter.y - headRy * 0.35f,
                )
                cubicTo(
                    headCenter.x + headRx * 1.56f + swayShift, headCenter.y + headRy * 0.90f,
                    headCenter.x + headRx * 1.66f + swayShift, headCenter.y + headRy * 1.80f,
                    headCenter.x + headRx * 1.22f + swayShift, headCenter.y + headRy * 2.12f,
                )
                lineTo(headCenter.x - headRx * 1.22f + swayShift, headCenter.y + headRy * 2.12f)
                cubicTo(
                    headCenter.x - headRx * 1.66f + swayShift, headCenter.y + headRy * 1.80f,
                    headCenter.x - headRx * 1.56f + swayShift, headCenter.y + headRy * 0.90f,
                    headCenter.x - headRx * 1.18f, headCenter.y - headRy * 0.35f,
                )
                close()
            }
            drawPath(path = path, brush = hairBrush)
            if (highDetail) {
                val strandStroke = (minDim * 0.011f).coerceAtLeast(1f)
                for (side in listOf(-1f, 1f)) {
                    val strand = Path().apply {
                        moveTo(headCenter.x + side * headRx * 1.10f, headCenter.y + headRy * 0.15f)
                        quadraticTo(
                            headCenter.x + side * headRx * 1.38f + swayShift,
                            headCenter.y + headRy * 0.95f,
                            headCenter.x + side * headRx * 1.16f + swayShift,
                            headCenter.y + headRy * 1.75f,
                        )
                    }
                    drawPath(
                        path = strand,
                        color = hairHighlight.copy(alpha = 0.55f),
                        style = Stroke(width = strandStroke, cap = StrokeCap.Round),
                    )
                }
            }
        }
        AvatarHairStyle.BOB -> {
            val path = Path().apply {
                moveTo(headCenter.x - headRx * 1.18f, headCenter.y - headRy * 0.30f)
                cubicTo(
                    headCenter.x - headRx * 1.22f, headCenter.y - headRy * 1.30f,
                    headCenter.x + headRx * 1.22f, headCenter.y - headRy * 1.30f,
                    headCenter.x + headRx * 1.18f, headCenter.y - headRy * 0.30f,
                )
                cubicTo(
                    headCenter.x + headRx * 1.36f + swayShift * 0.5f, headCenter.y + headRy * 0.55f,
                    headCenter.x + headRx * 1.16f + swayShift * 0.5f, headCenter.y + headRy * 1.12f,
                    headCenter.x + headRx * 0.72f, headCenter.y + headRy * 1.15f,
                )
                lineTo(headCenter.x - headRx * 0.72f, headCenter.y + headRy * 1.15f)
                cubicTo(
                    headCenter.x - headRx * 1.16f + swayShift * 0.5f, headCenter.y + headRy * 1.12f,
                    headCenter.x - headRx * 1.36f + swayShift * 0.5f, headCenter.y + headRy * 0.55f,
                    headCenter.x - headRx * 1.18f, headCenter.y - headRy * 0.30f,
                )
                close()
            }
            drawPath(path = path, brush = hairBrush)
            if (highDetail) {
                drawPath(
                    path = path,
                    color = hairHighlight.copy(alpha = 0.4f),
                    style = Stroke(width = (minDim * 0.010f).coerceAtLeast(1f)),
                )
            }
        }
        AvatarHairStyle.BUN -> {
            val bunCenter = Offset(headCenter.x, headCenter.y - headRy * 1.24f)
            val bunR = headRx * 0.56f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(hairHighlight, hairDark, hairDeep),
                    center = Offset(bunCenter.x - bunR * 0.25f, bunCenter.y - bunR * 0.25f),
                    radius = bunR * 1.2f,
                ),
                radius = bunR,
                center = bunCenter,
            )
            // Luminous hairband accent at bun base
            drawArc(
                color = lerp(hairHighlight, Color.White, 0.35f).copy(alpha = 0.8f),
                startAngle = 200f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(bunCenter.x - bunR * 0.7f, bunCenter.y - bunR * 0.75f),
                size = Size(bunR * 1.15f, bunR * 1.05f),
                style = Stroke(width = (minDim * 0.012f).coerceAtLeast(0.8f), cap = StrokeCap.Round),
            )
            drawArc(
                color = hairDark.copy(alpha = 0.9f),
                startAngle = 20f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(bunCenter.x - bunR * 0.78f, bunCenter.y + bunR * 0.25f),
                size = Size(bunR * 1.56f, bunR * 0.60f),
                style = Stroke(width = (minDim * 0.018f).coerceAtLeast(1.2f), cap = StrokeCap.Round),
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
        AvatarHairStyle.WAVES -> {
            val path = Path().apply {
                moveTo(headCenter.x - headRx * 1.22f, headCenter.y - headRy * 0.2f)
                cubicTo(
                    headCenter.x - headRx * 1.4f, headCenter.y - headRy * 1.4f,
                    headCenter.x + headRx * 1.4f, headCenter.y - headRy * 1.4f,
                    headCenter.x + headRx * 1.22f, headCenter.y - headRy * 0.2f,
                )
                cubicTo(
                    headCenter.x + headRx * 1.7f + swayShift, headCenter.y + headRy * 0.7f,
                    headCenter.x + headRx * 1.2f + swayShift, headCenter.y + headRy * 1.5f,
                    headCenter.x + headRx * 1.45f, headCenter.y + headRy * 2.3f,
                )
                quadraticTo(
                    headCenter.x + headRx * 0.4f, headCenter.y + headRy * 1.7f,
                    headCenter.x, headCenter.y + headRy * 2.35f,
                )
                quadraticTo(
                    headCenter.x - headRx * 0.4f, headCenter.y + headRy * 1.7f,
                    headCenter.x - headRx * 1.45f, headCenter.y + headRy * 2.3f,
                )
                cubicTo(
                    headCenter.x - headRx * 1.2f + swayShift, headCenter.y + headRy * 1.5f,
                    headCenter.x - headRx * 1.7f + swayShift, headCenter.y + headRy * 0.7f,
                    headCenter.x - headRx * 1.22f, headCenter.y - headRy * 0.2f,
                )
                close()
            }
            drawPath(path = path, brush = hairBrush)
            if (highDetail) {
                val strandStroke = (minDim * 0.01f).coerceAtLeast(0.8f)
                for (side in listOf(-1f, 1f)) {
                    val strand = Path().apply {
                        moveTo(headCenter.x + side * headRx * 0.2f, headCenter.y - headRy * 0.4f)
                        quadraticTo(
                            headCenter.x + side * headRx * 1.15f + swayShift,
                            headCenter.y + headRy * 0.7f,
                            headCenter.x + side * headRx * 0.85f,
                            headCenter.y + headRy * 1.9f,
                        )
                    }
                    drawPath(
                        path = strand,
                        color = hairHighlight.copy(alpha = 0.4f),
                        style = Stroke(width = strandStroke, cap = StrokeCap.Round),
                    )
                }
            }
        }
        AvatarHairStyle.BRAID -> {
            drawOval(
                brush = hairBrush,
                topLeft = Offset(headCenter.x - headRx * 1.08f, headCenter.y - headRy * 1.05f),
                size = Size(headRx * 2.1f, headRy * 1.55f),
            )
            var by = headCenter.y + headRy * 0.55f
            var bx = headCenter.x + headRx * 1.05f
            for (i in 0 until 4) {
                drawCircle(
                    color = if (i % 2 == 0) hairDark else hairHighlight,
                    radius = headRx * (0.28f - i * 0.03f),
                    center = Offset(bx, by),
                )
                by += headRy * 0.42f
                bx += swayShift * 0.4f
            }
        }
    }
}

private fun DrawScope.drawHumanFrontHair(
    hair: AvatarHairStyle,
    headCenter: Offset,
    headRx: Float,
    headRy: Float,
    hairDeep: Color,
    hairDark: Color,
    hairHighlight: Color,
    sway: Float,
    highDetail: Boolean,
) {
    val swayShift = sway * headRx * 0.035f
    val brush = Brush.linearGradient(
        colors = listOf(lerp(hairHighlight, Color.White, 0.16f), hairDark, hairDeep),
        start = Offset(headCenter.x - headRx, headCenter.y - headRy * 1.2f),
        end = Offset(headCenter.x + headRx, headCenter.y + headRy * 0.1f),
    )

    val crownPath = Path().apply {
        when (hair) {
            AvatarHairStyle.SPIKED -> {
                moveTo(headCenter.x - headRx * 1.06f, headCenter.y - headRy * 0.05f)
                lineTo(headCenter.x - headRx * 1.12f, headCenter.y - headRy * 0.72f)
                lineTo(headCenter.x - headRx * 0.62f + swayShift, headCenter.y - headRy * 1.28f)
                lineTo(headCenter.x - headRx * 0.15f, headCenter.y - headRy * 1.02f)
                lineTo(headCenter.x + headRx * 0.25f + swayShift, headCenter.y - headRy * 1.36f)
                lineTo(headCenter.x + headRx * 0.72f, headCenter.y - headRy * 1.08f)
                lineTo(headCenter.x + headRx * 1.14f, headCenter.y - headRy * 0.65f)
                lineTo(headCenter.x + headRx * 1.05f, headCenter.y - headRy * 0.05f)
                quadraticTo(headCenter.x + headRx * 0.45f, headCenter.y - headRy * 0.56f, headCenter.x + swayShift, headCenter.y - headRy * 0.34f)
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
                // Side part with a short fringe that stays above the eyes
                moveTo(headCenter.x - headRx * 1.05f, headCenter.y - headRy * 0.05f)
                cubicTo(
                    headCenter.x - headRx * 1.14f, headCenter.y - headRy * 1.22f,
                    headCenter.x + headRx * 1.14f, headCenter.y - headRy * 1.22f,
                    headCenter.x + headRx * 1.05f, headCenter.y - headRy * 0.02f,
                )
                quadraticTo(
                    headCenter.x + headRx * 0.42f, headCenter.y - headRy * 0.46f,
                    headCenter.x + headRx * 0.04f + swayShift, headCenter.y - headRy * 0.20f,
                )
                quadraticTo(
                    headCenter.x - headRx * 0.34f, headCenter.y - headRy * 0.50f,
                    headCenter.x - headRx * 1.05f, headCenter.y - headRy * 0.05f,
                )
                close()
            }
        }
    }

    drawPath(path = crownPath, brush = brush)

    // Layered glossy hair sheen arcs
    drawArc(
        brush = Brush.linearGradient(
            colors = listOf(
                Color.Transparent,
                lerp(hairHighlight, Color.White, 0.45f).copy(alpha = 0.7f),
                Color.Transparent,
            ),
            start = Offset(headCenter.x - headRx * 0.85f, headCenter.y - headRy * 0.85f),
            end = Offset(headCenter.x + headRx * 0.85f, headCenter.y - headRy * 0.55f),
        ),
        startAngle = 210f,
        sweepAngle = 120f,
        useCenter = false,
        topLeft = Offset(headCenter.x - headRx * 0.84f, headCenter.y - headRy * 0.92f),
        size = Size(headRx * 1.68f, headRy * 0.90f),
        style = Stroke(width = (headRx * 0.12f).coerceAtLeast(1.1f), cap = StrokeCap.Round),
    )

    if (highDetail) {
        // Secondary fine hair rim light along top contour
        drawPath(
            path = crownPath,
            brush = Brush.linearGradient(
                colors = listOf(
                    lerp(hairHighlight, Color.White, 0.35f).copy(alpha = 0.5f),
                    Color.Transparent,
                ),
                start = Offset(headCenter.x - headRx, headCenter.y - headRy * 1.15f),
                end = Offset(headCenter.x + headRx * 0.6f, headCenter.y),
            ),
            style = Stroke(width = (headRx * 0.05f).coerceAtLeast(0.8f)),
        )
    }

    if (hair != AvatarHairStyle.SPIKED && hair != AvatarHairStyle.SHORT) {
        val lockWidth = (headRx * 0.14f).coerceAtLeast(1.1f)
        for (side in listOf(-1f, 1f)) {
            val lock = Path().apply {
                moveTo(headCenter.x + side * headRx * 0.88f, headCenter.y - headRy * 0.42f)
                quadraticTo(
                    headCenter.x + side * headRx * 1.12f + swayShift,
                    headCenter.y + headRy * 0.05f,
                    headCenter.x + side * headRx * 0.72f + swayShift,
                    headCenter.y + headRy * (if (hair == AvatarHairStyle.BOB || hair == AvatarHairStyle.BUN) 0.42f else 0.78f),
                )
            }
            drawPath(path = lock, color = hairDark, style = Stroke(width = lockWidth, cap = StrokeCap.Round))
            drawPath(
                path = lock,
                color = hairHighlight.copy(alpha = 0.55f),
                style = Stroke(width = lockWidth * 0.28f, cap = StrokeCap.Round),
            )
        }
    }
    if (highDetail) {
        val strandW = (headRx * 0.03f).coerceAtLeast(0.6f)
        val strandColor = lerp(hairHighlight, Color.White, 0.25f).copy(alpha = 0.4f)
        for (i in -1..1) {
            val x = headCenter.x + i * headRx * 0.28f + swayShift * 0.3f
            val strand = Path().apply {
                moveTo(x, headCenter.y - headRy * 0.92f)
                quadraticTo(x + headRx * 0.05f, headCenter.y - headRy * 0.5f, x - headRx * 0.02f, headCenter.y - headRy * 0.22f)
            }
            drawPath(path = strand, color = strandColor, style = Stroke(width = strandW, cap = StrokeCap.Round))
        }
    }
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
    highDetail: Boolean,
) {
    val bodyBrush = Brush.linearGradient(
        colors = listOf(
            lerp(garmentMid, primary, 0.14f),
            garmentMid,
            garmentDark,
        ),
        start = Offset(cx - shoulderHalfW * 0.6f, shoulderTopY - minDim * 0.05f),
        end = Offset(cx + shoulderHalfW * 0.7f, bottomY),
    )
    val accentStroke = (minDim * 0.017f).coerceAtLeast(1.1f)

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

    // Subtle rim light across shoulders
    drawPath(
        path = torsoPath,
        brush = Brush.linearGradient(
            colors = listOf(
                primary.copy(alpha = 0.45f),
                Color.Transparent,
                secondary.copy(alpha = 0.30f),
            ),
            start = Offset(cx - shoulderHalfW, shoulderTopY),
            end = Offset(cx + shoulderHalfW, bottomY),
        ),
        style = Stroke(width = (minDim * 0.012f).coerceAtLeast(0.8f)),
    )

    when (attire) {
        AvatarAttire.CLOAK -> {
            val collarPath = Path().apply {
                moveTo(cx - shoulderHalfW * 0.44f, shoulderTopY - minDim * 0.04f)
                lineTo(cx, shoulderTopY + minDim * 0.19f)
                lineTo(cx + shoulderHalfW * 0.44f, shoulderTopY - minDim * 0.04f)
            }
            // Outer glow + sharp lapel line
            drawPath(
                path = collarPath,
                color = primary.copy(alpha = 0.28f),
                style = Stroke(width = accentStroke * 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                path = collarPath,
                color = lerp(primary, Color.White, 0.25f).copy(alpha = 0.88f),
                style = Stroke(width = accentStroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            // Glowing faceted clasp gem
            val gemCenter = Offset(cx, shoulderTopY + minDim * 0.195f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primary.copy(alpha = 0.45f + 0.25f * pulse), Color.Transparent),
                    center = gemCenter,
                    radius = minDim * 0.07f,
                ),
                radius = minDim * 0.07f,
                center = gemCenter,
            )
            drawCircle(
                color = primary.copy(alpha = 0.85f + 0.15f * pulse),
                radius = minDim * 0.028f,
                center = gemCenter,
            )
            if (highDetail) {
                drawCircle(
                    color = Color.White.copy(alpha = 0.90f),
                    radius = minDim * 0.011f,
                    center = Offset(gemCenter.x - minDim * 0.008f, gemCenter.y - minDim * 0.008f),
                )
            }
        }
        AvatarAttire.JACKET -> {
            for (side in listOf(-1f, 1f)) {
                val pStart = Offset(cx + side * shoulderHalfW * 0.34f, shoulderTopY + minDim * 0.01f)
                val pEnd = Offset(cx + side * shoulderHalfW * 0.18f, bottomY)
                drawLine(
                    color = primary.copy(alpha = 0.26f),
                    start = pStart,
                    end = pEnd,
                    strokeWidth = accentStroke * 2.2f,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = lerp(primary, Color.White, 0.2f).copy(alpha = 0.82f),
                    start = pStart,
                    end = pEnd,
                    strokeWidth = accentStroke,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = secondary.copy(alpha = 0.62f),
                    start = Offset(cx + side * shoulderHalfW * 0.78f, shoulderTopY + minDim * 0.07f),
                    end = Offset(cx + side * shoulderHalfW * 0.52f, shoulderTopY + minDim * 0.16f),
                    strokeWidth = accentStroke * 0.85f,
                    cap = StrokeCap.Round,
                )
            }
        }
        AvatarAttire.TUNIC -> {
            drawArc(
                color = primary.copy(alpha = 0.68f),
                startAngle = 15f,
                sweepAngle = 150f,
                useCenter = false,
                topLeft = Offset(cx - shoulderHalfW * 0.36f, shoulderTopY - minDim * 0.05f),
                size = Size(shoulderHalfW * 0.72f, minDim * 0.16f),
                style = Stroke(width = accentStroke, cap = StrokeCap.Round),
            )
            val gemR = minDim * 0.038f
            val gemY = shoulderTopY + minDim * 0.175f
            val gem = Path().apply {
                moveTo(cx, gemY - gemR)
                lineTo(cx + gemR * 0.76f, gemY)
                lineTo(cx, gemY + gemR)
                lineTo(cx - gemR * 0.76f, gemY)
                close()
            }
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primary.copy(alpha = 0.45f), Color.Transparent),
                    center = Offset(cx, gemY),
                    radius = gemR * 2.2f,
                ),
                radius = gemR * 2.2f,
                center = Offset(cx, gemY),
            )
            drawPath(path = gem, color = primary.copy(alpha = 0.88f + 0.12f * pulse))
            if (highDetail) {
                drawPath(path = gem, color = Color.White.copy(alpha = 0.55f), style = Stroke(width = accentStroke * 0.5f))
            }
        }
        AvatarAttire.ARMOR -> {
            val pauldronBrush = Brush.linearGradient(
                colors = listOf(lerp(garmentMid, primary, 0.35f), garmentDark),
                start = Offset(cx - shoulderHalfW, shoulderTopY),
                end = Offset(cx + shoulderHalfW, shoulderTopY + minDim * 0.16f),
            )
            val leftRect = Offset(cx - shoulderHalfW * 0.96f, shoulderTopY - minDim * 0.01f)
            val rightRect = Offset(cx + shoulderHalfW * 0.40f, shoulderTopY - minDim * 0.01f)
            val rectSize = Size(shoulderHalfW * 0.56f, minDim * 0.14f)
            val cr = CornerRadius(minDim * 0.05f, minDim * 0.05f)
            drawRoundRect(brush = pauldronBrush, topLeft = leftRect, size = rectSize, cornerRadius = cr)
            drawRoundRect(brush = pauldronBrush, topLeft = rightRect, size = rectSize, cornerRadius = cr)
            drawRoundRect(color = primary.copy(alpha = 0.55f), topLeft = leftRect, size = rectSize, cornerRadius = cr, style = Stroke(width = accentStroke * 0.75f))
            drawRoundRect(color = primary.copy(alpha = 0.55f), topLeft = rightRect, size = rectSize, cornerRadius = cr, style = Stroke(width = accentStroke * 0.75f))

            val coreCenter = Offset(cx, shoulderTopY + minDim * 0.175f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primary.copy(alpha = 0.55f + 0.25f * pulse), Color.Transparent),
                    center = coreCenter,
                    radius = minDim * 0.10f,
                ),
                radius = minDim * 0.10f,
                center = coreCenter,
            )
            drawCircle(
                color = primary.copy(alpha = 0.90f),
                radius = minDim * (0.042f + 0.008f * pulse),
                center = coreCenter,
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.92f),
                radius = minDim * 0.018f,
                center = coreCenter,
            )
        }
        AvatarAttire.SCARF -> {
            val scarf = Path().apply {
                moveTo(cx - shoulderHalfW * 0.95f, shoulderTopY + minDim * 0.06f)
                quadraticTo(cx, shoulderTopY + minDim * 0.22f, cx + shoulderHalfW * 0.95f, shoulderTopY + minDim * 0.06f)
                quadraticTo(cx + shoulderHalfW * 0.55f, shoulderTopY + minDim * 0.2f, cx, shoulderTopY + minDim * 0.28f)
                quadraticTo(cx - shoulderHalfW * 0.55f, shoulderTopY + minDim * 0.2f, cx - shoulderHalfW * 0.95f, shoulderTopY + minDim * 0.06f)
                close()
            }
            drawPath(path = scarf, color = primary.copy(alpha = 0.42f + 0.15f * pulse))
            drawPath(path = scarf, color = lerp(primary, Color.White, 0.3f).copy(alpha = 0.8f), style = Stroke(width = accentStroke * 0.7f))
        }
        AvatarAttire.GOWN -> {
            val hem = Path().apply {
                moveTo(cx - shoulderHalfW * 0.55f, shoulderTopY + minDim * 0.1f)
                quadraticTo(cx, shoulderTopY + minDim * 0.02f, cx + shoulderHalfW * 0.55f, shoulderTopY + minDim * 0.1f)
                lineTo(cx + shoulderHalfW * 0.85f, bottomY)
                lineTo(cx - shoulderHalfW * 0.85f, bottomY)
                close()
            }
            drawPath(path = hem, color = primary.copy(alpha = 0.22f))
            drawPath(
                path = hem,
                color = lerp(primary, Color.White, 0.25f).copy(alpha = 0.7f),
                style = Stroke(width = accentStroke * 0.65f),
            )
            drawLine(
                color = primary.copy(alpha = 0.75f),
                start = Offset(cx, shoulderTopY + minDim * 0.08f),
                end = Offset(cx, bottomY - minDim * 0.02f),
                strokeWidth = accentStroke * 0.45f,
                cap = StrokeCap.Round,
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
    skinHighlight: Color,
    skinShadow: Color,
    eyeLight: Color,
    eyeIris: Color,
    eyeLimbal: Color,
    pupilRatio: Float,
    browColor: Color,
    isFemme: Boolean,
    isCyber: Boolean,
    pulse: Float,
    sway: Float,
    orbitAngle: Float,
    blinkOpenness: Float,
    highDetail: Boolean,
    motion: AvatarMotionFrame,
) {
    val eyeDx = headRx * 0.36f
    val eyeY = headCenter.y + headRy * 0.06f
    val browBaseY = eyeY - headRy * 0.23f + motion.browOffsetY * headRy * 0.085f
    val mouthY = headCenter.y + headRy * 0.54f
    val strokeW = (headRx * 0.082f).coerceAtLeast(1.0f)
    val darkInk = Color(0xFF0A101E)

    // Sculpted arched eyebrows with reactive elevation & asymmetry
    val leftBrowY = browBaseY - motion.browAsymmetry * headRy * 0.065f
    val rightBrowY = browBaseY + motion.browAsymmetry * headRy * 0.025f
    val concernFurrow = if (motion.smileBoost < -0.3f) headRy * 0.055f else 0f
    val leftBrowTilt = when (mood) {
        AvatarMood.CURIOUS -> -headRy * 0.07f
        AvatarMood.FOCUSED, AvatarMood.PROTECTIVE -> headRy * 0.055f
        else -> 0f
    } + concernFurrow
    val rightBrowTilt = when (mood) {
        AvatarMood.CURIOUS -> headRy * 0.02f
        AvatarMood.FOCUSED, AvatarMood.PROTECTIVE -> headRy * 0.055f
        else -> 0f
    } + concernFurrow
    val leftBrow = Path().apply {
        moveTo(headCenter.x - eyeDx - headRx * 0.16f, leftBrowY + leftBrowTilt + headRy * 0.02f)
        quadraticTo(
            headCenter.x - eyeDx,
            leftBrowY - headRy * 0.055f + leftBrowTilt * 0.2f,
            headCenter.x - eyeDx + headRx * 0.15f,
            leftBrowY - leftBrowTilt * 0.5f,
        )
    }
    val rightBrow = Path().apply {
        moveTo(headCenter.x + eyeDx - headRx * 0.15f, rightBrowY - rightBrowTilt * 0.5f)
        quadraticTo(
            headCenter.x + eyeDx,
            rightBrowY - headRy * 0.055f + rightBrowTilt * 0.2f,
            headCenter.x + eyeDx + headRx * 0.16f,
            rightBrowY + rightBrowTilt + headRy * 0.02f,
        )
    }
    drawPath(leftBrow, color = browColor.copy(alpha = 0.92f), style = Stroke(width = strokeW * 0.95f, cap = StrokeCap.Round))
    drawPath(rightBrow, color = browColor.copy(alpha = 0.92f), style = Stroke(width = strokeW * 0.95f, cap = StrokeCap.Round))
    if (highDetail) {
        val browSheen = lerp(browColor, Color.White, 0.42f).copy(alpha = 0.38f)
        drawPath(leftBrow, color = browSheen, style = Stroke(width = strokeW * 0.32f, cap = StrokeCap.Round))
        drawPath(rightBrow, color = browSheen, style = Stroke(width = strokeW * 0.32f, cap = StrokeCap.Round))
    }

    // Almond portrait eyes. Mood changes the opening, and the iris always uses the chosen eye color.
    val eyeOpenScale = when {
        mood == AvatarMood.HAPPY || motion.happyEyesOverride -> 0.56f
        mood == AvatarMood.FOCUSED || mood == AvatarMood.PROTECTIVE -> 0.68f
        mood == AvatarMood.CALM -> 0.86f
        mood == AvatarMood.SURPRISED -> 1.16f
        else -> 1f
    }
    val eyeH = (headRy * 0.20f) * blinkOpenness * motion.eyeScaleY.coerceIn(0.55f, 1.32f) * eyeOpenScale
    val eyeW = headRx * (if (isFemme) 0.32f else 0.28f)
    val smiling = mood == AvatarMood.HAPPY || motion.happyEyesOverride
    val baseGazeX = when (mood) {
                AvatarMood.THINKING -> cos(Math.toRadians(orbitAngle.toDouble())).toFloat() * headRx * 0.05f
                AvatarMood.CURIOUS -> headRx * 0.045f
                else -> sway * headRx * 0.018f
            }
            val baseGazeY = if (mood == AvatarMood.THINKING) -headRy * 0.015f else 0f
            val gazeX = (baseGazeX + motion.gazeOffsetX * headRx * 0.055f).coerceIn(-headRx * 0.075f, headRx * 0.075f)
            val gazeY = (baseGazeY + motion.gazeOffsetY * headRy * 0.045f).coerceIn(-headRy * 0.055f, headRy * 0.055f)

            for (side in listOf(-1f, 1f)) {
                val ex = headCenter.x + side * eyeDx
                val eyeRect = Rect(
                    left = ex - eyeW / 2f,
                    top = eyeY - eyeH / 2f,
                    right = ex + eyeW / 2f,
                    bottom = eyeY + eyeH / 2f,
                )
                val eyeClip = Path().apply { addOval(eyeRect) }

                drawOval(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFFFF8F4), Color(0xFFE4DDD8)),
                        center = Offset(ex - side * eyeW * 0.08f, eyeY - eyeH * 0.08f),
                        radius = eyeW * 0.7f,
                    ),
                    topLeft = eyeRect.topLeft,
                    size = eyeRect.size,
                )

                if (blinkOpenness > 0.18f && eyeH > 1.1f) {
                    clipPath(eyeClip) {
                        val irisCenter = Offset(ex + gazeX, eyeY + gazeY)
                        val irisR = (eyeH * 0.58f).coerceAtLeast(1.1f)

                        drawCircle(color = eyeLimbal, radius = irisR, center = irisCenter)
                        drawCircle(
                            brush = Brush.radialGradient(
                                0.00f to lerp(eyeLight, Color.White, 0.25f),
                                0.20f to eyeLight,
                                0.62f to eyeIris,
                                1.00f to eyeLimbal,
                                center = Offset(irisCenter.x - irisR * 0.08f, irisCenter.y - irisR * 0.12f),
                                radius = irisR,
                            ),
                            radius = irisR * 0.92f,
                            center = irisCenter,
                        )
                        if (highDetail && irisR > 3.2f) {
                            for (fiber in 0 until 7) {
                                val angle = Math.toRadians((-78.0 + fiber * 26.0))
                                val c = cos(angle).toFloat()
                                val s = sin(angle).toFloat()
                                drawLine(
                                    color = eyeLimbal.copy(alpha = 0.34f),
                                    start = Offset(irisCenter.x + c * irisR * 0.42f, irisCenter.y + s * irisR * 0.42f),
                                    end = Offset(irisCenter.x + c * irisR * 0.9f, irisCenter.y + s * irisR * 0.9f),
                                    strokeWidth = (irisR * 0.055f).coerceAtLeast(0.4f),
                                    cap = StrokeCap.Round,
                                )
                            }
                        }
                        drawCircle(
                            color = Color(0xFF120C0A),
                            radius = (irisR * pupilRatio).coerceAtLeast(0.7f),
                            center = irisCenter,
                        )
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(Color(0xFF2A1A16).copy(alpha = 0.22f), Color.Transparent),
                                startY = eyeRect.top,
                                endY = eyeRect.top + eyeRect.height * 0.36f,
                            ),
                            topLeft = eyeRect.topLeft,
                            size = Size(eyeRect.width, eyeRect.height * 0.36f),
                        )
                        // Primary specular catchlight
                        drawCircle(
                            color = Color.White.copy(alpha = 0.95f),
                            radius = (irisR * 0.28f).coerceAtLeast(0.8f),
                            center = Offset(irisCenter.x - irisR * 0.34f, irisCenter.y - irisR * 0.34f),
                        )
                        // Micro secondary catchlight in high detail or during reactive delight
                        if (highDetail || motion.eyeSparkleAlpha > 0.15f) {
                            drawCircle(
                                color = Color.White.copy(
                                    alpha = maxOf(
                                        if (highDetail) 0.75f else 0f,
                                        motion.eyeSparkleAlpha * 0.95f,
                                    ),
                                ),
                                radius = (irisR * (0.13f + 0.12f * motion.eyeSparkleAlpha)).coerceAtLeast(0.6f),
                                center = Offset(irisCenter.x + irisR * 0.32f, irisCenter.y + irisR * 0.28f),
                            )
                        }
                    }
                }

                if (highDetail) {
                    drawCircle(
                        color = Color(0xFFE7A090).copy(alpha = 0.72f),
                        radius = (eyeW * 0.07f).coerceAtLeast(0.6f),
                        center = Offset(ex - side * eyeW * 0.40f, eyeY + eyeH * 0.08f),
                    )
                }

                // Upper lash line with subtle outer taper/wing
                val wingExtra = if (isFemme) headRx * 0.05f else headRx * 0.018f
                val upperLash = Path().apply {
                    moveTo(ex - eyeW * 0.54f - (if (side < 0f) wingExtra else 0f), eyeY - eyeH * 0.08f)
                    quadraticTo(
                        ex,
                        eyeY - eyeH * 0.72f,
                        ex + eyeW * 0.54f + (if (side > 0f) wingExtra else 0f),
                        eyeY - eyeH * 0.08f,
                    )
                }
                drawPath(
                    path = upperLash,
                    color = browColor,
                    style = Stroke(width = strokeW * (if (isFemme) 1.05f else 0.82f), cap = StrokeCap.Round),
                )
                if (highDetail) {
                    drawArc(
                        color = Color.White.copy(alpha = 0.32f),
                        startAngle = 18f,
                        sweepAngle = 144f,
                        useCenter = false,
                        topLeft = Offset(ex - eyeW * 0.40f, eyeY - eyeH * 0.15f),
                        size = Size(eyeW * 0.80f, eyeH * 0.62f),
                        style = Stroke(width = strokeW * 0.26f, cap = StrokeCap.Round),
                    )
                    drawOval(
                        color = skinShadow.copy(alpha = 0.14f),
                        topLeft = Offset(ex - eyeW * 0.42f, eyeY + eyeH * 0.46f),
                        size = Size(eyeW * 0.84f, eyeH * 0.36f),
                    )
                }
                if (smiling && highDetail) {
                    val crinkle = Path().apply {
                        moveTo(ex + side * eyeW * 0.58f, eyeY)
                        quadraticTo(
                            ex + side * eyeW * 0.86f,
                            eyeY + eyeH * 0.35f,
                            ex + side * eyeW * 0.62f,
                            eyeY + eyeH * 0.85f,
                        )
                    }
                    drawPath(
                        path = crinkle,
                        color = skinShadow.copy(alpha = 0.4f),
                        style = Stroke(width = strokeW * 0.32f, cap = StrokeCap.Round),
                    )
                }
            }
    if (isCyber && mood == AvatarMood.FOCUSED) {
        drawLine(
            color = lerp(primary, eyeIris, 0.4f).copy(alpha = 0.5f + 0.2f * pulse),
            start = Offset(headCenter.x - eyeDx - eyeW * 0.1f, eyeY + eyeH * 0.95f),
            end = Offset(headCenter.x + eyeDx + eyeW * 0.1f, eyeY + eyeH * 0.95f),
            strokeWidth = strokeW * 0.38f,
            cap = StrokeCap.Round,
        )
    }

    // Sculpted nose bridge highlight + soft tip shadow
    if (highDetail) {
        drawLine(
            color = skinHighlight.copy(alpha = 0.65f),
            start = Offset(headCenter.x - headRx * 0.02f, eyeY + headRy * 0.10f),
            end = Offset(headCenter.x - headRx * 0.03f, eyeY + headRy * 0.26f),
            strokeWidth = strokeW * 0.55f,
            cap = StrokeCap.Round,
        )
    }
    drawArc(
        color = skinShadow.copy(alpha = 0.78f),
        startAngle = 20f,
        sweepAngle = 140f,
        useCenter = false,
        topLeft = Offset(headCenter.x - headRx * 0.07f, eyeY + headRy * 0.23f),
        size = Size(headRx * 0.14f, headRy * 0.09f),
        style = Stroke(width = strokeW * 0.65f, cap = StrokeCap.Round),
    )

    // Mouth expression with reactive overrides + subtle lip tint in high detail
    val lipTint = Color(0xFFC96B6E).copy(alpha = if (isFemme) 0.62f else 0.42f)
    when {
        motion.smileBoost < -0.35f -> {
            // Concerned upturned frown during error / concern reaction
            drawArc(
                color = darkInk.copy(alpha = 0.85f),
                startAngle = 200f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(headCenter.x - headRx * 0.19f, mouthY - headRy * 0.02f),
                size = Size(headRx * 0.38f, headRy * 0.18f),
                style = Stroke(width = strokeW * 0.95f, cap = StrokeCap.Round),
            )
        }
        motion.mouthOpenness > 0.32f && motion.smileBoost > 0.35f -> {
            // Radiant open joyful smile during celebration / delight
            val smileW = headRx * (0.44f + 0.08f * motion.smileBoost)
            val smileH = headRy * (0.14f + 0.15f * motion.mouthOpenness)
            val smilePath = Path().apply {
                moveTo(headCenter.x - smileW / 2f, mouthY - smileH * 0.15f)
                quadraticTo(headCenter.x, mouthY - smileH * 0.02f, headCenter.x + smileW / 2f, mouthY - smileH * 0.15f)
                quadraticTo(headCenter.x, mouthY + smileH * 1.15f, headCenter.x - smileW / 2f, mouthY - smileH * 0.15f)
                close()
            }
            drawPath(smilePath, color = lerp(darkInk, Color(0xFF4A1826), 0.45f))
            drawPath(smilePath, color = darkInk.copy(alpha = 0.85f), style = Stroke(width = strokeW * 0.75f))
        }
        motion.mouthOpenness > 0.25f && mood != AvatarMood.HAPPY -> {
            // Expressive open mouth for curious reaction / active thinking speech pulse
            val openRx = headRx * (0.10f + 0.05f * motion.mouthOpenness)
            val openRy = headRy * (0.06f + 0.06f * motion.mouthOpenness)
            drawOval(
                color = lipTint,
                topLeft = Offset(headCenter.x - openRx * 1.15f, mouthY - openRy * 1.15f),
                size = Size(openRx * 2.3f, openRy * 2.3f),
            )
            drawOval(
                color = darkInk.copy(alpha = 0.78f),
                topLeft = Offset(headCenter.x - openRx, mouthY - openRy),
                size = Size(openRx * 2f, openRy * 2f),
                style = Stroke(width = strokeW * 0.85f),
            )
        }
        mood == AvatarMood.HAPPY || motion.smileBoost > 0.35f -> {
            if (highDetail) {
                drawArc(
                    color = lipTint,
                    startAngle = 12f,
                    sweepAngle = 156f,
                    useCenter = false,
                    topLeft = Offset(headCenter.x - headRx * 0.23f, mouthY - headRy * 0.09f),
                    size = Size(headRx * 0.46f, headRy * 0.25f),
                    style = Stroke(width = strokeW * 1.45f, cap = StrokeCap.Round),
                )
            }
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
        mood == AvatarMood.CURIOUS || mood == AvatarMood.SURPRISED -> {
            val mouthRadius = if (mood == AvatarMood.SURPRISED) headRx * 0.125f else headRx * 0.095f
            val mouthX = headCenter.x + if (mood == AvatarMood.SURPRISED) 0f else headRx * 0.04f
            drawCircle(
                color = lipTint,
                radius = mouthRadius,
                center = Offset(mouthX, mouthY),
            )
            drawCircle(
                color = darkInk.copy(alpha = 0.78f),
                radius = mouthRadius * 0.84f,
                center = Offset(mouthX, mouthY),
                style = Stroke(width = strokeW * 0.85f),
            )
        }
        mood == AvatarMood.PROTECTIVE || mood == AvatarMood.FOCUSED -> {
            drawLine(
                color = darkInk.copy(alpha = 0.82f),
                start = Offset(headCenter.x - headRx * 0.18f, mouthY),
                end = Offset(headCenter.x + headRx * 0.18f, mouthY),
                strokeWidth = strokeW * 0.95f,
                cap = StrokeCap.Round,
            )
        }
        mood == AvatarMood.THINKING -> {
            drawLine(
                color = darkInk.copy(alpha = 0.74f),
                start = Offset(headCenter.x - headRx * 0.14f, mouthY + headRy * 0.02f),
                end = Offset(headCenter.x + headRx * 0.16f, mouthY - headRy * 0.03f),
                strokeWidth = strokeW * 0.85f,
                cap = StrokeCap.Round,
            )
        }
        else -> {
            if (highDetail) {
                drawArc(
                    color = lipTint,
                    startAngle = 22f,
                    sweepAngle = 136f,
                    useCenter = false,
                    topLeft = Offset(headCenter.x - headRx * 0.18f, mouthY - headRy * 0.06f),
                    size = Size(headRx * 0.36f, headRy * 0.16f),
                    style = Stroke(width = strokeW * 1.35f, cap = StrokeCap.Round),
                )
            }
            drawArc(
                color = darkInk.copy(alpha = 0.80f),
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

private fun DrawScope.drawAuraBack(
    aura: AvatarAura,
    center: Offset,
    minDim: Float,
    primary: Color,
    secondary: Color,
    orbitAngle: Float,
    pulse: Float,
    highDetail: Boolean,
) {
    val strokeW = (minDim * 0.026f).coerceAtLeast(1.2f)
    when (aura) {
        AvatarAura.NONE -> Unit
        AvatarAura.HALO -> {
            val r = minDim * (0.43f + 0.02f * pulse)
            drawCircle(
                color = primary.copy(alpha = 0.16f + 0.14f * pulse),
                radius = r,
                center = center,
                style = Stroke(width = strokeW * 2.5f),
            )
            drawCircle(
                color = lerp(primary, Color.White, 0.25f).copy(alpha = 0.42f + 0.28f * pulse),
                radius = r,
                center = center,
                style = Stroke(width = strokeW * 0.85f),
            )
        }
        AvatarAura.SPARKS -> {
            val count = if (highDetail) 8 else 6
            for (i in 0 until count) {
                val deg = (orbitAngle + i * (360f / count)) % 360f
                if (deg < 180f) continue // Front half drawn in drawAuraFront
                val rad = Math.toRadians(deg.toDouble())
                val dist = minDim * (0.42f + (if (i % 2 == 0) 0.03f else -0.02f) * pulse)
                val px = center.x + (cos(rad) * dist).toFloat()
                val py = center.y + (sin(rad) * dist * 0.72f).toFloat()
                val sparkColor = if (i % 2 == 0) primary else secondary
                drawCircle(
                    color = sparkColor.copy(alpha = 0.45f),
                    radius = (minDim * 0.022f) * (0.7f + 0.3f * pulse),
                    center = Offset(px, py),
                )
            }
        }
        AvatarAura.ORBIT -> {
            // Back half of 3D tilted orbital rings (180..360 deg)
            rotate(degrees = -18f + orbitAngle * 0.08f, pivot = center) {
                drawArc(
                    color = primary.copy(alpha = 0.34f),
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(center.x - minDim * 0.46f, center.y - minDim * 0.17f),
                    size = Size(minDim * 0.92f, minDim * 0.34f),
                    style = Stroke(width = strokeW * 0.9f),
                )
            }
            rotate(degrees = 26f - orbitAngle * 0.06f, pivot = center) {
                drawArc(
                    color = secondary.copy(alpha = 0.28f),
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(center.x - minDim * 0.44f, center.y - minDim * 0.15f),
                    size = Size(minDim * 0.88f, minDim * 0.30f),
                    style = Stroke(width = strokeW * 0.75f),
                )
            }
        }
        AvatarAura.GRID -> {
            drawCircle(
                color = primary.copy(alpha = 0.18f),
                radius = minDim * 0.44f,
                center = center,
                style = Stroke(width = strokeW * 0.7f),
            )
            if (highDetail) {
                drawCircle(
                    color = secondary.copy(alpha = 0.12f),
                    radius = minDim * 0.36f,
                    center = center,
                    style = Stroke(width = strokeW * 0.5f),
                )
                for (i in 0 until 8) {
                    val rad = Math.toRadians(i * 45.0)
                    val inner = minDim * 0.41f
                    val outer = minDim * 0.45f
                    drawLine(
                        color = primary.copy(alpha = 0.28f),
                        start = Offset(center.x + (cos(rad) * inner).toFloat(), center.y + (sin(rad) * inner).toFloat()),
                        end = Offset(center.x + (cos(rad) * outer).toFloat(), center.y + (sin(rad) * outer).toFloat()),
                        strokeWidth = strokeW * 0.5f,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
        AvatarAura.RIBBON -> {
            val ribbon = Path().apply {
                moveTo(center.x - minDim * 0.46f, center.y + minDim * 0.08f)
                quadraticTo(center.x - minDim * 0.1f, center.y - minDim * 0.22f, center.x + minDim * 0.16f, center.y)
                quadraticTo(center.x + minDim * 0.38f, center.y + minDim * 0.18f, center.x + minDim * 0.48f, center.y - minDim * 0.04f)
            }
            drawPath(
                path = ribbon,
                color = primary.copy(alpha = 0.28f),
                style = Stroke(width = strokeW * 2.4f, cap = StrokeCap.Round),
            )
        }
        AvatarAura.CONSTELLATION -> {
            val nodes = listOf(
                Offset(center.x - minDim * 0.40f, center.y - minDim * 0.22f),
                Offset(center.x - minDim * 0.28f, center.y + minDim * 0.05f),
                Offset(center.x - minDim * 0.44f, center.y + minDim * 0.18f),
            )
            for (i in 0 until nodes.lastIndex) {
                drawLine(color = primary.copy(alpha = 0.35f), start = nodes[i], end = nodes[i + 1], strokeWidth = strokeW * 0.35f)
            }
            nodes.forEach { node ->
                drawCircle(color = primary.copy(alpha = 0.55f), radius = minDim * 0.012f, center = node)
            }
        }
    }
}

private fun DrawScope.drawAuraFront(
    aura: AvatarAura,
    center: Offset,
    minDim: Float,
    primary: Color,
    secondary: Color,
    orbitAngle: Float,
    pulse: Float,
    highDetail: Boolean,
) {
    val strokeW = (minDim * 0.024f).coerceAtLeast(1.1f)
    when (aura) {
        AvatarAura.NONE -> Unit
        AvatarAura.HALO -> {
            if (highDetail) {
                val rad = Math.toRadians(orbitAngle.toDouble())
                val r = minDim * (0.43f + 0.02f * pulse)
                val bead = Offset(center.x + (cos(rad) * r).toFloat(), center.y + (sin(rad) * r).toFloat())
                drawCircle(color = primary.copy(alpha = 0.45f), radius = minDim * 0.032f, center = bead)
                drawCircle(color = Color.White.copy(alpha = 0.92f), radius = minDim * 0.013f, center = bead)
            }
        }
        AvatarAura.SPARKS -> {
            val count = if (highDetail) 8 else 6
            for (i in 0 until count) {
                val deg = (orbitAngle + i * (360f / count)) % 360f
                if (deg >= 180f) continue // Back half drawn in drawAuraBack
                val rad = Math.toRadians(deg.toDouble())
                val dist = minDim * (0.42f + (if (i % 2 == 0) 0.035f else -0.02f) * pulse)
                val px = center.x + (cos(rad) * dist).toFloat()
                val py = center.y + (sin(rad) * dist * 0.72f).toFloat()
                val sparkColor = if (i % 2 == 0) primary else secondary
                val sparkR = (minDim * 0.028f) * (0.75f + 0.35f * pulse)
                drawCircle(
                    color = sparkColor.copy(alpha = 0.32f),
                    radius = sparkR * 1.9f,
                    center = Offset(px, py),
                )
                drawCircle(
                    color = lerp(sparkColor, Color.White, 0.35f),
                    radius = sparkR,
                    center = Offset(px, py),
                )
            }
        }
        AvatarAura.ORBIT -> {
            // Front half of 3D tilted orbital rings (0..180 deg) sweeping across the foreground
            rotate(degrees = -18f + orbitAngle * 0.08f, pivot = center) {
                drawArc(
                    brush = Brush.linearGradient(
                        colors = listOf(primary.copy(alpha = 0.25f), lerp(primary, Color.White, 0.35f).copy(alpha = 0.85f), primary.copy(alpha = 0.25f)),
                        start = Offset(center.x - minDim * 0.46f, center.y),
                        end = Offset(center.x + minDim * 0.46f, center.y),
                    ),
                    startAngle = 0f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(center.x - minDim * 0.46f, center.y - minDim * 0.17f),
                    size = Size(minDim * 0.92f, minDim * 0.34f),
                    style = Stroke(width = strokeW, cap = StrokeCap.Round),
                )
                val satRad = Math.toRadians((orbitAngle % 180f).toDouble())
                val sx = center.x + (cos(satRad) * minDim * 0.46f).toFloat()
                val sy = center.y + (sin(satRad) * minDim * 0.17f).toFloat()
                drawCircle(color = primary.copy(alpha = 0.40f), radius = minDim * 0.036f, center = Offset(sx, sy))
                drawCircle(color = Color.White.copy(alpha = 0.95f), radius = minDim * 0.016f, center = Offset(sx, sy))
            }
            rotate(degrees = 26f - orbitAngle * 0.06f, pivot = center) {
                drawArc(
                    color = secondary.copy(alpha = 0.52f),
                    startAngle = 0f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(center.x - minDim * 0.44f, center.y - minDim * 0.15f),
                    size = Size(minDim * 0.88f, minDim * 0.30f),
                    style = Stroke(width = strokeW * 0.75f, cap = StrokeCap.Round),
                )
            }
        }
        AvatarAura.GRID -> {
            rotate(degrees = orbitAngle, pivot = center) {
                drawArc(
                    color = lerp(primary, Color.White, 0.25f).copy(alpha = 0.72f),
                    startAngle = 0f,
                    sweepAngle = 68f,
                    useCenter = false,
                    topLeft = Offset(center.x - minDim * 0.44f, center.y - minDim * 0.44f),
                    size = Size(minDim * 0.88f, minDim * 0.88f),
                    style = Stroke(width = strokeW * 1.1f, cap = StrokeCap.Round),
                )
                drawArc(
                    color = secondary.copy(alpha = 0.60f),
                    startAngle = 180f,
                    sweepAngle = 68f,
                    useCenter = false,
                    topLeft = Offset(center.x - minDim * 0.44f, center.y - minDim * 0.44f),
                    size = Size(minDim * 0.88f, minDim * 0.88f),
                    style = Stroke(width = strokeW * 1.1f, cap = StrokeCap.Round),
                )
            }
        }
        AvatarAura.RIBBON -> {
            val ribbon = Path().apply {
                moveTo(center.x - minDim * 0.42f, center.y + minDim * 0.22f)
                quadraticTo(center.x, center.y + minDim * 0.38f, center.x + minDim * 0.2f, center.y + minDim * 0.12f)
                quadraticTo(center.x + minDim * 0.42f, center.y - minDim * 0.02f, center.x + minDim * 0.46f, center.y + minDim * 0.2f)
            }
            drawPath(
                path = ribbon,
                brush = Brush.linearGradient(
                    colors = listOf(primary.copy(alpha = 0.15f), lerp(primary, Color.White, 0.35f).copy(alpha = 0.9f), secondary.copy(alpha = 0.2f)),
                    start = Offset(center.x - minDim * 0.4f, center.y),
                    end = Offset(center.x + minDim * 0.4f, center.y),
                ),
                style = Stroke(width = strokeW * 1.3f, cap = StrokeCap.Round),
            )
        }
        AvatarAura.CONSTELLATION -> {
            val nodes = listOf(
                Offset(center.x + minDim * 0.36f, center.y - minDim * 0.28f),
                Offset(center.x + minDim * 0.44f, center.y - minDim * 0.02f),
                Offset(center.x + minDim * 0.30f, center.y + minDim * 0.22f),
            )
            for (i in 0 until nodes.lastIndex) {
                drawLine(
                    color = lerp(primary, Color.White, 0.3f).copy(alpha = 0.7f),
                    start = nodes[i],
                    end = nodes[i + 1],
                    strokeWidth = strokeW * 0.4f,
                    cap = StrokeCap.Round,
                )
            }
            nodes.forEach { node ->
                drawCircle(color = Color.White.copy(alpha = 0.9f), radius = minDim * 0.014f, center = node)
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
    highDetail: Boolean,
) {
    val fillBrush = Brush.linearGradient(
        colors = listOf(lerp(primary, Color.White, 0.28f), primary, secondary),
        start = Offset(center.x - radius, center.y - radius),
        end = Offset(center.x + radius, center.y + radius),
    )
    val rimColor = Color.White.copy(alpha = 0.60f)
    val rimWidth = (radius * 0.075f).coerceAtLeast(1.2f)

    when (form) {
        AvatarForm.CRYSTAL -> {
            val top = Offset(center.x, center.y - radius * 1.14f)
            val right = Offset(center.x + radius * 0.92f, center.y - radius * 0.10f)
            val bottom = Offset(center.x, center.y + radius * 1.14f)
            val left = Offset(center.x - radius * 0.92f, center.y - radius * 0.10f)
            val mid = Offset(center.x, center.y - radius * 0.10f)

            val outer = Path().apply {
                moveTo(top.x, top.y)
                lineTo(right.x, right.y)
                lineTo(bottom.x, bottom.y)
                lineTo(left.x, left.y)
                close()
            }
            drawPath(path = outer, brush = fillBrush)

            // 4-facet 3D shading
            val topLeftFacet = Path().apply {
                moveTo(top.x, top.y); lineTo(mid.x, mid.y); lineTo(left.x, left.y); close()
            }
            val topRightFacet = Path().apply {
                moveTo(top.x, top.y); lineTo(right.x, right.y); lineTo(mid.x, mid.y); close()
            }
            val bottomRightFacet = Path().apply {
                moveTo(mid.x, mid.y); lineTo(right.x, right.y); lineTo(bottom.x, bottom.y); close()
            }
            drawPath(topLeftFacet, color = Color.White.copy(alpha = 0.28f))
            drawPath(topRightFacet, color = Color.White.copy(alpha = 0.10f))
            drawPath(bottomRightFacet, color = Color.Black.copy(alpha = 0.22f))

            if (highDetail) {
                drawLine(Color.White.copy(alpha = 0.35f), top, bottom, strokeWidth = rimWidth * 0.5f)
                drawLine(Color.White.copy(alpha = 0.25f), left, right, strokeWidth = rimWidth * 0.5f)
            }
            drawPath(path = outer, color = rimColor, style = Stroke(width = rimWidth, join = StrokeJoin.Round))
        }
        AvatarForm.ORB -> {
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to lerp(primary, Color.White, 0.45f),
                    0.45f to primary,
                    0.82f to secondary,
                    1.0f to lerp(secondary, Color(0xFF060812), 0.55f),
                    center = Offset(center.x - radius * 0.28f, center.y - radius * 0.30f),
                    radius = radius * 1.30f,
                ),
                radius = radius,
                center = center,
            )
            // Glass specular bloom + Fresnel rim
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.48f), Color.Transparent),
                    center = Offset(center.x - radius * 0.32f, center.y - radius * 0.34f),
                    radius = radius * 0.42f,
                ),
                radius = radius * 0.42f,
                center = Offset(center.x - radius * 0.32f, center.y - radius * 0.34f),
            )
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(Color.White.copy(alpha = 0.65f), primary.copy(alpha = 0.2f), secondary.copy(alpha = 0.55f)),
                    start = Offset(center.x - radius, center.y - radius),
                    end = Offset(center.x + radius, center.y + radius),
                ),
                radius = radius,
                center = center,
                style = Stroke(width = rimWidth),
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
            if (highDetail) {
                // Luminous inner 4-point facet highlight
                val innerStar = Path()
                for (i in 0 until 8) {
                    val angle = (i * PI / 4.0) - (PI / 2.0)
                    val r = if (i % 2 == 0) radius * 0.72f else radius * 0.30f
                    val x = center.x + (cos(angle) * r).toFloat()
                    val y = center.y + (sin(angle) * r).toFloat()
                    if (i == 0) innerStar.moveTo(x, y) else innerStar.lineTo(x, y)
                }
                innerStar.close()
                drawPath(path = innerStar, color = Color.White.copy(alpha = 0.22f + 0.12f * pulse))
            }
            drawPath(path = path, color = rimColor, style = Stroke(width = rimWidth, join = StrokeJoin.Round))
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
            if (highDetail) {
                val innerHex = Path()
                for (i in 0 until 6) {
                    val angle = (i * PI / 3.0) - (PI / 6.0)
                    val x = center.x + (cos(angle) * radius * 0.76f).toFloat()
                    val y = center.y + (sin(angle) * radius * 0.76f).toFloat()
                    if (i == 0) innerHex.moveTo(x, y) else innerHex.lineTo(x, y)
                }
                innerHex.close()
                drawPath(path = innerHex, color = Color.White.copy(alpha = 0.30f), style = Stroke(width = rimWidth * 0.65f))
            }
            drawPath(path = path, color = rimColor, style = Stroke(width = rimWidth, join = StrokeJoin.Round))
        }
        AvatarForm.PULSE_RING -> {
            val ringW = radius * 0.34f
            drawCircle(brush = fillBrush, radius = radius * 0.85f, center = center, style = Stroke(width = ringW))
            drawCircle(color = Color.White.copy(alpha = 0.38f), radius = radius * 1.02f, center = center, style = Stroke(width = rimWidth * 0.6f))
            drawCircle(color = Color(0xFF070910).copy(alpha = 0.90f), radius = radius * 0.68f, center = center)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.85f), primary.copy(alpha = 0.65f), Color.Transparent),
                    center = center,
                    radius = radius * (0.45f + 0.15f * pulse),
                ),
                radius = radius * (0.45f + 0.15f * pulse),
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
    primary: Color,
    orbitAngle: Float,
    pulse: Float,
    blinkOpenness: Float,
    highDetail: Boolean,
) {
    val ink = Color(0xFF06101A)
    val highlight = Color.White.copy(alpha = 0.95f)
    val eyeOffsetX = radius * 0.28f
    val eyeY = center.y - radius * 0.04f
    val strokeW = (radius * 0.12f).coerceAtLeast(1.5f)

    when (mood) {
        AvatarMood.CALM -> {
            val eyeH = radius * 0.22f * blinkOpenness
            for (side in listOf(-1f, 1f)) {
                val ex = center.x + side * eyeOffsetX
                if (highDetail) {
                    drawCircle(color = primary.copy(alpha = 0.35f), radius = radius * 0.18f, center = Offset(ex, eyeY))
                }
                drawOval(
                    color = highlight,
                    topLeft = Offset(ex - radius * 0.11f, eyeY - eyeH / 2f),
                    size = Size(radius * 0.22f, eyeH),
                )
            }
            drawLine(
                color = highlight.copy(alpha = 0.78f),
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
        AvatarMood.SURPRISED -> {
            drawCircle(color = highlight, radius = radius * 0.15f, center = Offset(center.x - eyeOffsetX, eyeY))
            drawCircle(color = highlight, radius = radius * 0.15f, center = Offset(center.x + eyeOffsetX, eyeY))
            drawCircle(
                color = highlight,
                radius = radius * 0.11f,
                center = Offset(center.x, center.y + radius * 0.25f),
                style = Stroke(width = strokeW * 0.85f),
            )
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
                style = Stroke(width = strokeW * 1.1f, cap = StrokeCap.Round, join = StrokeJoin.Round),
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
