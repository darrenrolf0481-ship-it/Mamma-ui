package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AmberOnContainer
import com.example.ui.theme.AmberTertiary
import com.example.ui.theme.SignalStarlight
import com.example.ui.theme.SignalWaveAqua
import com.example.ui.theme.SignalWaveCobalt
import com.example.ui.theme.SignalWaveCyan
import com.example.ui.theme.SignalWaveIndigo
import com.example.ui.theme.SignalWaveLavender
import com.example.ui.visualization.GalaxyArmGuide
import com.example.ui.visualization.GalaxyDustMote
import com.example.ui.visualization.MemoryGalaxyEdge
import com.example.ui.visualization.MemoryGalaxyEngine
import com.example.ui.visualization.MemoryGalaxyNode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin

internal val GalaxyVoid = Color(0xFF060A15)
internal val GalaxyCoreGold = AmberTertiary
internal val GalaxyCoreCream = AmberOnContainer
internal val GalaxyStarWhite = Color(0xFFF5F8FF)
internal val GalaxyMist = SignalStarlight
internal val GalaxyArmPalette = listOf(
    SignalWaveAqua,
    SignalWaveLavender,
    SignalWaveCyan,
    SignalWaveCobalt,
)
internal const val GALAXY_TWO_PI_F = (2.0 * PI).toFloat()

internal fun galaxyArmColor(armIndex: Int): Color =
    GalaxyArmPalette[armIndex.mod(GalaxyArmPalette.size)]

private data class CosmicFieldStar(
    val x: Float,
    val y: Float,
    val radiusDp: Float,
    val phase: Float,
    val speed: Float,
    val brightness: Float,
    val depth: Float,
    val spiked: Boolean,
    val white: Boolean,
    val colorIndex: Int,
)

private data class ShootingStarTrack(
    val startX: Float,
    val startY: Float,
    val dirX: Float,
    val dirY: Float,
    val lengthFrac: Float,
    val periodSec: Float,
    val phaseOffsetSec: Float,
    val colorIndex: Int,
)

private val mamaFieldStars: List<CosmicFieldStar> = buildList {
    val rng = kotlin.random.Random(0x4D414D41)
    repeat(118) { index ->
        add(
            CosmicFieldStar(
                x = rng.nextFloat(),
                y = rng.nextFloat(),
                radiusDp = if (index < 10) 1.35f + rng.nextFloat() * 0.7f else 0.35f + rng.nextFloat() * 0.85f,
                phase = rng.nextFloat() * GALAXY_TWO_PI_F,
                speed = 0.85f + rng.nextFloat() * 1.95f,
                brightness = 0.42f + rng.nextFloat() * 0.58f,
                depth = 0.25f + rng.nextFloat() * 0.75f,
                spiked = index < 10,
                white = rng.nextFloat() < 0.68f,
                colorIndex = rng.nextInt(GalaxyArmPalette.size),
            )
        )
    }
}

private val shootingStarTracks: List<ShootingStarTrack> = listOf(
    ShootingStarTrack(0.14f, 0.16f, 0.86f, 0.51f, 0.28f, 6.4f, 0.9f, 0),
    ShootingStarTrack(0.84f, 0.22f, -0.78f, 0.62f, 0.24f, 8.7f, 4.1f, 1),
    ShootingStarTrack(0.26f, 0.72f, 0.91f, -0.41f, 0.22f, 11.3f, 7.6f, 2),
)

/**
 * Animated deep-space backdrop with breathing nebula clouds, parallax twinkling stars,
 * and periodic shooting stars. Reads clock/pan only inside draw phase (zero recompositions).
 */
