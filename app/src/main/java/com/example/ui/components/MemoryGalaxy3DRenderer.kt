package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.SignalWaveAqua
import com.example.ui.theme.SignalWaveCyan
import com.example.ui.theme.SignalWaveIndigo
import com.example.ui.theme.SignalWaveLavender
import com.example.ui.visualization.MemoryGalaxyData
import com.example.ui.visualization.MemoryGalaxyEdge
import com.example.ui.visualization.MemoryGalaxyEngine
import com.example.ui.visualization.MemoryGalaxyNode
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

private const val MAX_3D_IDLE_EDGES = 135
private const val MAX_3D_DIMMED_EDGES = 60

private data class SphereStar3D(
    val x: Float,
    val y: Float,
    val z: Float,
    val radiusDp: Float,
    val phase: Float,
    val speed: Float,
    val brightness: Float,
    val colorIndex: Int,
    val white: Boolean,
)

private val cosmicSphereStars3D: List<SphereStar3D> = buildList {
    val rng = kotlin.random.Random(0x3D4D414D)
    repeat(135) {
        val radius = 1.95f + rng.nextFloat() * 1.15f
        val theta = rng.nextDouble() * 2.0 * PI
        val phi = acos(2.0 * rng.nextDouble() - 1.0)
        val x = (radius * sin(phi) * cos(theta)).toFloat()
        val y = (radius * cos(phi)).toFloat()
        val z = (radius * sin(phi) * sin(theta)).toFloat()
        add(
            SphereStar3D(
                x = x,
                y = y,
                z = z,
                radiusDp = 0.55f + rng.nextFloat() * 1.25f,
                phase = rng.nextFloat() * GALAXY_TWO_PI_F,
                speed = 0.9f + rng.nextFloat() * 1.8f,
                brightness = 0.35f + rng.nextFloat() * 0.65f,
                colorIndex = rng.nextInt(GalaxyArmPalette.size),
                white = rng.nextFloat() < 0.70f,
            )
        )
    }
}

private data class ProjectedNode3DRecord(
    val node: MemoryGalaxyNode,
    val localX: Float,
    val localY: Float,
    val localZ: Float,
    val projected: MemoryGalaxyEngine.Projected3DPoint,
    val planeShadow: MemoryGalaxyEngine.Projected3DPoint,
)

/**
 * Pure native 60fps Jetpack Compose Canvas 3D Perspective Galaxy Renderer.
 *
 * Features:
 * - True 3D spherical camera (360° yaw orbit + pitch tilt from edge-on 7° to top-down 85° + zoom)
 * - Depth-sorted painter's algorithm rendering so foreground stars cleanly overlap far stars
 * - 3D spherical parallax starfield, tilted galactic observatory grid, and 3-axis gimbal core
 * - Vertical holographic elevation stems tethering floating stars to the galactic plane
 * - Arched 3D quadratic Bezier constellation bridges with streaming synaptic energy packets
 * - Zero network calls, zero WebView overhead, 100% offline, pixel-accurate 3D tap hit-testing
 */
