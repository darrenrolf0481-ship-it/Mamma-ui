package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.example.avatar.AvatarReactionEvent
import com.example.avatar.AvatarReactionType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Per-frame interpolated facial & body expression offsets applied on top of the avatar's base mood.
 * Values are normalized fractions of minDim / head dimensions so they scale identically from 34 dp to 132 dp.
 */
data class AvatarMotionFrame(
    val bodyBounceY: Float = 0f,
    val bodySwayX: Float = 0f,
    val bodyTiltDeg: Float = 0f,
    val bodyScale: Float = 1f,
    val shoulderLift: Float = 0f,
    val headNodY: Float = 0f,
    val headTiltDeg: Float = 0f,
    val headShakeX: Float = 0f,
    val hairSwayX: Float = 0f,
    val browOffsetY: Float = 0f,
    val browAsymmetry: Float = 0f,
    val eyeScaleY: Float = 1f,
    val gazeOffsetX: Float = 0f,
    val gazeOffsetY: Float = 0f,
    val mouthOpenness: Float = 0f,
    val smileBoost: Float = 0f,
    val cheekBlushAlpha: Float = 0f,
    val eyeSparkleAlpha: Float = 0f,
    val happyEyesOverride: Boolean = false,
    val celebrationBurstProgress: Float = 0f,
    val burstAccentMode: Int = BURST_NONE,
    val glowBoost: Float = 0f,
) {
    companion object {
        const val BURST_NONE = 0
        const val BURST_CELEBRATE = 1
        const val BURST_SPARK = 2
        const val BURST_ALERT = 3
    }
}

@Composable
fun rememberAvatarMotionFrame(
    reaction: AvatarReactionEvent,
    isThinking: Boolean,
    pulse: Float,
    orbitAngle: Float,
): AvatarMotionFrame {
    val burstProgress = remember { Animatable(1f) }

    LaunchedEffect(reaction.triggerId, reaction.type) {
        if (reaction.isActiveBurst && reaction.type.durationMs > 0L) {
            burstProgress.snapTo(0f)
            burstProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = reaction.type.durationMs.toInt(),
                    easing = LinearEasing,
                ),
            )
        } else {
            burstProgress.snapTo(1f)
        }
    }

    val listeningBlend by animateFloatAsState(
        targetValue = if (!isThinking && reaction.type == AvatarReactionType.LISTENING) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 260f),
        label = "avatar_listening_blend",
    )

    val thinkingBlend by animateFloatAsState(
        targetValue = if (isThinking || reaction.type == AvatarReactionType.THINKING_PULSE) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 220f),
        label = "avatar_thinking_blend",
    )

    val t = burstProgress.value
    val activeBurst = reaction.isActiveBurst && t < 0.999f

    val burstFrame = if (activeBurst) {
        computeBurstMotion(reaction.type, t)
    } else {
        AvatarMotionFrame()
    }

    // Blend sustained LISTENING or THINKING posture underneath/alongside any one-shot burst
    if (!activeBurst && thinkingBlend > 0.01f) {
        val rad = Math.toRadians((orbitAngle * 2.0).toDouble())
        val wave = sin(rad).toFloat()
        val lipPulse = (sin(rad * 2.5) * 0.5 + 0.5).toFloat()
        return AvatarMotionFrame(
            bodyBounceY = -0.022f * sin(pulse * PI.toFloat()) * thinkingBlend,
            bodyTiltDeg = wave * 2.4f * thinkingBlend,
            shoulderLift = -0.012f * pulse * thinkingBlend,
            headNodY = -0.014f * pulse * thinkingBlend,
            headTiltDeg = (-6.5f + wave * 4.5f) * thinkingBlend,
            hairSwayX = -wave * 0.020f * thinkingBlend,
            browOffsetY = -0.22f * thinkingBlend,
            browAsymmetry = 0.35f * thinkingBlend,
            gazeOffsetX = wave * 0.85f * thinkingBlend,
            gazeOffsetY = -0.35f * thinkingBlend,
            mouthOpenness = (0.14f + 0.24f * lipPulse) * thinkingBlend,
            glowBoost = (0.28f + 0.22f * pulse) * thinkingBlend,
        )
    }

    if (!activeBurst && listeningBlend > 0.01f) {
        val subtleSweep = sin(Math.toRadians((orbitAngle * 1.4).toDouble())).toFloat()
        return AvatarMotionFrame(
            bodyBounceY = -0.010f * pulse * listeningBlend,
            bodyTiltDeg = -2.2f * listeningBlend,
            bodyScale = 1f + 0.048f * listeningBlend,
            headNodY = (0.016f * sin(pulse * PI.toFloat())) * listeningBlend,
            headTiltDeg = (-5.5f + subtleSweep * 1.8f) * listeningBlend,
            hairSwayX = 0.012f * listeningBlend,
            browOffsetY = -0.28f * listeningBlend,
            eyeScaleY = 1f + 0.12f * listeningBlend,
            gazeOffsetX = subtleSweep * 0.55f * listeningBlend,
            gazeOffsetY = 0.42f * listeningBlend,
            smileBoost = 0.30f * listeningBlend,
            eyeSparkleAlpha = 0.40f * listeningBlend,
            glowBoost = 0.22f * listeningBlend,
        )
    }

    return burstFrame
}