@Composable
internal fun CosmicNebulaBackdrop(
    clockProvider: () -> Float,
    panProvider: () -> Offset,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    Spacer(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val minDim = min(w, h)
            if (w <= 0f || h <= 0f || minDim <= 0f) {
                onDrawBehind { drawRect(GalaxyVoid) }
            } else {
                val centralNebula = Brush.radialGradient(
                    colors = listOf(Color(0xFF1A2B55).copy(alpha = 0.88f), Color.Transparent),
                    center = Offset(w * 0.5f, h * 0.48f),
                    radius = (minDim * 0.86f).coerceAtLeast(1f),
                )

                onDrawBehind {
                    drawRect(GalaxyVoid)
                    drawRect(brush = centralNebula)

                    val t = if (reduceMotion) 0f else clockProvider()
                    val pan = panProvider()

                    // Gently drifting & breathing nebula clouds
                    val violetDriftX = sin((t * 0.24f).toDouble()).toFloat() * w * 0.055f
                    val violetDriftY = cos((t * 0.19f).toDouble()).toFloat() * h * 0.045f
                    val violetBreath = 0.92f + 0.14f * sin((t * 0.42f + 0.4f).toDouble()).toFloat()
                    val violetCenter = Offset(w * 0.22f + violetDriftX + pan.x * 0.04f, h * 0.24f + violetDriftY + pan.y * 0.04f)
                    val violetRadius = (minDim * 0.48f * violetBreath).coerceAtLeast(1f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(SignalWaveIndigo.copy(alpha = 0.34f * violetBreath.coerceIn(0.75f, 1.1f)), Color.Transparent),
                            center = violetCenter,
                            radius = violetRadius,
                        ),
                        radius = violetRadius,
                        center = violetCenter,
                    )

                    val cyanDriftX = cos((t * 0.21f + 1.2f).toDouble()).toFloat() * w * 0.06f
                    val cyanDriftY = sin((t * 0.27f + 0.7f).toDouble()).toFloat() * h * 0.05f
                    val cyanBreath = 0.92f + 0.14f * cos((t * 0.38f + 1.5f).toDouble()).toFloat()
                    val cyanCenter = Offset(w * 0.78f + cyanDriftX + pan.x * 0.05f, h * 0.74f + cyanDriftY + pan.y * 0.05f)
                    val cyanRadius = (minDim * 0.52f * cyanBreath).coerceAtLeast(1f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(SignalWaveCyan.copy(alpha = 0.26f * cyanBreath.coerceIn(0.75f, 1.1f)), Color.Transparent),
                            center = cyanCenter,
                            radius = cyanRadius,
                        ),
                        radius = cyanRadius,
                        center = cyanCenter,
                    )

                    val amberDriftX = sin((t * 0.17f + 2.5f).toDouble()).toFloat() * w * 0.045f
                    val amberDriftY = cos((t * 0.23f + 1.9f).toDouble()).toFloat() * h * 0.04f
                    val amberCenter = Offset(w * 0.74f + amberDriftX + pan.x * 0.03f, h * 0.22f + amberDriftY + pan.y * 0.03f)
                    val amberRadius = (minDim * 0.36f).coerceAtLeast(1f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(GalaxyCoreGold.copy(alpha = 0.16f), Color.Transparent),
                            center = amberCenter,
                            radius = amberRadius,
                        ),
                        radius = amberRadius,
                        center = amberCenter,
                    )

                    // Parallax twinkling deep-field stars
                    mamaFieldStars.forEach { star ->
                        val twinkle = if (reduceMotion) {
                            0.74f
                        } else {
                            0.40f + 0.60f * (0.5f + 0.5f * sin((t * star.speed + star.phase).toDouble()).toFloat())
                        }
                        val alpha = (twinkle * star.brightness).coerceIn(0.10f, 1f)
                        val px = ((star.x * w + pan.x * 0.06f * star.depth) % w + w) % w
                        val py = ((star.y * h + pan.y * 0.06f * star.depth) % h + h) % h
                        val center = Offset(px, py)
                        val radius = star.radiusDp.dp.toPx() * (0.88f + 0.24f * twinkle)
                        val tint = if (star.white) GalaxyStarWhite else galaxyArmColor(star.colorIndex)
                        if (star.spiked) {
                            val spike = radius * (4.6f + 1.5f * twinkle)
                            val spikeColor = tint.copy(alpha = alpha * 0.78f)
                            drawLine(
                                spikeColor,
                                Offset(center.x - spike, center.y),
                                Offset(center.x + spike, center.y),
                                strokeWidth = 1.05f,
                                cap = StrokeCap.Round,
                            )
                            drawLine(
                                spikeColor,
                                Offset(center.x, center.y - spike),
                                Offset(center.x, center.y + spike),
                                strokeWidth = 1.05f,
                                cap = StrokeCap.Round,
                            )
                        }
                        drawCircle(color = tint.copy(alpha = alpha), radius = radius, center = center)
                    }

                    // Periodic shooting stars / cosmic comets
                    if (!reduceMotion) {
                        val cometStroke = 1.4.dp.toPx()
                        val headRadius = 2.1.dp.toPx()
                        shootingStarTracks.forEach { track ->
                            val cyclePos = (t + track.phaseOffsetSec) % track.periodSec
                            val activeDuration = 0.95f
                            if (cyclePos in 0f..activeDuration) {
                                val u = cyclePos / activeDuration
                                val fade = sin(u * PI).toFloat().coerceIn(0f, 1f)
                                val travel = minDim * track.lengthFrac
                                val tailLen = travel * 0.36f * fade
                                val headX = track.startX * w + track.dirX * travel * u
                                val headY = track.startY * h + track.dirY * travel * u
                                val tailX = headX - track.dirX * tailLen
                                val tailY = headY - track.dirY * tailLen
                                val tint = galaxyArmColor(track.colorIndex)
                                drawLine(
                                    brush = Brush.linearGradient(
                                        colors = listOf(Color.Transparent, tint.copy(alpha = 0.55f * fade), GalaxyStarWhite.copy(alpha = 0.92f * fade)),
                                        start = Offset(tailX, tailY),
                                        end = Offset(headX, headY),
                                    ),
                                    start = Offset(tailX, tailY),
                                    end = Offset(headX, headY),
                                    strokeWidth = cometStroke,
                                    cap = StrokeCap.Round,
                                )
                                drawCircle(
                                    color = tint.copy(alpha = 0.38f * fade),
                                    radius = headRadius * 2.6f,
                                    center = Offset(headX, headY),
                                )
                                drawCircle(
                                    color = GalaxyStarWhite.copy(alpha = 0.95f * fade),
                                    radius = headRadius,
                                    center = Offset(headX, headY),
                                )
                            }
                        }
                    }
                }
            }
        }
    )
}