@Composable
internal fun Galaxy3DCanvas(
    galaxyData: MemoryGalaxyData,
    selectedNodeId: String?,
    yawProvider: () -> Float,
    pitchProvider: () -> Float,
    zoomProvider: () -> Float,
    clockProvider: () -> Float,
    bloomProvider: () -> Float,
    reduceMotion: Boolean,
    onOrbitGesture: (yawDeltaRad: Float, pitchDeltaRad: Float, zoomDelta: Float) -> Unit,
    onSelectNode: (String?) -> Unit,
    onDoubleTapNode: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()

    val labelStyle = remember {
        TextStyle(
            color = GalaxyStarWhite,
            fontSize = 11.sp,
        )
    }
    val labelLayouts = remember(galaxyData.nodes, textMeasurer, labelStyle) {
        galaxyData.nodes.associate { node ->
            val rawTitle = node.memory.title.ifBlank { "Untitled" }
            val truncated = if (rawTitle.length > 16) rawTitle.take(15) + "…" else rawTitle
            node.memory.id to textMeasurer.measure(
                text = truncated,
                style = labelStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    val nodeById = remember(galaxyData.nodes) {
        galaxyData.nodes.associateBy { it.memory.id }
    }
    val selectedNeighbors = remember(galaxyData.edges, selectedNodeId) {
        if (selectedNodeId != null) {
            buildSet {
                add(selectedNodeId)
                galaxyData.edges.forEach { edge ->
                    if (edge.fromId == selectedNodeId) add(edge.toId)
                    if (edge.toId == selectedNodeId) add(edge.fromId)
                }
            }
        } else {
            emptySet()
        }
    }
    val edgesToDraw = remember(galaxyData.edges, selectedNodeId, nodeById) {
        if (selectedNodeId != null) {
            val highlighted = ArrayList<MemoryGalaxyEdge>()
            val background = ArrayList<MemoryGalaxyEdge>()
            galaxyData.edges.forEach { edge ->
                if (edge.fromId == selectedNodeId || edge.toId == selectedNodeId) {
                    highlighted.add(edge)
                } else if (background.size < MAX_3D_DIMMED_EDGES) {
                    background.add(edge)
                }
            }
            background + highlighted
        } else if (galaxyData.edges.size <= MAX_3D_IDLE_EDGES) {
            galaxyData.edges
        } else {
            galaxyData.edges
                .sortedWith(
                    compareByDescending<MemoryGalaxyEdge> { it.weight }
                        .thenByDescending {
                            (if (nodeById[it.fromId]?.memory?.pinned == true) 1 else 0) +
                                (if (nodeById[it.toId]?.memory?.pinned == true) 1 else 0)
                        }
                        .thenBy { it.fromId }
                        .thenBy { it.toId }
                )
                .take(MAX_3D_IDLE_EDGES)
        }
    }

    val scratchPath = remember { Path() }
    val baseHitRadiusPx = with(density) { 30.dp.toPx() }
    val latestNodes = rememberUpdatedState(galaxyData.nodes)
    val latestYaw = rememberUpdatedState(yawProvider)
    val latestPitch = rememberUpdatedState(pitchProvider)
    val latestZoom = rememberUpdatedState(zoomProvider)
    val latestClock = rememberUpdatedState(clockProvider)
    val latestBloom = rememberUpdatedState(bloomProvider)
    val latestReduceMotion = rememberUpdatedState(reduceMotion)
    val latestOnOrbit = rememberUpdatedState(onOrbitGesture)
    val latestOnSelect = rememberUpdatedState(onSelectNode)
    val latestOnDoubleTap = rememberUpdatedState(onDoubleTapNode)

    fun hitTest3DNode(tapOffset: Offset, width: Float, height: Float): String? {
        val yaw = latestYaw.value()
        val pitch = latestPitch.value()
        val zoom = latestZoom.value()
        val clock = latestClock.value()
        val bloom = latestBloom.value()
        val animateDrift = !latestReduceMotion.value

        var bestId: String? = null
        var bestDepth = Float.POSITIVE_INFINITY
        var bestDist = Float.POSITIVE_INFINITY

        latestNodes.value.forEach { node ->
            val (lx, ly, lz) = MemoryGalaxyEngine.nodeLocal3D(
                node = node,
                clockSeconds = clock,
                bloomProgress = bloom,
                animateDrift = animateDrift,
            )
            val p = MemoryGalaxyEngine.project3DPoint(
                x = lx, y = ly, z = lz,
                width = width, height = height,
                yawRad = yaw, pitchRad = pitch, zoom = zoom,
            )
            if (!p.visible) return@forEach
            val hitRadius = baseHitRadiusPx * p.scale.coerceIn(0.75f, 1.55f)
            val dist = hypot(tapOffset.x - p.screenX, tapOffset.y - p.screenY)
            if (dist <= hitRadius) {
                // Prefer front-most star when overlapping, otherwise closest to tap
                if (bestId == null || p.depth < bestDepth - 0.18f || (kotlin.math.abs(p.depth - bestDepth) <= 0.18f && dist < bestDist)) {
                    bestId = node.memory.id
                    bestDepth = p.depth
                    bestDist = dist
                }
            }
        }
        return bestId
    }

    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val yawDelta = -pan.x * 0.0068f
                    val pitchDelta = pan.y * 0.0056f
                    latestOnOrbit.value(yawDelta, pitchDelta, zoom)
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { tap ->
                        val hit = hitTest3DNode(tap, size.width.toFloat(), size.height.toFloat())
                        latestOnSelect.value(hit)
                    },
                    onDoubleTap = { tap ->
                        val hit = hitTest3DNode(tap, size.width.toFloat(), size.height.toFloat())
                        latestOnDoubleTap.value(hit)
                    },
                )
            }
    ) {
        val w = size.width
        val h = size.height
        val minDim = min(w, h)
        if (w <= 0f || h <= 0f || minDim <= 0f) return@Canvas

        val yaw = yawProvider()
        val pitch = pitchProvider()
        val zoom = zoomProvider()
        val clock = clockProvider()
        val bloom = bloomProvider()
        val animate = !reduceMotion

        val project3D: (Float, Float, Float) -> MemoryGalaxyEngine.Projected3DPoint = { x, y, z ->
            MemoryGalaxyEngine.project3DPoint(
                x = x, y = y, z = z,
                width = w, height = h,
                yawRad = yaw, pitchRad = pitch, zoom = zoom,
            )
        }

        // 1. Deep-space cosmic nebula backdrop (gently responds to camera yaw/pitch)
        draw3DCosmicBackdrop(w, h, minDim, yaw, pitch, clock, animate)

        // 2. 3D spherical parallax background starfield
        draw3DSphericalStarfield(w, h, yaw, pitch, clock, animate)

        // 3. Tilted 3D galactic observatory grid, concentric rings & sonar wave on y = 0
        draw3DObservatoryPlane(project3D, clock, bloom, animate, scratchPath)

        // 4. 3D Spiral Arm luminous ribbons & outward energy surges
        draw3DSpiralArms(galaxyData, project3D, clock, bloom, animate, scratchPath)

        // 5. 3D volumetric spiral dust motes
        draw3DDustCloud(galaxyData, project3D, w, h, clock, bloom, animate)

        // 6. Sculpted 3D Galactic Core Astrolabe (back gimbal arcs -> glowing core -> front gimbal arcs)
        val coreCenter = project3D(0f, 0.06f, 0f)
        draw3DCoreAstrolabe(project3D, coreCenter, minDim, zoom, clock, animate)

        // 7. Project all memory nodes into 3D records
        val records = ArrayList<ProjectedNode3DRecord>(galaxyData.nodes.size)
        val recordById = HashMap<String, ProjectedNode3DRecord>(galaxyData.nodes.size)
        galaxyData.nodes.forEach { node ->
            val (lx, ly, lz) = MemoryGalaxyEngine.nodeLocal3D(
                node = node,
                clockSeconds = clock,
                bloomProgress = bloom,
                animateDrift = animate,
            )
            val proj = project3D(lx, ly, lz)
            val planeProj = project3D(lx, 0f, lz)
            if (proj.visible) {
                val rec = ProjectedNode3DRecord(node, lx, ly, lz, proj, planeProj)
                records.add(rec)
                recordById[node.memory.id] = rec
            }
        }

        // 8. 3D Arched Constellation Bridges + streaming synaptic energy orbs
        draw3DConstellationArcs(
            edges = edgesToDraw,
            recordById = recordById,
            selectedNodeId = selectedNodeId,
            project3D = project3D,
            clock = clock,
            bloom = bloom,
            animate = animate,
            scratchPath = scratchPath,
        )

        // 9. Painter's algorithm sort: draw farthest stars first, closest foreground stars last
        records.sortByDescending { it.projected.depth }

        val labelPadH = 4.dp.toPx()
        val labelPadV = 1.5.dp.toPx()
        val labelCorner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
        val labelGap = 4.dp.toPx()
        val labelBloomAlpha = ((bloom - 0.30f) / 0.70f).coerceIn(0f, 1f)

        records.forEach { rec ->
            val node = rec.node
            val pos = Offset(rec.projected.screenX, rec.projected.screenY)
            val shadowPos = Offset(rec.planeShadow.screenX, rec.planeShadow.screenY)
            val isSelected = node.memory.id == selectedNodeId
            val isDimmed = selectedNodeId != null && node.memory.id !in selectedNeighbors
            val accent = if (node.memory.pinned) GalaxyCoreGold else galaxyArmColor(node.armIndex)

            // Atmospheric depth-of-field factor (closer = sharper & brighter, far side = softer)
            val depthFactor = ((3.85f - rec.projected.depth) / 2.25f).coerceIn(0.42f, 1.15f)
            val shimmer = if (!animate) {
                1f
            } else {
                0.84f + 0.16f * sin(clock * 2.2 + node.twinklePhase * GALAXY_TWO_PI_F).toFloat()
            }
            val haloBreath = if (!animate) {
                1f
            } else {
                0.90f + 0.22f * sin(clock * 1.45 + node.twinklePhase * GALAXY_TWO_PI_F).toFloat()
            }
            val alpha = (if (isDimmed) 0.24f else 1f) * shimmer * depthFactor.coerceAtMost(1f) * bloom.coerceIn(0.2f, 1f)

            // Vertical holographic elevation tether stem down to the galactic plane (y = 0)
            if (rec.planeShadow.visible && bloom > 0.2f) {
                val stemAlpha = (if (isSelected) 0.72f else if (isDimmed) 0.06f else 0.26f) * depthFactor.coerceAtMost(1f) * bloom
                drawLine(
                    brush = Brush.linearGradient(
                        colors = listOf(accent.copy(alpha = stemAlpha), accent.copy(alpha = stemAlpha * 0.25f)),
                        start = pos,
                        end = shadowPos,
                    ),
                    start = pos,
                    end = shadowPos,
                    strokeWidth = (if (isSelected) 1.35f else 0.85f).dp.toPx(),
                    cap = StrokeCap.Round,
                )
                // Glowing anchor dot on the galactic plane directly beneath the floating star
                val anchorR = (2.1f * rec.planeShadow.scale.coerceIn(0.55f, 1.35f)).dp.toPx()
                drawCircle(
                    color = accent.copy(alpha = stemAlpha * 0.85f),
                    radius = anchorR,
                    center = shadowPos,
                )
            }

            // Star core + diffraction flares scaled by 3D perspective
            val baseRadiusDp = 3.9f + node.degree.coerceAtMost(6) * 0.65f + if (node.memory.pinned) 1.8f else 0f
            val radiusPx = baseRadiusDp.dp.toPx() * rec.projected.scale.coerceIn(0.55f, 1.85f) * (0.65f + 0.35f * bloom)
            val flareAngle = if (!animate) 0f else clock * (if (isSelected) 0.9f else 0.38f) + node.twinklePhase * GALAXY_TWO_PI_F

            drawMemoryStar(
                center = pos,
                radius = radiusPx,
                accent = accent,
                alpha = alpha,
                spiked = node.memory.pinned || isSelected,
                flareAngleRad = flareAngle,
                haloBreath = haloBreath,
            )

            // 3D tilted orbital targeting halo around the selected star
            if (isSelected) {
                draw3DSelectedHalo(
                    localX = rec.localX,
                    localY = rec.localY,
                    localZ = rec.localZ,
                    accent = accent,
                    project3D = project3D,
                    clock = clock,
                    animate = animate,
                )
            }

            // Crisp depth-aware title label pill
            val layout = labelLayouts[node.memory.id]
            if (!isDimmed && layout != null && labelBloomAlpha > 0.05f && (isSelected || depthFactor > 0.56f)) {
                val labelAlpha = (alpha * labelBloomAlpha).coerceIn(0f, 1f)
                val labelX = pos.x - layout.size.width / 2f
                val labelY = pos.y + radiusPx + labelGap
                if (labelX < w && labelX + layout.size.width > 0f && labelY < h && labelY + layout.size.height > 0f) {
                    drawRoundRect(
                        color = GalaxyVoid.copy(alpha = 0.74f * labelAlpha),
                        topLeft = Offset(labelX - labelPadH, labelY - labelPadV),
                        size = Size(
                            layout.size.width + labelPadH * 2f,
                            layout.size.height + labelPadV * 2f,
                        ),
                        cornerRadius = labelCorner,
                    )
                    drawText(
                        textLayoutResult = layout,
                        color = (if (isSelected) accent else GalaxyStarWhite).copy(alpha = labelAlpha),
                        topLeft = Offset(labelX, labelY),
                    )
                }
            }
        }
    }
}