private fun computeBurstMotion(type: AvatarReactionType, t: Float): AvatarMotionFrame {
    // Smooth attack & graceful decay envelope
    val envelope = sin(t * PI.toFloat()).coerceIn(0f, 1f)
    val fastAttackDecay = when {
        t < 0.15f -> t / 0.15f
        else -> (1f - (t - 0.15f) / 0.85f).coerceIn(0f, 1f)
    }

    return when (type) {
        AvatarReactionType.CELEBRATE_TASK -> {
            // Two joyful hops + shoulder cheer + radiant open smile + star burst
            val hop1 = if (t < 0.48f) sin((t / 0.48f) * PI.toFloat()) else 0f
            val hop2 = if (t in 0.45f..0.88f) sin(((t - 0.45f) / 0.43f) * PI.toFloat()) * 0.68f else 0f
            val hop = (hop1 + hop2).coerceIn(0f, 1.15f)
            val sway = sin(t * 4f * PI.toFloat()) * fastAttackDecay
            val peakSmile = if (t < 0.82f) sin((t / 0.82f) * PI.toFloat()) else 0f
            AvatarMotionFrame(
                bodyBounceY = -0.068f * hop,
                bodySwayX = 0.022f * sway,
                bodyTiltDeg = 5.5f * sway,
                bodyScale = 1f + 0.055f * hop,
                shoulderLift = -0.042f * hop,
                headNodY = -0.022f * hop,
                headTiltDeg = 7.5f * sway,
                hairSwayX = -0.038f * sway,
                browOffsetY = -0.65f * peakSmile,
                eyeScaleY = 1.15f,
                gazeOffsetY = -0.25f * peakSmile,
                mouthOpenness = 0.78f * peakSmile,
                smileBoost = 1.0f * peakSmile,
                cheekBlushAlpha = 0.48f * peakSmile,
                eyeSparkleAlpha = 1.0f * peakSmile,
                happyEyesOverride = t in 0.10f..0.76f,
                celebrationBurstProgress = t,
                burstAccentMode = AvatarMotionFrame.BURST_CELEBRATE,
                glowBoost = 0.85f * fastAttackDecay,
            )
        }

        AvatarReactionType.SURPRISED_DELIGHT -> {
            // Crisp startled-happy pop-up, wide sparkly eyes, delighted grin, spark glints
            val pop = sin(t * 2f * PI.toFloat()).coerceAtLeast(0f) * fastAttackDecay
            val wiggle = sin(t * 3f * PI.toFloat()) * fastAttackDecay
            AvatarMotionFrame(
                bodyBounceY = -0.052f * pop,
                bodyTiltDeg = 4.2f * wiggle,
                bodyScale = 1f + 0.062f * fastAttackDecay,
                shoulderLift = -0.032f * fastAttackDecay,
                headNodY = -0.025f * fastAttackDecay,
                headTiltDeg = 6.0f * wiggle,
                hairSwayX = -0.028f * wiggle,
                browOffsetY = -0.95f * fastAttackDecay,
                eyeScaleY = 1f + 0.30f * fastAttackDecay,
                gazeOffsetY = -0.20f * fastAttackDecay,
                mouthOpenness = 0.62f * envelope,
                smileBoost = 0.88f * envelope,
                cheekBlushAlpha = 0.42f * envelope,
                eyeSparkleAlpha = 1.0f * fastAttackDecay,
                celebrationBurstProgress = t,
                burstAccentMode = AvatarMotionFrame.BURST_SPARK,
                glowBoost = 0.72f * fastAttackDecay,
            )
        }

        AvatarReactionType.CURIOUS_LEAN -> {
            // Expressive side head tilt, asymmetric raised brow, attentive lean-in & scanning gaze
            val lean = sin(t * PI.toFloat())
            val glance = sin(t * 2f * PI.toFloat())
            AvatarMotionFrame(
                bodyBounceY = -0.016f * lean,
                bodySwayX = -0.018f * lean,
                bodyTiltDeg = -4.8f * lean,
                bodyScale = 1f + 0.058f * lean,
                shoulderLift = -0.015f * lean,
                headNodY = -0.008f * lean,
                headTiltDeg = -13.5f * lean,
                hairSwayX = 0.032f * lean,
                browOffsetY = -0.45f * lean,
                browAsymmetry = 1.0f * lean,
                eyeScaleY = 1f + 0.16f * lean,
                gazeOffsetX = (0.65f + 0.25f * glance) * lean,
                gazeOffsetY = -0.32f * lean,
                mouthOpenness = 0.34f * lean,
                smileBoost = 0.15f * lean,
                eyeSparkleAlpha = 0.55f * lean,
                glowBoost = 0.38f * lean,
            )
        }

        AvatarReactionType.NOD_ACKNOWLEDGE -> {
            // Crisp double head-nod with warm reassuring smile
            val nodWave = abs(sin(t * 2f * PI.toFloat())) * fastAttackDecay
            AvatarMotionFrame(
                bodyBounceY = 0.016f * nodWave,
                bodyScale = 1f + 0.026f * envelope,
                shoulderLift = 0.012f * nodWave,
                headNodY = 0.055f * nodWave,
                headTiltDeg = 2.5f * envelope,
                browOffsetY = -0.36f * envelope,
                eyeScaleY = 1f - 0.14f * nodWave,
                gazeOffsetY = 0.22f * nodWave,
                mouthOpenness = 0.18f * envelope,
                smileBoost = 0.62f * envelope,
                cheekBlushAlpha = 0.20f * envelope,
                glowBoost = 0.35f * envelope,
            )
        }

        AvatarReactionType.CONCERN_SHAKE -> {
            // Rapid damped horizontal head-shake, furrowed brows, protective brace, alert ring
            val shake = sin(t * 5f * PI.toFloat()) * fastAttackDecay
            val brace = sin(t * PI.toFloat())
            AvatarMotionFrame(
                bodyBounceY = 0.014f * brace,
                bodySwayX = 0.014f * shake,
                bodyTiltDeg = 2.2f * shake,
                shoulderLift = -0.028f * brace,
                headShakeX = 0.048f * shake,
                headTiltDeg = 4.5f * shake,
                hairSwayX = -0.045f * shake,
                browOffsetY = 0.85f * brace,
                eyeScaleY = 1f - 0.16f * brace,
                gazeOffsetX = -0.35f * shake,
                mouthOpenness = 0.12f * brace,
                smileBoost = -0.75f * brace,
                celebrationBurstProgress = t,
                burstAccentMode = AvatarMotionFrame.BURST_ALERT,
                glowBoost = 0.45f * fastAttackDecay,
            )
        }

        else -> AvatarMotionFrame()
    }
}