/**
 * Ambient animated spiral preview rendered softly behind the empty-galaxy state so the
 * Memory Galaxy visibly breathes and orbits even before the first memory is saved.
 */
@Composable
internal fun AmbientEmptyGalaxyCanvas(
    rotationProvider: () -> Float,
    clockProvider: () -> Float,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val minDim = min(w, h)
        if (w <= 0f || h <= 0f || minDim <= 0f) return@Canvas
        val core = Offset(w * 0.5f, h * 0.5f)
        val rot = rotationProvider()
        val clock = if (reduceMotion) 0f else clockProvider()
        val coreBreath = 0.92f + 0.14f * sin((clock * 1.6f).toDouble()).toFloat()

        drawGalaxyCoreAndRings(
            core = core,
            minDim = minDim,
            zoom = 0.86f,
            coreBreath = coreBreath,
            clock = clock,
            reduceMotion = reduceMotion,
        )

        // Subtle 2-arm embryonic spiral whisper
        val path = Path()
        for (arm in 0 until 2) {
            path.reset()
            val color = galaxyArmColor(arm)
            for (step in 0..32) {
                val t = step / 32.0
                val radius = 0.08 + 0.28 * t
                val theta = -PI / 2.0 + PI * arm + 3.0 * ln((radius + 0.025) / 0.1) + rot.toDouble()
                val x = core.x + (cos(theta) * radius * minDim * 0.85).toFloat()
                val y = core.y + (sin(theta) * radius * minDim * 0.85).toFloat()
                if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
                path = path,
                color = color.copy(alpha = 0.16f),
                style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
            )
            drawPath(
                path = path,
                color = color.copy(alpha = 0.34f),
                style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}

/**
 * Dual-ring harmonic radar pulse + rotating targeting reticle orbiting the selected star.
 */
@Composable
internal fun SelectedStarPulseRing(
    selectedNode: MemoryGalaxyNode?,
    zoomProvider: () -> Float,
    panProvider: () -> Offset,
    rotationProvider: () -> Float,
    clockProvider: () -> Float,
    bloomProvider: () -> Float,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    if (selectedNode == null) return
    val accent = if (selectedNode.memory.pinned) GalaxyCoreGold else galaxyArmColor(selectedNode.armIndex)
    val baseRadiusDp = 3.8f + selectedNode.degree.coerceAtMost(6) * 0.65f +
        if (selectedNode.memory.pinned) 1.7f else 0f

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val zoom = zoomProvider()
        val pan = panProvider()
        val rot = rotationProvider()
        val clock = clockProvider()
        val bloom = bloomProvider()

        val (x, y) = MemoryGalaxyEngine.projectAnimatedNode(
            node = selectedNode,
            width = w,
            height = h,
            zoom = zoom,
            panX = pan.x,
            panY = pan.y,
            rotationRad = rot,
            clockSeconds = clock,
            bloomProgress = bloom,
            animateDrift = !reduceMotion,
        )
        val center = Offset(x, y)
        val radius = baseRadiusDp.dp.toPx() * zoom.coerceIn(0.8f, 1.55f)
        val strokeWidth = 1.5.dp.toPx()

        if (reduceMotion) {
            drawCircle(
                color = accent.copy(alpha = 0.62f),
                radius = radius + 10.dp.toPx(),
                center = center,
                style = Stroke(width = strokeWidth),
            )
            return@Canvas
        }

        // Dual staggered expanding harmonic sonar rings
        val p1 = (clock * 0.62f) % 1f
        val p2 = (clock * 0.62f + 0.5f) % 1f
        listOf(p1, p2).forEach { p ->
            val eased = 1f - (1f - p) * (1f - p)
            drawCircle(
                color = accent.copy(alpha = (1f - p) * 0.80f),
                radius = radius + (24.dp.toPx() * eased),
                center = center,
                style = Stroke(width = strokeWidth * (1.25f - 0.55f * p)),
            )
        }

        // Gently counter-rotating segmented targeting arcs + satellite spark
        val reticleRadius = radius + 9.5.dp.toPx()
        val startAngleDeg = (clock * 52f) % 360f
        val arcTopLeft = Offset(center.x - reticleRadius, center.y - reticleRadius)
        val arcSize = Size(reticleRadius * 2f, reticleRadius * 2f)
        for (seg in 0 until 3) {
            drawArc(
                color = GalaxyStarWhite.copy(alpha = 0.62f),
                startAngle = startAngleDeg + seg * 120f,
                sweepAngle = 46f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = 1.25.dp.toPx(), cap = StrokeCap.Round),
            )
        }
        val satRad = (startAngleDeg * PI / 180.0)
        val satPos = Offset(
            center.x + (cos(satRad) * reticleRadius).toFloat(),
            center.y + (sin(satRad) * reticleRadius).toFloat(),
        )
        drawCircle(color = accent.copy(alpha = 0.55f), radius = 3.2.dp.toPx(), center = satPos)
        drawCircle(color = GalaxyStarWhite, radius = 1.6.dp.toPx(), center = satPos)
    }
}