private fun DrawScope.draw3DCosmicBackdrop(
    w: Float,
    h: Float,
    minDim: Float,
    yaw: Float,
    pitch: Float,
    clock: Float,
    animate: Boolean,
) {
    drawRect(GalaxyVoid)
    val t = if (animate) clock else 0f
    val shiftX = sin(yaw.toDouble()).toFloat() * w * 0.09f
    val shiftY = (pitch - 0.58f) * h * 0.14f

    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color(0xFF1A2B55).copy(alpha = 0.85f), Color.Transparent),
            center = Offset(w * 0.5f + shiftX * 0.35f, h * 0.50f + shiftY * 0.35f),
            radius = (minDim * 0.88f).coerceAtLeast(1f),
        ),
        radius = (minDim * 0.88f).coerceAtLeast(1f),
        center = Offset(w * 0.5f + shiftX * 0.35f, h * 0.50f + shiftY * 0.35f),
    )

    val vCenter = Offset(w * 0.24f - shiftX * 0.65f, h * 0.26f + shiftY * 0.5f + sin(t * 0.25).toFloat() * 14f)
    val vRadius = (minDim * 0.50f).coerceAtLeast(1f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(SignalWaveIndigo.copy(alpha = 0.34f), Color.Transparent),
            center = vCenter,
            radius = vRadius,
        ),
        radius = vRadius,
        center = vCenter,
    )

    val cCenter = Offset(w * 0.78f + shiftX * 0.55f, h * 0.72f - shiftY * 0.45f + cos(t * 0.22).toFloat() * 14f)
    val cRadius = (minDim * 0.52f).coerceAtLeast(1f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(SignalWaveCyan.copy(alpha = 0.24f), Color.Transparent),
            center = cCenter,
            radius = cRadius,
        ),
        radius = cRadius,
        center = cCenter,
    )
}