/**
 * Draws celebratory expanding halo ring, twinkling 4-point star sparkles, or an alert ripple
 * over the avatar when a dynamic reaction burst is active.
 */
internal fun DrawScope.drawReactionBurstOverlay(
    motion: AvatarMotionFrame,
    center: Offset,
    minDim: Float,
    primary: Color,
    secondary: Color,
) {
    val p = motion.celebrationBurstProgress
    if (motion.burstAccentMode == AvatarMotionFrame.BURST_NONE || p <= 0.001f || p >= 0.999f) return

    val fade = (1f - p).coerceIn(0f, 1f)
    when (motion.burstAccentMode) {
        AvatarMotionFrame.BURST_CELEBRATE -> {
            // Expanding golden/primary radiant ring
            val ringRadius = minDim * (0.24f + 0.25f * p)
            drawCircle(
                color = primary.copy(alpha = 0.70f * fade),
                radius = ringRadius,
                center = center,
                style = Stroke(width = (minDim * 0.032f * fade).coerceAtLeast(1.0f)),
            )
            // 6 twinkling 4-point celebration stars shooting outward
            for (i in 0 until 6) {
                val angle = Math.toRadians((i * 60.0) - 30.0 + p * 38.0)
                val dist = minDim * (0.22f + 0.24f * sin(p * PI.toFloat() * 0.85f))
                val sx = center.x + (cos(angle) * dist).toFloat()
                val sy = center.y + (sin(angle) * dist).toFloat()
                val starR = minDim * (0.055f * sin(p * PI.toFloat())).coerceAtLeast(0f)
                if (starR > 0.5f) {
                    val starColor = when (i % 3) {
                        0 -> Color(0xFFFFE082)
                        1 -> primary
                        else -> Color.White
                    }.copy(alpha = (0.95f * fade).coerceIn(0f, 1f))
                    drawFourPointStar(Offset(sx, sy), starR, starColor)
                }
            }
        }

        AvatarMotionFrame.BURST_SPARK -> {
            // Crisp 4 corner delight glints
            for (i in 0 until 4) {
                val angle = Math.toRadians(45.0 + i * 90.0 + p * 22.0)
                val dist = minDim * (0.31f + 0.12f * p)
                val sx = center.x + (cos(angle) * dist).toFloat()
                val sy = center.y + (sin(angle) * dist).toFloat()
                val starR = minDim * (0.052f * sin(p * PI.toFloat())).coerceAtLeast(0f)
                if (starR > 0.5f) {
                    val c = if (i % 2 == 0) Color.White else primary
                    drawFourPointStar(Offset(sx, sy), starR, c.copy(alpha = 0.92f * fade))
                }
            }
        }

        AvatarMotionFrame.BURST_ALERT -> {
            // Double subtle coral/amber ripple ring
            val alertColor = Color(0xFFFF6B6B)
            val r1 = minDim * (0.32f + 0.16f * p)
            drawCircle(
                color = alertColor.copy(alpha = 0.65f * fade),
                radius = r1,
                center = center,
                style = Stroke(width = (minDim * 0.028f * fade).coerceAtLeast(1.0f)),
            )
            if (p > 0.2f) {
                val p2 = ((p - 0.2f) / 0.8f).coerceIn(0f, 1f)
                val fade2 = 1f - p2
                drawCircle(
                    color = secondary.copy(alpha = 0.45f * fade2),
                    radius = minDim * (0.28f + 0.19f * p2),
                    center = center,
                    style = Stroke(width = (minDim * 0.020f * fade2).coerceAtLeast(0.8f)),
                )
            }
        }
    }
}

private fun DrawScope.drawFourPointStar(
    center: Offset,
    radius: Float,
    color: Color,
) {
    val inner = radius * 0.28f
    val path = Path().apply {
        moveTo(center.x, center.y - radius)
        lineTo(center.x + inner, center.y - inner)
        lineTo(center.x + radius, center.y)
        lineTo(center.x + inner, center.y + inner)
        lineTo(center.x, center.y + radius)
        lineTo(center.x - inner, center.y + inner)
        lineTo(center.x - radius, center.y)
        lineTo(center.x - inner, center.y - inner)
        close()
    }
    drawPath(path = path, color = color)
}