internal fun DrawScope.drawGalaxyCoreAndRings(
    core: Offset,
    minDim: Float,
    zoom: Float,
    coreBreath: Float,
    clock: Float,
    reduceMotion: Boolean,
) {
    val disk = minDim * MemoryGalaxyEngine.GALAXY_DISK_FRACTION * zoom
    val coreRadius = (disk * 0.22f * coreBreath).coerceAtLeast(1f)

    // Warm breathing galactic nucleus
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                GalaxyCoreCream.copy(alpha = 0.50f),
                GalaxyCoreGold.copy(alpha = 0.32f),
                SignalWaveLavender.copy(alpha = 0.16f),
                Color.Transparent,
            ),
            center = core,
            radius = coreRadius,
        ),
        radius = coreRadius,
        center = core,
    )

    // Rotating luminous core cross-flare rays
    val flareAngle = if (reduceMotion) 0.4f else clock * 0.45f
    val flareLen = (disk * 0.085f * coreBreath).coerceAtLeast(8.dp.toPx())
    val flareStroke = 1.2.dp.toPx()
    for (ray in 0 until 2) {
        val a = flareAngle + ray * (PI / 2.0)
        val dx = (cos(a) * flareLen).toFloat()
        val dy = (sin(a) * flareLen).toFloat()
        drawLine(
            brush = Brush.linearGradient(
                colors = listOf(Color.Transparent, GalaxyCoreCream.copy(alpha = 0.52f), Color.Transparent),
                start = Offset(core.x - dx, core.y - dy),
                end = Offset(core.x + dx, core.y + dy),
            ),
            start = Offset(core.x - dx, core.y - dy),
            end = Offset(core.x + dx, core.y + dy),
            strokeWidth = flareStroke,
            cap = StrokeCap.Round,
        )
    }
    drawCircle(
        color = GalaxyCoreCream.copy(alpha = 0.80f),
        radius = (2.6f * zoom.coerceIn(0.8f, 1.4f)).dp.toPx(),
        center = core,
    )

    // Expanding neural sonar pulse radiating from the core every ~4.6 seconds
    if (!reduceMotion) {
        val waveProgress = (clock * 0.22f) % 1f
        val waveRadius = (disk * 0.06f + disk * 0.38f * waveProgress).coerceAtLeast(1f)
        val waveAlpha = sin(waveProgress * PI).toFloat() * 0.24f
        drawCircle(
            color = SignalWaveAqua.copy(alpha = waveAlpha),
            radius = waveRadius,
            center = core,
            style = Stroke(width = 1.6.dp.toPx()),
        )
    }

    // Counter-rotating dashed orbital rings + orbiting luminous satellites
    val outerRadius = disk * 0.40f
    val midRadius = disk * 0.27f
    val innerRadius = disk * 0.15f

    val outerDashPhase = if (reduceMotion) 0f else -clock * 14f
    val midDashPhase = if (reduceMotion) 0f else clock * 20f

    drawCircle(
        color = SignalWaveAqua.copy(alpha = 0.17f),
        radius = outerRadius,
        center = core,
        style = Stroke(
            width = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 14f), phase = outerDashPhase),
        ),
    )
    drawCircle(
        color = SignalWaveLavender.copy(alpha = 0.19f),
        radius = midRadius,
        center = core,
        style = Stroke(
            width = 1.1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 11f), phase = midDashPhase),
        ),
    )
    drawCircle(
        color = GalaxyCoreGold.copy(alpha = 0.18f),
        radius = innerRadius,
        center = core,
        style = Stroke(width = 0.9.dp.toPx()),
    )

    if (!reduceMotion) {
        val outerAngle = (clock * 0.34f).toDouble()
        val outerSat = Offset(
            core.x + (cos(outerAngle) * outerRadius).toFloat(),
            core.y + (sin(outerAngle) * outerRadius).toFloat(),
        )
        drawCircle(color = SignalWaveAqua.copy(alpha = 0.35f), radius = 4.dp.toPx(), center = outerSat)
        drawCircle(color = GalaxyStarWhite.copy(alpha = 0.9f), radius = 1.6.dp.toPx(), center = outerSat)

        val midAngle = (-clock * 0.52f + 2.1f).toDouble()
        val midSat = Offset(
            core.x + (cos(midAngle) * midRadius).toFloat(),
            core.y + (sin(midAngle) * midRadius).toFloat(),
        )
        drawCircle(color = SignalWaveLavender.copy(alpha = 0.38f), radius = 3.5.dp.toPx(), center = midSat)
        drawCircle(color = GalaxyStarWhite.copy(alpha = 0.88f), radius = 1.4.dp.toPx(), center = midSat)
    }
}