private fun DrawScope.draw3DSphericalStarfield(
    w: Float,
    h: Float,
    yaw: Float,
    pitch: Float,
    clock: Float,
    animate: Boolean,
) {
    val bgYaw = yaw * 0.38f + (if (animate) clock * 0.015f else 0f)
    val bgPitch = pitch * 0.45f
    val cy = cos(bgYaw.toDouble()).toFloat()
    val sy = sin(bgYaw.toDouble()).toFloat()
    val cp = cos(bgPitch.toDouble()).toFloat()
    val sp = sin(bgPitch.toDouble()).toFloat()
    val fov = min(w, h) * 0.88f

    cosmicSphereStars3D.forEach { star ->
        val rx = star.x * cy - star.z * sy
        val rz1 = star.x * sy + star.z * cy
        val ry = star.y * cp - rz1 * sp
        val rz = star.y * sp + rz1 * cp + 3.4f
        if (rz <= 0.4f) return@forEach
        val sx = w * 0.5f + (rx / rz) * fov
        val syPx = h * 0.5f - (ry / rz) * fov
        if (sx !in -8f..(w + 8f) || syPx !in -8f..(h + 8f)) return@forEach

        val twinkle = if (!animate) {
            0.75f
        } else {
            0.42f + 0.58f * (0.5f + 0.5f * sin(clock * star.speed + star.phase))
        }
        val depthAlpha = ((5.2f - rz) / 3.4f).coerceIn(0.18f, 1f)
        val alpha = (twinkle * star.brightness * depthAlpha).coerceIn(0.08f, 0.96f)
        val tint = if (star.white) GalaxyStarWhite else galaxyArmColor(star.colorIndex)
        drawCircle(
            color = tint.copy(alpha = alpha),
            radius = star.radiusDp.dp.toPx() * (2.6f / rz).coerceIn(0.5f, 1.4f),
            center = Offset(sx, syPx),
        )
    }
}