internal fun DrawScope.drawSpiralArms(
    arms: List<GalaxyArmGuide>,
    project: (Float, Float) -> Offset,
    zoom: Float,
    clock: Float,
    bloom: Float,
    reduceMotion: Boolean,
    scratchPath: Path,
) {
    val outerGlowWidth = (12.5f * zoom.coerceIn(0.75f, 1.8f)).dp.toPx()
    val midGlowWidth = (5.2f * zoom.coerceIn(0.75f, 1.8f)).dp.toPx()
    val coreWidth = 1.35.dp.toPx()
    val armAlphaScale = (0.35f + 0.65f * bloom).coerceIn(0f, 1f)

    arms.forEach { arm ->
        if (arm.points.size < 2) return@forEach
        scratchPath.reset()
        arm.points.forEachIndexed { index, point ->
            val projected = project(point.x, point.y)
            if (index == 0) scratchPath.moveTo(projected.x, projected.y)
            else scratchPath.lineTo(projected.x, projected.y)
        }
        val color = galaxyArmColor(arm.armIndex)
        val armPulse = if (reduceMotion) 1f else 0.86f + 0.20f * sin((clock * 1.25f + arm.armIndex * 1.4f).toDouble()).toFloat()

        drawPath(
            path = scratchPath,
            color = color.copy(alpha = 0.07f * armAlphaScale * armPulse),
            style = Stroke(width = outerGlowWidth, cap = StrokeCap.Round),
        )
        drawPath(
            path = scratchPath,
            color = color.copy(alpha = 0.16f * armAlphaScale * armPulse),
            style = Stroke(width = midGlowWidth, cap = StrokeCap.Round),
        )
        drawPath(
            path = scratchPath,
            color = color.copy(alpha = 0.38f * armAlphaScale * armPulse),
            style = Stroke(width = coreWidth, cap = StrokeCap.Round),
        )

        // Flowing outward energy wave crests gliding along each spiral arm
        if (!reduceMotion && arm.points.size >= 8) {
            val lastIdx = arm.points.lastIndex
            for (crest in 0 until 2) {
                val flowT = ((clock * 0.24f + arm.armIndex * 0.23f + crest * 0.5f) % 1f)
                val exactIndex = flowT * lastIdx
                val i0 = exactIndex.toInt().coerceIn(0, lastIdx - 1)
                val frac = exactIndex - i0
                val pA = arm.points[i0]
                val pB = arm.points[i0 + 1]
                val wavePos = project(
                    pA.x + (pB.x - pA.x) * frac,
                    pA.y + (pB.y - pA.y) * frac,
                )
                val fade = sin(flowT * PI).toFloat() * armAlphaScale
                val surgeRadius = (5.5f * zoom.coerceIn(0.75f, 1.5f)).dp.toPx()
                drawCircle(
                    color = color.copy(alpha = 0.24f * fade),
                    radius = surgeRadius * 2.1f,
                    center = wavePos,
                )
                drawCircle(
                    color = GalaxyStarWhite.copy(alpha = 0.72f * fade),
                    radius = surgeRadius * 0.45f,
                    center = wavePos,
                )
            }
        }
    }
}

internal fun DrawScope.drawDustMotes(
    motes: List<GalaxyDustMote>,
    project: (Float, Float) -> Offset,
    width: Float,
    height: Float,
    zoom: Float,
    clock: Float,
    bloom: Float,
    reduceMotion: Boolean,
) {
    val scale = zoom.coerceIn(0.7f, 1.5f)
    motes.forEachIndexed { idx, mote ->
        val nx = 0.5f + (mote.normalizedX - 0.5f) * bloom
        val ny = 0.5f + (mote.normalizedY - 0.5f) * bloom
        val pos = project(nx, ny)
        if (pos.x in -12f..(width + 12f) && pos.y in -12f..(height + 12f)) {
            val shimmer = if (reduceMotion) {
                1f
            } else {
                0.62f + 0.38f * sin((clock * 1.9f + idx * 0.67f).toDouble()).toFloat()
            }
            drawCircle(
                color = galaxyArmColor(mote.armIndex).copy(alpha = (mote.alpha * shimmer * bloom).coerceIn(0f, 1f)),
                radius = mote.radiusDp.dp.toPx() * scale * (0.85f + 0.25f * shimmer),
                center = pos,
            )
        }
    }
}

internal fun DrawScope.drawConstellationEdges(
    edges: List<MemoryGalaxyEdge>,
    projected: Map<String, Offset>,
    nodeById: Map<String, MemoryGalaxyNode>,
    selectedNodeId: String?,
    core: Offset,
    clock: Float,
    bloom: Float,
    reduceMotion: Boolean,
    scratchPath: Path,
) {
    val edgeBloom = ((bloom - 0.25f) / 0.75f).coerceIn(0f, 1f)
    if (edgeBloom <= 0f) return

    edges.forEachIndexed { index, edge ->
        val p1 = projected[edge.fromId] ?: return@forEachIndexed
        val p2 = projected[edge.toId] ?: return@forEachIndexed
        val isHighlighted = selectedNodeId != null &&
            (edge.fromId == selectedNodeId || edge.toId == selectedNodeId)
        val baseAlpha = when {
            isHighlighted -> 0.94f
            selectedNodeId != null -> 0.08f
            else -> 0.44f
        } * edgeBloom
        val accent = if (isHighlighted) {
            GalaxyCoreGold
        } else {
            galaxyArmColor(nodeById[edge.fromId]?.armIndex ?: 0)
        }
        val strokePx = ((1.05f + edge.weight.coerceAtMost(3) * 0.55f) *
            (if (isHighlighted) 1.6f else 1f)).dp.toPx()
        val midX = (p1.x + p2.x) / 2f
        val midY = (p1.y + p2.y) / 2f
        val controlX = midX + (core.x - midX) * 0.22f
        val controlY = midY + (core.y - midY) * 0.22f

        scratchPath.reset()
        scratchPath.moveTo(p1.x, p1.y)
        scratchPath.quadraticTo(controlX, controlY, p2.x, p2.y)

        drawPath(
            path = scratchPath,
            color = accent.copy(alpha = baseAlpha * 0.28f),
            style = Stroke(width = strokePx * 3.5f, cap = StrokeCap.Round),
        )
        drawPath(
            path = scratchPath,
            color = accent.copy(alpha = baseAlpha),
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )

        // Flowing synaptic starlight energy pulses traveling along the constellation arc
        if (!reduceMotion && (isHighlighted || selectedNodeId == null)) {
            val seed = ((edge.fromId.hashCode() xor (edge.toId.hashCode() * 31) xor index) and 0x7FFFFFFF) % 1000
            val phase = seed / 1000f
            val speed = if (isHighlighted) 0.54f else 0.26f + (edge.weight.coerceAtMost(3) * 0.04f)
            val pulseCount = if (isHighlighted) 2 else 1

            for (pIdx in 0 until pulseCount) {
                val rawT = (clock * speed + phase + pIdx * 0.5f) % 1f
                // Alternate direction for second pulse on highlighted arcs so energy flows bi-directionally
                val t = if (pIdx == 1) 1f - rawT else rawT
                val trailT = if (pIdx == 1) (t + 0.07f).coerceAtMost(1f) else (t - 0.07f).coerceAtLeast(0f)

                val (px, py) = MemoryGalaxyEngine.quadraticBezierPoint(
                    p1.x, p1.y, controlX, controlY, p2.x, p2.y, t,
                )
                val (tx, ty) = MemoryGalaxyEngine.quadraticBezierPoint(
                    p1.x, p1.y, controlX, controlY, p2.x, p2.y, trailT,
                )
                val endFade = sin(t * PI).toFloat().coerceIn(0f, 1f) * edgeBloom
                val pulsePos = Offset(px, py)
                val trailPos = Offset(tx, ty)
                val orbRadius = (if (isHighlighted) 2.9f else 1.85f).dp.toPx()

                drawLine(
                    brush = Brush.linearGradient(
                        colors = listOf(Color.Transparent, accent.copy(alpha = 0.85f * endFade)),
                        start = trailPos,
                        end = pulsePos,
                    ),
                    start = trailPos,
                    end = pulsePos,
                    strokeWidth = orbRadius * 1.15f,
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = accent.copy(alpha = 0.42f * endFade),
                    radius = orbRadius * 2.4f,
                    center = pulsePos,
                )
                drawCircle(
                    color = GalaxyStarWhite.copy(alpha = 0.95f * endFade),
                    radius = orbRadius * 0.72f,
                    center = pulsePos,
                )
            }
        }
    }
}