private fun DrawScope.draw3DObservatoryPlane(
    project3D: (Float, Float, Float) -> MemoryGalaxyEngine.Projected3DPoint,
    clock: Float,
    bloom: Float,
    animate: Boolean,
    scratchPath: Path,
) {
    val rings = listOf(
        Triple(0.28f, GalaxyCoreGold, 0.24f),
        Triple(0.54f, SignalWaveLavender, 0.22f),
        Triple(0.80f, SignalWaveAqua, 0.20f),
        Triple(1.02f, SignalWaveCyan, 0.14f),
    )
    val segments = 56
    val planeAlpha = (0.35f + 0.65f * bloom).coerceIn(0f, 1f)

    // Subtle radial observatory meridian spokes
    for (spoke in 0 until 8) {
        val a = spoke * (PI / 4.0)
        val inner = project3D((cos(a) * 0.24).toFloat(), 0f, (sin(a) * 0.24).toFloat())
        val outer = project3D((cos(a) * 1.02).toFloat(), 0f, (sin(a) * 1.02).toFloat())
        if (inner.visible && outer.visible) {
            drawLine(
                color = SignalWaveAqua.copy(alpha = 0.08f * planeAlpha),
                start = Offset(inner.screenX, inner.screenY),
                end = Offset(outer.screenX, outer.screenY),
                strokeWidth = 0.8.dp.toPx(),
            )
        }
    }

    // Perspective 3D concentric rings on y = 0
    rings.forEachIndexed { ringIdx, (radius, color, alpha) ->
        scratchPath.reset()
        var started = false
        for (i in 0..segments) {
            val angle = (i.toDouble() / segments) * 2.0 * PI
            val p = project3D((cos(angle) * radius).toFloat(), 0f, (sin(angle) * radius).toFloat())
            if (p.visible) {
                if (!started) {
                    scratchPath.moveTo(p.screenX, p.screenY)
                    started = true
                } else {
                    scratchPath.lineTo(p.screenX, p.screenY)
                }
            }
        }
        drawPath(
            path = scratchPath,
            color = color.copy(alpha = alpha * planeAlpha),
            style = Stroke(width = (if (ringIdx == 0) 1.2f else 0.95f).dp.toPx()),
        )

        // Orbiting glowing beacon satellite gliding along the 3D ring
        if (animate && (ringIdx == 1 || ringIdx == 2)) {
            val speed = if (ringIdx == 1) 0.55 else -0.34
            val satAngle = clock * speed + ringIdx * 2.1
            val sat = project3D((cos(satAngle) * radius).toFloat(), 0f, (sin(satAngle) * radius).toFloat())
            if (sat.visible) {
                val satR = (2.8f * sat.scale.coerceIn(0.6f, 1.4f)).dp.toPx()
                drawCircle(color = color.copy(alpha = 0.40f), radius = satR * 2.2f, center = Offset(sat.screenX, sat.screenY))
                drawCircle(color = GalaxyStarWhite.copy(alpha = 0.92f), radius = satR * 0.65f, center = Offset(sat.screenX, sat.screenY))
            }
        }
    }

    // Expanding 3D sonar pulse wave along the galactic plane
    if (animate) {
        val waveT = (clock * 0.22f) % 1f
        val waveRadius = 0.14f + 0.92f * waveT
        val waveAlpha = sin(waveT * PI).toFloat() * 0.28f * planeAlpha
        scratchPath.reset()
        var started = false
        for (i in 0..48) {
            val a = (i.toDouble() / 48.0) * 2.0 * PI
            val p = project3D((cos(a) * waveRadius).toFloat(), 0f, (sin(a) * waveRadius).toFloat())
            if (p.visible) {
                if (!started) {
                    scratchPath.moveTo(p.screenX, p.screenY)
                    started = true
                } else {
                    scratchPath.lineTo(p.screenX, p.screenY)
                }
            }
        }
        drawPath(
            path = scratchPath,
            color = SignalWaveAqua.copy(alpha = waveAlpha),
            style = Stroke(width = 1.6.dp.toPx()),
        )
    }
}