internal fun DrawScope.drawMemoryStar(
    center: Offset,
    radius: Float,
    accent: Color,
    alpha: Float,
    spiked: Boolean,
    flareAngleRad: Float,
    haloBreath: Float,
) {
    val clampedAlpha = alpha.coerceIn(0f, 1f)
    drawCircle(
        color = accent.copy(alpha = 0.11f * clampedAlpha),
        radius = radius * 4.0f * haloBreath,
        center = center,
    )
    drawCircle(
        color = accent.copy(alpha = 0.24f * clampedAlpha),
        radius = radius * 2.5f * haloBreath,
        center = center,
    )
    drawCircle(
        color = accent.copy(alpha = 0.44f * clampedAlpha),
        radius = radius * 1.6f,
        center = center,
    )
    if (spiked) {
        val spike = radius * (3.5f + 0.65f * haloBreath)
        val spikeColor = GalaxyStarWhite.copy(alpha = 0.88f * clampedAlpha)
        val stroke = 1.15.dp.toPx()
        // Primary rotating 4-point diffraction spikes
        for (axis in 0 until 2) {
            val angle = flareAngleRad.toDouble() + axis * (PI / 2.0)
            val dx = (cos(angle) * spike).toFloat()
            val dy = (sin(angle) * spike).toFloat()
            drawLine(
                spikeColor,
                Offset(center.x - dx, center.y - dy),
                Offset(center.x + dx, center.y + dy),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
        // Subtle diagonal 45° secondary glint rays
        val diagSpike = spike * 0.56f
        val diagColor = accent.copy(alpha = 0.68f * clampedAlpha)
        for (axis in 0 until 2) {
            val angle = flareAngleRad.toDouble() + PI / 4.0 + axis * (PI / 2.0)
            val dx = (cos(angle) * diagSpike).toFloat()
            val dy = (sin(angle) * diagSpike).toFloat()
            drawLine(
                diagColor,
                Offset(center.x - dx, center.y - dy),
                Offset(center.x + dx, center.y + dy),
                strokeWidth = stroke * 0.78f,
                cap = StrokeCap.Round,
            )
        }
    }
    drawCircle(color = accent.copy(alpha = 0.97f * clampedAlpha), radius = radius, center = center)
    drawCircle(color = GalaxyStarWhite.copy(alpha = 0.96f * clampedAlpha), radius = radius * 0.44f, center = center)
}