private fun DrawScope.draw3DCoreAstrolabe(
    project3D: (Float, Float, Float) -> MemoryGalaxyEngine.Projected3DPoint,
    coreCenter: MemoryGalaxyEngine.Projected3DPoint,
    minDim: Float,
    zoom: Float,
    clock: Float,
    animate: Boolean,
) {
    if (!coreCenter.visible) return
    val center = Offset(coreCenter.screenX, coreCenter.screenY)
    val t = if (animate) clock else 0f

    // Helper to draw back-half or front-half of a tilted 3D gimbal ring around (0, 0.06, 0)
    fun drawGimbalRing(
        radius: Float,
        tiltX: Double,
        tiltZ: Double,
        spinY: Double,
        color: Color,
        strokeDp: Float,
        frontPass: Boolean,
    ) {
        val steps = 40
        val cx = cos(tiltX); val sx = sin(tiltX)
        val cz = cos(tiltZ); val sz = sin(tiltZ)
        val cy = cos(spinY); val sy = sin(spinY)
        val strokePx = strokeDp.dp.toPx()

        var prev: MemoryGalaxyEngine.Projected3DPoint? = null
        for (i in 0..steps) {
            val a = (i.toDouble() / steps) * 2.0 * PI
            var x = cos(a) * radius
            var y = 0.0
            var z = sin(a) * radius

            // Rotate around X (tiltX)
            val y1 = y * cx - z * sx
            val z1 = y * sx + z * cx
            y = y1; z = z1
            // Rotate around Z (tiltZ)
            val x2 = x * cz - y * sz
            val y2 = x * sz + y * cz
            x = x2; y = y2
            // Spin around Y
            val x3 = x * cy - z * sy
            val z3 = x * sy + z * cy

            val p = project3D(x.toFloat(), (y + 0.06).toFloat(), z3.toFloat())
            val prevPt = prev
            if (prevPt != null && prevPt.visible && p.visible) {
                val avgDepth = (prevPt.depth + p.depth) * 0.5f
                val isFront = avgDepth <= coreCenter.depth
                if (isFront == frontPass) {
                    drawLine(
                        color = color.copy(alpha = if (frontPass) 0.72f else 0.28f),
                        start = Offset(prevPt.screenX, prevPt.screenY),
                        end = Offset(p.screenX, p.screenY),
                        strokeWidth = strokePx * (if (frontPass) 1.15f else 0.85f),
                        cap = StrokeCap.Round,
                    )
                }
            }
            prev = p
        }
    }

    // Pass 1: Back halves of 3 counter-rotating 3D gimbal rings
    drawGimbalRing(0.22f, 0.85 + sin(t * 0.5) * 0.25, 0.35, t * 0.6, SignalWaveAqua, 1.25f, frontPass = false)
    drawGimbalRing(0.17f, -0.72, 0.55 + t * 0.55, -t * 0.8, GalaxyCoreGold, 1.35f, frontPass = false)
    drawGimbalRing(0.12f, 1.15, -0.45, t * 1.15, SignalWaveLavender, 1.05f, frontPass = false)

    // Pass 2: Breathing sculpted golden galactic core nucleus + rotating cross-flare
    val breath = if (!animate) 1f else 0.90f + 0.16f * sin(t * 1.75).toFloat()
    val coreGlowR = (minDim * 0.13f * coreCenter.scale.coerceIn(0.6f, 1.6f) * breath).coerceAtLeast(10f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                GalaxyCoreCream.copy(alpha = 0.78f),
                GalaxyCoreGold.copy(alpha = 0.42f),
                SignalWaveLavender.copy(alpha = 0.16f),
                Color.Transparent,
            ),
            center = center,
            radius = coreGlowR,
        ),
        radius = coreGlowR,
        center = center,
    )

    val flareLen = coreGlowR * 0.55f
    val flareAngle = t * 0.55
    for (axis in 0 until 2) {
        val a = flareAngle + axis * (PI / 2.0)
        val dx = (cos(a) * flareLen).toFloat()
        val dy = (sin(a) * flareLen).toFloat()
        drawLine(
            brush = Brush.linearGradient(
                colors = listOf(Color.Transparent, GalaxyCoreCream.copy(alpha = 0.82f), Color.Transparent),
                start = Offset(center.x - dx, center.y - dy),
                end = Offset(center.x + dx, center.y + dy),
            ),
            start = Offset(center.x - dx, center.y - dy),
            end = Offset(center.x + dx, center.y + dy),
            strokeWidth = 1.4.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
    val nucleusR = (4.2f * coreCenter.scale.coerceIn(0.65f, 1.55f) * zoom.coerceIn(0.8f, 1.3f)).dp.toPx()
    drawCircle(color = GalaxyCoreGold, radius = nucleusR, center = center)
    drawCircle(color = GalaxyStarWhite, radius = nucleusR * 0.52f, center = center)

    // Pass 3: Front halves of 3 counter-rotating 3D gimbal rings (wrapping in front of core!)
    drawGimbalRing(0.22f, 0.85 + sin(t * 0.5) * 0.25, 0.35, t * 0.6, SignalWaveAqua, 1.25f, frontPass = true)
    drawGimbalRing(0.17f, -0.72, 0.55 + t * 0.55, -t * 0.8, GalaxyCoreGold, 1.35f, frontPass = true)
    drawGimbalRing(0.12f, 1.15, -0.45, t * 1.15, SignalWaveLavender, 1.05f, frontPass = true)
}

private fun DrawScope.draw3DSpiralArms(
    galaxyData: MemoryGalaxyData,
    project3D: (Float, Float, Float) -> MemoryGalaxyEngine.Projected3DPoint,
    clock: Float,
    bloom: Float,
    animate: Boolean,
    scratchPath: Path,
) {
    val armAlpha = (0.35f + 0.65f * bloom).coerceIn(0f, 1f)
    galaxyData.arms.forEach { arm ->
        if (arm.points.size < 2) return@forEach
        scratchPath.reset()
        var started = false
        arm.points.forEachIndexed { idx, pt ->
            val lx = (pt.x - 0.5f) * 2.15f
            val lz = (pt.y - 0.5f) * 2.15f
            val frac = idx.toFloat() / (arm.points.size - 1).coerceAtLeast(1)
            val ly = 0.02f + sin(frac * PI * 2.0 + arm.armIndex * 1.1).toFloat() * 0.045f
            val p = project3D(lx, ly, lz)
            if (p.visible) {
                if (!started) {
                    scratchPath.moveTo(p.screenX, p.screenY)
                    started = true
                } else {
                    scratchPath.lineTo(p.screenX, p.screenY)
                }
            }
        }
        val color = galaxyArmColor(arm.armIndex)
        val pulse = if (!animate) 1f else 0.86f + 0.18f * sin(clock * 1.2 + arm.armIndex * 1.3).toFloat()
        drawPath(
            path = scratchPath,
            color = color.copy(alpha = 0.12f * armAlpha * pulse),
            style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round),
        )
        drawPath(
            path = scratchPath,
            color = color.copy(alpha = 0.34f * armAlpha * pulse),
            style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round),
        )

        // Outward-flowing 3D energy wave crests along each spiral arm
        if (animate && arm.points.size >= 8) {
            val lastIdx = arm.points.lastIndex
            for (crest in 0 until 2) {
                val flowT = (clock * 0.25f + arm.armIndex * 0.24f + crest * 0.5f) % 1f
                val exact = flowT * lastIdx
                val i0 = exact.toInt().coerceIn(0, lastIdx - 1)
                val f = exact - i0
                val pA = arm.points[i0]
                val pB = arm.points[i0 + 1]
                val lx = ((pA.x + (pB.x - pA.x) * f) - 0.5f) * 2.15f
                val lz = ((pA.y + (pB.y - pA.y) * f) - 0.5f) * 2.15f
                val ly = 0.02f + sin(flowT * PI * 2.0 + arm.armIndex * 1.1).toFloat() * 0.045f
                val wp = project3D(lx, ly, lz)
                if (wp.visible) {
                    val fade = sin(flowT * PI).toFloat() * armAlpha
                    val r = (4.8f * wp.scale.coerceIn(0.6f, 1.5f)).dp.toPx()
                    drawCircle(color = color.copy(alpha = 0.26f * fade), radius = r * 2.1f, center = Offset(wp.screenX, wp.screenY))
                    drawCircle(color = GalaxyStarWhite.copy(alpha = 0.78f * fade), radius = r * 0.45f, center = Offset(wp.screenX, wp.screenY))
                }
            }
        }
    }
}

private fun DrawScope.draw3DDustCloud(
    galaxyData: MemoryGalaxyData,
    project3D: (Float, Float, Float) -> MemoryGalaxyEngine.Projected3DPoint,
    w: Float,
    h: Float,
    clock: Float,
    bloom: Float,
    animate: Boolean,
) {
    galaxyData.dustMotes.forEachIndexed { idx, mote ->
        val lx = (mote.normalizedX - 0.5f) * 2.15f * bloom
        val lz = (mote.normalizedY - 0.5f) * 2.15f * bloom
        // Subtle 3D volumetric thickness around the galactic disk
        val ly = (((idx * 37) % 100) / 100f - 0.5f) * 0.14f * bloom
        val p = project3D(lx, ly, lz)
        if (!p.visible || p.screenX !in -12f..(w + 12f) || p.screenY !in -12f..(h + 12f)) return@forEachIndexed

        val depthFade = ((3.9f - p.depth) / 2.4f).coerceIn(0.25f, 1f)
        val shimmer = if (!animate) 1f else 0.62f + 0.38f * sin(clock * 1.9 + idx * 0.67).toFloat()
        drawCircle(
            color = galaxyArmColor(mote.armIndex).copy(alpha = (mote.alpha * shimmer * depthFade * bloom).coerceIn(0f, 1f)),
            radius = mote.radiusDp.dp.toPx() * p.scale.coerceIn(0.5f, 1.5f),
            center = Offset(p.screenX, p.screenY),
        )
    }
}

private fun DrawScope.draw3DConstellationArcs(
    edges: List<MemoryGalaxyEdge>,
    recordById: Map<String, ProjectedNode3DRecord>,
    selectedNodeId: String?,
    project3D: (Float, Float, Float) -> MemoryGalaxyEngine.Projected3DPoint,
    clock: Float,
    bloom: Float,
    animate: Boolean,
    scratchPath: Path,
) {
    val edgeBloom = ((bloom - 0.25f) / 0.75f).coerceIn(0f, 1f)
    if (edgeBloom <= 0f) return

    edges.forEachIndexed { index, edge ->
        val a = recordById[edge.fromId] ?: return@forEachIndexed
        val b = recordById[edge.toId] ?: return@forEachIndexed

        val isHighlighted = selectedNodeId != null &&
            (edge.fromId == selectedNodeId || edge.toId == selectedNodeId)
        val baseAlpha = when {
            isHighlighted -> 0.94f
            selectedNodeId != null -> 0.08f
            else -> 0.45f
        } * edgeBloom
        val accent = if (isHighlighted) GalaxyCoreGold else galaxyArmColor(a.node.armIndex)

        // 3D arched midpoint lifted gracefully in +Y proportional to 3D span
        val span = hypot((b.localX - a.localX).toDouble(), (b.localZ - a.localZ).toDouble()).toFloat()
        val cx = (a.localX + b.localX) * 0.5f * 0.85f
        val cy = (a.localY + b.localY) * 0.5f + (0.08f + span * 0.16f).coerceAtMost(0.36f)
        val cz = (a.localZ + b.localZ) * 0.5f * 0.85f

        val steps = 14
        scratchPath.reset()
        var started = false
        for (s in 0..steps) {
            val t = s.toFloat() / steps
            val (px, py, pz) = MemoryGalaxyEngine.quadraticBezierPoint3D(
                a.localX, a.localY, a.localZ,
                cx, cy, cz,
                b.localX, b.localY, b.localZ,
                t,
            )
            val proj = project3D(px, py, pz)
            if (proj.visible) {
                if (!started) {
                    scratchPath.moveTo(proj.screenX, proj.screenY)
                    started = true
                } else {
                    scratchPath.lineTo(proj.screenX, proj.screenY)
                }
            }
        }
        val avgScale = ((a.projected.scale + b.projected.scale) * 0.5f).coerceIn(0.6f, 1.5f)
        val strokePx = ((1.05f + edge.weight.coerceAtMost(3) * 0.48f) *
            (if (isHighlighted) 1.55f else 1f) * avgScale).dp.toPx()

        drawPath(
            path = scratchPath,
            color = accent.copy(alpha = baseAlpha * 0.28f),
            style = Stroke(width = strokePx * 3.2f, cap = StrokeCap.Round),
        )
        drawPath(
            path = scratchPath,
            color = accent.copy(alpha = baseAlpha),
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )

        // Flowing 3D synaptic starlight packets streaking along the curved 3D bridge
        if (animate && (isHighlighted || selectedNodeId == null)) {
            val seed = ((edge.fromId.hashCode() xor (edge.toId.hashCode() * 31) xor index) and 0x7FFFFFFF) % 1000
            val phase = seed / 1000f
            val speed = if (isHighlighted) 0.54f else 0.25f + edge.weight.coerceAtMost(3) * 0.04f
            val pulseCount = if (isHighlighted) 2 else 1

            for (pIdx in 0 until pulseCount) {
                val rawT = (clock * speed + phase + pIdx * 0.5f) % 1f
                val t = if (pIdx == 1) 1f - rawT else rawT
                val trailT = if (pIdx == 1) (t + 0.08f).coerceAtMost(1f) else (t - 0.08f).coerceAtLeast(0f)

                val (hx, hy, hz) = MemoryGalaxyEngine.quadraticBezierPoint3D(
                    a.localX, a.localY, a.localZ, cx, cy, cz, b.localX, b.localY, b.localZ, t,
                )
                val (tx, ty, tz) = MemoryGalaxyEngine.quadraticBezierPoint3D(
                    a.localX, a.localY, a.localZ, cx, cy, cz, b.localX, b.localY, b.localZ, trailT,
                )
                val headProj = project3D(hx, hy, hz)
                val trailProj = project3D(tx, ty, tz)
                if (headProj.visible && trailProj.visible) {
                    val fade = sin(t * PI).toFloat().coerceIn(0f, 1f) * edgeBloom
                    val headPos = Offset(headProj.screenX, headProj.screenY)
                    val trailPos = Offset(trailProj.screenX, trailProj.screenY)
                    val orbR = (if (isHighlighted) 2.9f else 1.85f).dp.toPx() * headProj.scale.coerceIn(0.6f, 1.5f)
                    drawLine(
                        brush = Brush.linearGradient(
                            colors = listOf(Color.Transparent, accent.copy(alpha = 0.85f * fade)),
                            start = trailPos,
                            end = headPos,
                        ),
                        start = trailPos,
                        end = headPos,
                        strokeWidth = orbR * 1.15f,
                        cap = StrokeCap.Round,
                    )
                    drawCircle(color = accent.copy(alpha = 0.42f * fade), radius = orbR * 2.3f, center = headPos)
                    drawCircle(color = GalaxyStarWhite.copy(alpha = 0.95f * fade), radius = orbR * 0.72f, center = headPos)
                }
            }
        }
    }
}

private fun DrawScope.draw3DSelectedHalo(
    localX: Float,
    localY: Float,
    localZ: Float,
    accent: Color,
    project3D: (Float, Float, Float) -> MemoryGalaxyEngine.Projected3DPoint,
    clock: Float,
    animate: Boolean,
) {
    val t = if (animate) clock else 0f
    val ringRadius = 0.085f + (if (animate) sin(t * 2.4).toFloat() * 0.012f else 0f)
    val steps = 32
    var prev: MemoryGalaxyEngine.Projected3DPoint? = null
    for (i in 0..steps) {
        val a = (i.toDouble() / steps) * 2.0 * PI + t * 1.1
        val rx = localX + (cos(a) * ringRadius).toFloat()
        val rz = localZ + (sin(a) * ringRadius).toFloat()
        val ry = localY + (sin(a * 2.0) * 0.018).toFloat()
        val p = project3D(rx, ry, rz)
        val prevPt = prev
        if (prevPt != null && prevPt.visible && p.visible) {
            drawLine(
                color = accent.copy(alpha = 0.82f),
                start = Offset(prevPt.screenX, prevPt.screenY),
                end = Offset(p.screenX, p.screenY),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        prev = p
    }
    // Orbiting satellite beacon on the 3D selection ring
    if (animate) {
        val sa = t * 2.4
        val sp = project3D(
            localX + (cos(sa) * ringRadius).toFloat(),
            localY + (sin(sa * 2.0) * 0.018).toFloat(),
            localZ + (sin(sa) * ringRadius).toFloat(),
        )
        if (sp.visible) {
            drawCircle(color = accent.copy(alpha = 0.5f), radius = 4.dp.toPx(), center = Offset(sp.screenX, sp.screenY))
            drawCircle(color = GalaxyStarWhite, radius = 1.8.dp.toPx(), center = Offset(sp.screenX, sp.screenY))
        }
    }
}
