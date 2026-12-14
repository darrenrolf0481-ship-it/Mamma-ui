package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.Matrix as AndroidMatrix
import android.graphics.Paint as AndroidPaint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.ui.theme.AmberOnContainer
import com.example.ui.theme.AmberTertiary
import com.example.ui.theme.SignalStarlight
import com.example.ui.theme.SignalWaveAqua
import com.example.ui.theme.SignalWaveCobalt
import com.example.ui.theme.SignalWaveLavender
import com.example.ui.visualization.AmbientGalaxyField
import com.example.ui.visualization.GalaxyArmGuide
import com.example.ui.visualization.GalaxyDepthOrder
import com.example.ui.visualization.GalaxyProjection
import com.example.ui.visualization.MemoryGalaxyData
import com.example.ui.visualization.MemoryGalaxyEdge
import com.example.ui.visualization.MemoryGalaxyEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

internal val GalaxyVoid = Color(0xFF060914)
internal val GalaxyCoreGold = AmberTertiary
internal val GalaxyCoreCream = AmberOnContainer
internal val GalaxyStarWhite = Color(0xFFF7F8FF)
internal val GalaxyMist = SignalStarlight
internal val GalaxyArmPalette = listOf(
    SignalWaveAqua,
    SignalWaveLavender,
    GalaxyCoreGold,
    SignalWaveCobalt,
)

private const val MAX_IDLE_EDGES = 140
private const val MAX_HIGHLIGHTED_EDGES = 48
private const val MAX_DIMMED_EDGES = 50
private const val MAX_CACHED_LABELS = 140
private const val AMBIENT_PARTICLE_COUNT = 260
private const val DOUBLE_TAP_WINDOW_MS = 320L

internal fun galaxyArmColor(armIndex: Int): Color =
    GalaxyArmPalette[armIndex.mod(GalaxyArmPalette.size)]

private data class GalaxyFieldStar(
    val x: Float,
    val y: Float,
    val radiusDp: Float,
    val phase: Float,
    val brightness: Float,
    val spiked: Boolean,
    val white: Boolean,
    val colorIndex: Int,
)

private val galaxyFieldStars: List<GalaxyFieldStar> = buildList {
    val rng = kotlin.random.Random(0x4D414D41)
    repeat(120) { index ->
        add(
            GalaxyFieldStar(
                x = rng.nextFloat(),
                y = rng.nextFloat(),
                radiusDp = if (index < 10) 1.3f + rng.nextFloat() * 0.7f else 0.35f + rng.nextFloat() * 0.85f,
                phase = rng.nextFloat(),
                brightness = 0.38f + rng.nextFloat() * 0.62f,
                spiked = index < 10,
                white = rng.nextFloat() < 0.74f,
                colorIndex = rng.nextInt(GalaxyArmPalette.size),
            )
        )
    }
}

/**
 * Reusable per-frame scratch buffers ensuring zero heap allocations during 60fps 2D/3D
 * rendering even when projecting and depth-sorting 500–1,000+ memory stars.
 */
private class GalaxyFrameScratch {
    var capacity: Int = 0
    var projX: FloatArray = FloatArray(0)
    var projY: FloatArray = FloatArray(0)
    var projZ: FloatArray = FloatArray(0)
    var projScale: FloatArray = FloatArray(0)
    val depthOrder = GalaxyDepthOrder()
    val tmp4: FloatArray = FloatArray(4)
    val tmpMid4: FloatArray = FloatArray(4)
    val srcQuad8: FloatArray = FloatArray(8)
    val dstQuad8: FloatArray = FloatArray(8)
    val polyMatrix: AndroidMatrix = AndroidMatrix()
    val diskPaint: AndroidPaint = AndroidPaint(
        AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG
    ).apply {
        blendMode = AndroidBlendMode.SCREEN
    }
    val scratchPath: Path = Path()

    // Reusable AABB slots for screen-space label collision culling (x0, y0, x1, y1 per drawn label)
    val labelBoxes: FloatArray = FloatArray(40 * 4)
    val drawnArmCounts: IntArray = IntArray(4)

    fun ensureCapacity(n: Int) {
        if (n <= capacity) return
        val nextCap = max(n, capacity * 2).coerceAtLeast(64)
        capacity = nextCap
        projX = FloatArray(nextCap)
        projY = FloatArray(nextCap)
        projZ = FloatArray(nextCap)
        projScale = FloatArray(nextCap)
    }
}

/**
 * Cached deep-space nebula and distant field star backdrop.
 * Draws without per-frame allocations so the slow-moving spiral galaxy pops cleanly.
 */
@Composable
internal fun GalaxyBackdrop(modifier: Modifier = Modifier) {
    Spacer(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val minDim = min(w, h)
            if (w <= 0f || h <= 0f || minDim <= 0f) {
                onDrawBehind {
                    drawRect(GalaxyVoid)
                }
            } else {
                val centerNebula = Brush.radialGradient(
                    colors = listOf(Color(0xFF1E2952).copy(alpha = 0.72f), Color.Transparent),
                    center = Offset(w * 0.5f, h * 0.46f),
                    radius = (minDim * 0.82f).coerceAtLeast(1f),
                )
                val plumCenter = Offset(w * 0.18f, h * 0.24f)
                val plumRadius = (minDim * 0.44f).coerceAtLeast(1f)
                val plumNebula = Brush.radialGradient(
                    colors = listOf(Color(0xFF54257D).copy(alpha = 0.36f), Color.Transparent),
                    center = plumCenter,
                    radius = plumRadius,
                )
                val tealCenter = Offset(w * 0.82f, h * 0.76f)
                val tealRadius = (minDim * 0.48f).coerceAtLeast(1f)
                val tealNebula = Brush.radialGradient(
                    colors = listOf(Color(0xFF12545D).copy(alpha = 0.32f), Color.Transparent),
                    center = tealCenter,
                    radius = tealRadius,
                )
                onDrawBehind {
                    drawRect(GalaxyVoid)
                    drawRect(brush = centerNebula)
                    drawCircle(brush = plumNebula, radius = plumRadius, center = plumCenter)
                    drawCircle(brush = tealNebula, radius = tealRadius, center = tealCenter)
                    galaxyFieldStars.forEach { star ->
                        val alpha = (0.32f + 0.68f * star.phase) * star.brightness
                        val center = Offset(star.x * w, star.y * h)
                        val radius = star.radiusDp.dp.toPx()
                        val tint = if (star.white) GalaxyStarWhite else galaxyArmColor(star.colorIndex)
                        if (star.spiked) {
                            val spike = radius * 5.2f
                            val spikeColor = tint.copy(alpha = alpha * 0.68f)
                            drawLine(
                                spikeColor,
                                Offset(center.x - spike, center.y),
                                Offset(center.x + spike, center.y),
                                strokeWidth = 1.1f,
                                cap = StrokeCap.Round,
                            )
                            drawLine(
                                spikeColor,
                                Offset(center.x, center.y - spike),
                                Offset(center.x, center.y + spike),
                                strokeWidth = 1.1f,
                                cap = StrokeCap.Round,
                            )
                        }
                        drawCircle(color = tint.copy(alpha = alpha), radius = radius, center = center)
                    }
                }
            }
        }
    )
}

/**
 * Unified 60fps 2D & 3D slow-spiraling orbiting Memory Galaxy Canvas.
 *
 * - Renders high-res spiral nebula disk textures (galaxy_2 / galaxy_3 / galaxy_4) smoothly
 *   rotated in 2D face-on mode or perspective-projected in 3D tilted mode.
 * - Combines volumetric galactic core, 260 ambient Keplerian swirling cosmic dust/micro-stars,
 *   curved shared-tag constellation arcs, depth-sorted LOD memory stars, and overlap-culled
 *   lazy labels so 500–1,000+ memories render smoothly without jank or recompositions.
 * - Gestures:
 *   - 3D mode: 1-finger drag orbits yaw & inclination tilt; 2-finger pinch/drag zooms & pans.
 *   - 2D mode: 1-finger drag pans; 2-finger pinch/drag zooms & pans around gesture centroid.
 *   - Tap selects a star; double-tap smoothly focuses a star or resets viewport on empty space.
 */
@Composable
internal fun GalaxySwirlCanvas(
    galaxyData: MemoryGalaxyData,
    is3DMode: Boolean,
    selectedNodeId: String?,
    zoomProvider: () -> Float,
    panProvider: () -> Offset,
    tiltProvider: () -> Float,
    orbitYawProvider: () -> Float,
    animTimeProvider: () -> Float,
    reduceMotion: Boolean,
    onOrbitDrag: (dx: Float, dy: Float) -> Unit,
    onPinchPan: (zoomDelta: Float, panDelta: Offset, centroid: Offset, viewport: Offset) -> Unit,
    onSelectNode: (String?) -> Unit,
    onDoubleTapNode: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()

    // Decode matching spiral galaxy nebula texture (896x896 via inSampleSize=2) off the main thread
    val galaxyBitmap by produceState<Bitmap?>(initialValue = null, key1 = galaxyData.armCount) {
        val resId = when (galaxyData.armCount) {
            2 -> R.drawable.galaxy_2
            3 -> R.drawable.galaxy_3
            else -> R.drawable.galaxy_4
        }
        value = withContext(Dispatchers.Default) {
            runCatching {
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = 2
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeResource(context.resources, resId, opts)
            }.getOrNull()
        }
    }
    DisposableEffect(galaxyBitmap) {
        val bmp = galaxyBitmap
        onDispose {
            if (bmp != null && !bmp.isRecycled) {
                bmp.recycle()
            }
        }
    }

    val ambientField: AmbientGalaxyField = remember(galaxyData.armCount) {
        MemoryGalaxyEngine.buildAmbientField(
            armCount = galaxyData.armCount,
            particleCount = AMBIENT_PARTICLE_COUNT,
        )
    }

    val labelStyle = remember {
        TextStyle(
            color = GalaxyStarWhite,
            fontSize = 11.sp,
        )
    }
    // Lazy bounded label layout cache — avoids eagerly measuring hundreds of labels on composition
    val labelCache = remember(galaxyData.nodes, labelStyle) {
        HashMap<String, TextLayoutResult>(32)
    }

    val nodeIndexById = remember(galaxyData.nodes) {
        HashMap<String, Int>(galaxyData.nodes.size).apply {
            galaxyData.nodes.forEachIndexed { idx, node -> put(node.memory.id, idx) }
        }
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
    val edgesToDraw = remember(galaxyData.edges, selectedNodeId, nodeIndexById, galaxyData.nodes) {
        if (selectedNodeId != null) {
            val highlighted = ArrayList<MemoryGalaxyEdge>(MAX_HIGHLIGHTED_EDGES)
            val background = ArrayList<MemoryGalaxyEdge>(MAX_DIMMED_EDGES)
            galaxyData.edges.forEach { edge ->
                if (edge.fromId == selectedNodeId || edge.toId == selectedNodeId) {
                    if (highlighted.size < MAX_HIGHLIGHTED_EDGES) highlighted.add(edge)
                } else if (background.size < MAX_DIMMED_EDGES) {
                    background.add(edge)
                }
            }
            background + highlighted
        } else if (galaxyData.edges.size <= MAX_IDLE_EDGES) {
            galaxyData.edges
        } else {
            galaxyData.edges
                .sortedWith(
                    compareByDescending<MemoryGalaxyEdge> { it.weight }
                        .thenByDescending {
                            val fromPinned = nodeIndexById[it.fromId]?.let { idx -> galaxyData.nodes[idx].memory.pinned } == true
                            val toPinned = nodeIndexById[it.toId]?.let { idx -> galaxyData.nodes[idx].memory.pinned } == true
                            (if (fromPinned) 1 else 0) + (if (toPinned) 1 else 0)
                        }
                        .thenBy { it.fromId }
                        .thenBy { it.toId }
                )
                .take(MAX_IDLE_EDGES)
        }
    }

    // Pre-rank label candidates once per graph update (recency + connectivity, balanced across regions)
    val rankedLabelIndices = remember(galaxyData.nodes) {
        galaxyData.nodes.indices.sortedWith(
            compareByDescending<Int> { if (galaxyData.nodes[it].memory.pinned) 1 else 0 }
                .thenByDescending { galaxyData.nodes[it].degree }
                .thenByDescending { galaxyData.nodes[it].memory.updatedAt }
        )
    }

    // Only spotlight the top 4 pinned cores with 4-point diffraction spikes so dense vaults
    // with 30–50+ pinned cores never produce crossing spike scaffold/barcode grids in the core.
    val spotlightSpikeIds = remember(galaxyData.nodes) {
        galaxyData.nodes
            .asSequence()
            .filter { it.memory.pinned }
            .sortedWith(
                compareByDescending<com.example.ui.visualization.MemoryGalaxyNode> { it.degree }
                    .thenByDescending { it.memory.updatedAt }
            )
            .take(4)
            .map { it.memory.id }
            .toSet()
    }

    val scratch = remember { GalaxyFrameScratch() }

    // Pre-allocated Stroke styles (zero per-frame allocations in draw loop)
    val strokePx = with(density) {
        remember(density) {
            object {
                val armGlow = Stroke(width = 6.5.dp.toPx(), cap = StrokeCap.Round)
                val armCore = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round)
                val edgeThin = Stroke(width = 1.0.dp.toPx(), cap = StrokeCap.Round)
                val edgeMed = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                val edgeHighlight = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                val edgeGlowThin = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                val edgeGlowHighlight = Stroke(width = 6.2.dp.toPx(), cap = StrokeCap.Round)
                val pulseRing = Stroke(width = 1.6.dp.toPx())
                val labelBorder = Stroke(width = 0.75.dp.toPx())
                val spikeStrokeWidth = 1.15.dp.toPx()
                val labelPadH = 5.5.dp.toPx()
                val labelPadV = 2.25.dp.toPx()
                val labelCorner = CornerRadius(5.dp.toPx(), 5.dp.toPx())
                val labelGap = 4.5.dp.toPx()
                val labelMinSepX = 12.dp.toPx()
                val labelMinSepY = 8.dp.toPx()
                val labelEdgeMargin = 8.dp.toPx()
                val baseHitRadius = 28.dp.toPx()
                val doubleTapSlop = 44.dp.toPx()
            }
        }
    }

    val latestNodes = rememberUpdatedState(galaxyData.nodes)
    val latestIs3DMode = rememberUpdatedState(is3DMode)
    val latestReduceMotion = rememberUpdatedState(reduceMotion)
    val latestZoomProvider = rememberUpdatedState(zoomProvider)
    val latestPanProvider = rememberUpdatedState(panProvider)
    val latestTiltProvider = rememberUpdatedState(tiltProvider)
    val latestOrbitYawProvider = rememberUpdatedState(orbitYawProvider)
    val latestAnimTimeProvider = rememberUpdatedState(animTimeProvider)
    val latestOnOrbitDrag = rememberUpdatedState(onOrbitDrag)
    val latestOnPinchPan = rememberUpdatedState(onPinchPan)
    val latestOnSelectNode = rememberUpdatedState(onSelectNode)
    val latestOnDoubleTapNode = rememberUpdatedState(onDoubleTapNode)

    Canvas(
        modifier = modifier.pointerInput(Unit) {
            val touchSlop = viewConfiguration.touchSlop
            val tapScratch = FloatArray(4)
            var lastTapTimeMs = 0L
            var lastTapPos = Offset.Unspecified

            awaitEachGesture {
                val firstDown = awaitFirstDown(requireUnconsumed = false)
                val downPos = firstDown.position
                var moved = false
                var sawMultiTouch = false
                var totalDrag = 0f

                do {
                    val event = awaitPointerEvent()
                    val pressedCount = event.changes.count { it.pressed }
                    if (pressedCount >= 2) {
                        sawMultiTouch = true
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        val centroid = event.calculateCentroid(useCurrent = true)
                        if (zoomChange != 1f || panChange != Offset.Zero) {
                            moved = true
                            latestOnPinchPan.value(
                                zoomChange,
                                panChange,
                                centroid,
                                Offset(size.width.toFloat(), size.height.toFloat()),
                            )
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } else if (pressedCount == 1 && !sawMultiTouch) {
                        val change = event.changes.firstOrNull { it.pressed }
                        if (change != null) {
                            val delta = change.position - change.previousPosition
                            totalDrag += hypot(delta.x, delta.y)
                            if (totalDrag > touchSlop) {
                                moved = true
                                if (latestIs3DMode.value) {
                                    latestOnOrbitDrag.value(delta.x, delta.y)
                                } else {
                                    latestOnPinchPan.value(
                                        1f,
                                        delta,
                                        change.position,
                                        Offset(size.width.toFloat(), size.height.toFloat()),
                                    )
                                }
                                change.consume()
                            }
                        }
                    }
                } while (event.changes.any { it.pressed })

                // Clean tap / double-tap -> accurate 2D or 3D depth-aware star selection
                if (!moved && !sawMultiTouch) {
                    val width = size.width.toFloat()
                    val height = size.height.toFloat()
                    if (width > 0f && height > 0f) {
                        val in3D = latestIs3DMode.value
                        val zoom = latestZoomProvider.value()
                        val pan = latestPanProvider.value()
                        val tilt = latestTiltProvider.value()
                        val animTime = latestAnimTimeProvider.value()
                        val animateDrift = !latestReduceMotion.value
                        val swirlDeg = GalaxyProjection.swirlAngleDegrees(animTime, latestOrbitYawProvider.value())
                        val proj = if (in3D) {
                            GalaxyProjection(
                                width = width,
                                height = height,
                                zoom = zoom,
                                panX = pan.x,
                                panY = pan.y,
                                rotationDegrees = swirlDeg,
                                tiltDegrees = tilt,
                            )
                        } else {
                            GalaxyProjection.faceOnOrthographic(
                                width = width,
                                height = height,
                                zoom = zoom,
                                panX = pan.x,
                                panY = pan.y,
                                rotationDegrees = swirlDeg,
                            )
                        }
                        val hitRadius = strokePx.baseHitRadius * zoom.coerceIn(0.85f, 1.45f)
                        var bestId: String? = null
                        var bestScore = Float.POSITIVE_INFINITY
                        val nodes = latestNodes.value
                        for (i in nodes.indices) {
                            val node = nodes[i]
                            proj.projectAnimatedNodeInto(
                                node = node,
                                timeSeconds = animTime,
                                out = tapScratch,
                                offset = 0,
                                animateDrift = animateDrift,
                            )
                            val dist = hypot(downPos.x - tapScratch[0], downPos.y - tapScratch[1])
                            if (dist <= hitRadius) {
                                val depthBonus = if (in3D) tapScratch[2] * 8f else 0f
                                val score = dist - depthBonus
                                if (score < bestScore) {
                                    bestScore = score
                                    bestId = node.memory.id
                                }
                            }
                        }

                        val nowMs = System.currentTimeMillis()
                        val isDoubleTap = lastTapPos != Offset.Unspecified &&
                            (nowMs - lastTapTimeMs) <= DOUBLE_TAP_WINDOW_MS &&
                            hypot(downPos.x - lastTapPos.x, downPos.y - lastTapPos.y) <= strokePx.doubleTapSlop
                        if (isDoubleTap) {
                            lastTapTimeMs = 0L
                            lastTapPos = Offset.Unspecified
                            latestOnDoubleTapNode.value(bestId)
                        } else {
                            lastTapTimeMs = nowMs
                            lastTapPos = downPos
                            latestOnSelectNode.value(bestId)
                        }
                    }
                }
            }
        }
    ) {
        val w = size.width
        val h = size.height
        val minDim = min(w, h)
        if (w <= 0f || h <= 0f || minDim <= 0f) return@Canvas

        val zoomScale = zoomProvider()
        val panOffset = panProvider()
        val tiltDeg = if (is3DMode) tiltProvider() else 0f
        val animTime = animTimeProvider()
        val swirlDeg = GalaxyProjection.swirlAngleDegrees(animTime, orbitYawProvider())
        val animateDrift = !reduceMotion

        val proj = if (is3DMode) {
            GalaxyProjection(
                width = w,
                height = h,
                zoom = zoomScale,
                panX = panOffset.x,
                panY = panOffset.y,
                rotationDegrees = swirlDeg,
                tiltDegrees = tiltDeg,
            )
        } else {
            GalaxyProjection.faceOnOrthographic(
                width = w,
                height = h,
                zoom = zoomScale,
                panX = panOffset.x,
                panY = panOffset.y,
                rotationDegrees = swirlDeg,
            )
        }

        // 1. Slow-spiraling textured nebula dust disk (galaxy_2 / galaxy_3 / galaxy_4)
        val bmp = galaxyBitmap
        if (bmp != null && !bmp.isRecycled) {
            drawPerspectiveGalaxyTexture(
                bitmap = bmp,
                projection = proj,
                tiltDeg = tiltDeg,
                scratch = scratch,
            )
        }

        // 2. Subtle logarithmic spiral arm guide filaments
        drawSpiralArms(
            arms = galaxyData.arms,
            projection = proj,
            scratch = scratch,
            glowStroke = strokePx.armGlow,
            coreStroke = strokePx.armCore,
        )

        // 3. Far-side ambient Keplerian swirling cosmic dust & micro-stars (behind galactic core)
        drawAmbientField(
            field = ambientField,
            projection = proj,
            animTime = animTime,
            zoomScale = zoomScale,
            is3DMode = is3DMode,
            drawFrontHalf = false,
            scratch = scratch,
        )

        // 4. Volumetric Galactic Core Bulge Glow (centered at projected (0.5, 0.5, 0))
        proj.projectInto(0.5f, 0.5f, 0f, scratch.tmp4, 0)
        val coreCenter = Offset(scratch.tmp4[0], scratch.tmp4[1])
        drawVolumetricGalacticCore(
            coreCenter = coreCenter,
            diameter = proj.diameter,
            tiltDeg = tiltDeg,
            animTime = animTime,
            reduceMotion = reduceMotion,
        )

        // 5. Project all memory stars into reusable flat buffers (zero allocations)
        val nodes = galaxyData.nodes
        val n = nodes.size
        if (n > 0) {
            scratch.ensureCapacity(n)
            for (i in 0 until n) {
                proj.projectAnimatedNodeInto(
                    node = nodes[i],
                    timeSeconds = animTime,
                    out = scratch.tmp4,
                    offset = 0,
                    animateDrift = animateDrift,
                )
                scratch.projX[i] = scratch.tmp4[0]
                scratch.projY[i] = scratch.tmp4[1]
                scratch.projZ[i] = scratch.tmp4[2]
                scratch.projScale[i] = scratch.tmp4[3]
            }

            // 6. Curved Shared-Tag Constellation Arcs
            val denseGraph = n > 80
            edgesToDraw.forEach { edge ->
                val fromIdx = nodeIndexById[edge.fromId] ?: return@forEach
                val toIdx = nodeIndexById[edge.toId] ?: return@forEach
                val x1 = scratch.projX[fromIdx]
                val y1 = scratch.projY[fromIdx]
                val x2 = scratch.projX[toIdx]
                val y2 = scratch.projY[toIdx]

                // Viewport cull completely off-screen edges
                if ((x1 < -60f && x2 < -60f) || (x1 > w + 60f && x2 > w + 60f) ||
                    (y1 < -60f && y2 < -60f) || (y1 > h + 60f && y2 > h + 60f)
                ) return@forEach

                val isHighlighted = selectedNodeId != null &&
                    (edge.fromId == selectedNodeId || edge.toId == selectedNodeId)
                val avgDepth = (scratch.projZ[fromIdx] + scratch.projZ[toIdx]) * 0.5f
                val depthFade = if (is3DMode) {
                    GalaxyProjection.depthBrightness(avgDepth).coerceIn(0.42f, 1.05f)
                } else {
                    1f
                }
                val baseEdgeAlpha = when {
                    isHighlighted -> 0.90f
                    selectedNodeId != null -> 0.07f
                    denseGraph -> 0.24f
                    else -> 0.38f
                }
                val edgeAlpha = (baseEdgeAlpha * depthFade).coerceIn(0.04f, 0.95f)
                val accent = if (isHighlighted) {
                    GalaxyCoreGold
                } else {
                    galaxyArmColor(nodes[fromIdx].armIndex)
                }

                // Gentle arched midpoint curving slightly toward the core and lifted in Z (3D)
                val fromNode = nodes[fromIdx]
                val toNode = nodes[toIdx]
                val mx = (fromNode.normalizedX + toNode.normalizedX) * 0.5f
                val my = (fromNode.normalizedY + toNode.normalizedY) * 0.5f
                val mz = if (is3DMode) (fromNode.normalizedZ + toNode.normalizedZ) * 0.5f + 0.025f else 0f
                val pulledMx = mx + (0.5f - mx) * 0.18f
                val pulledMy = my + (0.5f - my) * 0.18f
                proj.projectInto(pulledMx, pulledMy, mz, scratch.tmpMid4, 0)

                val path = scratch.scratchPath
                path.reset()
                path.moveTo(x1, y1)
                path.quadraticTo(scratch.tmpMid4[0], scratch.tmpMid4[1], x2, y2)

                if (isHighlighted) {
                    drawPath(
                        path = path,
                        color = accent.copy(alpha = edgeAlpha * 0.26f),
                        style = strokePx.edgeGlowHighlight,
                    )
                    drawPath(
                        path = path,
                        color = accent.copy(alpha = edgeAlpha),
                        style = strokePx.edgeHighlight,
                    )
                } else {
                    if (!denseGraph) {
                        drawPath(
                            path = path,
                            color = accent.copy(alpha = edgeAlpha * 0.22f),
                            style = strokePx.edgeGlowThin,
                        )
                    }
                    drawPath(
                        path = path,
                        color = accent.copy(alpha = edgeAlpha),
                        style = if (edge.weight >= 2) strokePx.edgeMed else strokePx.edgeThin,
                    )
                }
            }

            // 7. Back-to-Front Depth Sort & LOD Memory Star Rendering
            val sortOrder = scratch.depthOrder.sort(scratch.projZ, n)
            val densityScale = when {
                n > 400 -> 0.64f
                n > 200 -> 0.74f
                n > 90 -> 0.84f
                else -> 1.0f
            }
            val zoomRadiusFactor = zoomScale.coerceIn(0.75f, 1.75f) * densityScale

            for (orderPos in 0 until n) {
                val idx = sortOrder[orderPos]
                val sx = scratch.projX[idx]
                val sy = scratch.projY[idx]
                if (sx < -48f || sx > w + 48f || sy < -48f || sy > h + 48f) continue

                val node = nodes[idx]
                val depth = scratch.projZ[idx]
                val persp = if (is3DMode) scratch.projScale[idx].coerceIn(0.65f, 1.65f) else 1f
                val isSelected = node.memory.id == selectedNodeId
                val isDimmed = selectedNodeId != null && node.memory.id !in selectedNeighbors

                val depthAlpha = if (is3DMode) GalaxyProjection.depthBrightness(depth) else 0.98f
                val twinkle = if (reduceMotion) 0.96f else GalaxyProjection.starTwinkle(animTime, node.phaseOffset)
                val alpha = ((if (isDimmed) 0.22f else 1f) * depthAlpha * twinkle).coerceIn(0.14f, 1f)
                val accent = if (node.memory.pinned) GalaxyCoreGold else galaxyArmColor(node.armIndex)

                val baseRadiusDp = 2.9f + node.degree.coerceAtMost(6) * 0.55f +
                    (if (node.memory.pinned) 1.55f else 0f) +
                    (if (isSelected) 1.4f else 0f)
                val radius = (baseRadiusDp.dp.toPx() * zoomRadiusFactor * persp).coerceAtLeast(1.8f)

                val detailedStar = !denseGraph || isSelected || (node.memory.id in spotlightSpikeIds) || zoomScale >= 1.9f
                val showSpikes = isSelected || (node.memory.id in spotlightSpikeIds)
                val haloScale = when {
                    isSelected -> 1.0f
                    n > 180 -> 0.58f
                    n > 80 -> 0.70f
                    else -> 0.92f
                }
                drawMemoryStar(
                    center = Offset(sx, sy),
                    radius = radius,
                    accent = accent,
                    alpha = alpha,
                    spiked = showSpikes,
                    detailed = detailedStar,
                    haloScale = haloScale,
                    spikeStrokeWidth = strokePx.spikeStrokeWidth,
                )

                if (isSelected) {
                    if (reduceMotion) {
                        drawCircle(
                            color = accent.copy(alpha = 0.72f),
                            radius = radius + 10.dp.toPx() * persp,
                            center = Offset(sx, sy),
                            style = strokePx.pulseRing,
                        )
                    } else {
                        val pulsePhase = (animTime * 0.65f) % 1f
                        drawCircle(
                            color = accent.copy(alpha = (1f - pulsePhase) * 0.78f),
                            radius = radius + (18.dp.toPx() * persp * pulsePhase),
                            center = Offset(sx, sy),
                            style = strokePx.pulseRing,
                        )
                    }
                }
            }

            // 8. Near-side ambient Keplerian swirling cosmic dust & micro-stars (in front of core)
            drawAmbientField(
                field = ambientField,
                projection = proj,
                animTime = animTime,
                zoomScale = zoomScale,
                is3DMode = is3DMode,
                drawFrontHalf = true,
                scratch = scratch,
            )

            // 9. Smart LOD, Per-Region Budget & dp-Spaced Overlap-Culled Star Labels
            val maxLabels = when {
                zoomScale >= 2.1f -> 22
                zoomScale >= 1.4f -> 16
                n > 180 -> 10
                else -> 12
            }
            val maxCoreLabels = if (zoomScale >= 1.8f) 4 else 3
            val maxPerArmLabels = if (zoomScale >= 1.6f) 6 else 4
            var drawnLabels = 0
            var drawnCoreLabels = 0
            val drawnArmCounts = scratch.drawnArmCounts
            drawnArmCounts.fill(0)
            val labelBoxes = scratch.labelBoxes

            fun tryDrawLabel(nodeIdx: Int, forceDraw: Boolean) {
                if (drawnLabels >= maxLabels && !forceDraw) return
                val node = nodes[nodeIdx]
                val isSelected = node.memory.id == selectedNodeId
                val isDimmed = selectedNodeId != null && node.memory.id !in selectedNeighbors
                if (isDimmed && !forceDraw) return

                // Enforce per-region budget so dense golden cores never crowd out spiral arms
                val inCoreRegion = node.radialFraction < 0.30f || node.memory.pinned
                val armSlot = node.armIndex.mod(4)
                if (!forceDraw) {
                    if (inCoreRegion && drawnCoreLabels >= maxCoreLabels) return
                    if (!inCoreRegion && drawnArmCounts[armSlot] >= maxPerArmLabels) return
                }

                val sx = scratch.projX[nodeIdx]
                val sy = scratch.projY[nodeIdx]
                val persp = if (is3DMode) scratch.projScale[nodeIdx].coerceIn(0.70f, 1.55f) else 1f
                val edgeM = strokePx.labelEdgeMargin
                if (sx < edgeM || sx > w - edgeM || sy < edgeM || sy > h - edgeM * 2f) return

                val layout = labelCache[node.memory.id] ?: run {
                    if (labelCache.size >= MAX_CACHED_LABELS) {
                        labelCache.clear()
                    }
                    val rawTitle = node.memory.title.ifBlank { "Untitled" }
                    val truncated = if (rawTitle.length > 16) rawTitle.take(15) + "…" else rawTitle
                    textMeasurer.measure(
                        text = truncated,
                        style = labelStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    ).also { labelCache[node.memory.id] = it }
                }

                val baseRadiusDp = 2.9f + node.degree.coerceAtMost(6) * 0.55f +
                    (if (node.memory.pinned) 1.55f else 0f) +
                    (if (isSelected) 1.4f else 0f)
                val radius = (baseRadiusDp.dp.toPx() * zoomRadiusFactor * persp).coerceAtLeast(1.8f)

                val labelW = layout.size.width.toFloat()
                val labelH = layout.size.height.toFloat()
                val pillW = labelW + strokePx.labelPadH * 2f
                val pillH = labelH + strokePx.labelPadV * 2f

                var boxX0 = sx - pillW / 2f
                val boxY0 = sy + radius + strokePx.labelGap - strokePx.labelPadV
                if (forceDraw) {
                    // Keep selected star label fully inside the viewport without clipping characters
                    boxX0 = boxX0.coerceIn(edgeM, (w - pillW - edgeM).coerceAtLeast(edgeM))
                }
                val boxX1 = boxX0 + pillW
                val boxY1 = boxY0 + pillH
                val labelX = boxX0 + strokePx.labelPadH
                val labelY = boxY0 + strokePx.labelPadV

                // Never draw partially clipped non-selected labels at viewport edges (no "ode #14")
                if (!forceDraw && (boxX0 < edgeM || boxX1 > w - edgeM || boxY0 < edgeM || boxY1 > h - edgeM)) {
                    return
                }

                if (!forceDraw) {
                    val sepX = strokePx.labelMinSepX
                    val sepY = strokePx.labelMinSepY
                    for (b in 0 until drawnLabels) {
                        val base = b * 4
                        if (boxX0 < labelBoxes[base + 2] + sepX &&
                            boxX1 > labelBoxes[base] - sepX &&
                            boxY0 < labelBoxes[base + 3] + sepY &&
                            boxY1 > labelBoxes[base + 1] - sepY
                        ) {
                            return // overlaps or crowds a higher-priority label
                        }
                    }
                }

                if (drawnLabels < 40) {
                    val base = drawnLabels * 4
                    labelBoxes[base] = boxX0
                    labelBoxes[base + 1] = boxY0
                    labelBoxes[base + 2] = boxX1
                    labelBoxes[base + 3] = boxY1
                    drawnLabels++
                    if (inCoreRegion) drawnCoreLabels++ else drawnArmCounts[armSlot]++
                }

                val depthAlpha = if (is3DMode) {
                    GalaxyProjection.depthBrightness(scratch.projZ[nodeIdx]).coerceIn(0.72f, 1f)
                } else {
                    0.98f
                }
                val accent = if (node.memory.pinned) GalaxyCoreGold else galaxyArmColor(node.armIndex)
                val pillSize = Size(pillW, pillH)
                val pillTopLeft = Offset(boxX0, boxY0)
                drawRoundRect(
                    color = Color(0xFF050812).copy(alpha = 0.88f * depthAlpha),
                    topLeft = pillTopLeft,
                    size = pillSize,
                    cornerRadius = strokePx.labelCorner,
                )
                drawRoundRect(
                    color = accent.copy(alpha = (if (isSelected) 0.82f else 0.48f) * depthAlpha),
                    topLeft = pillTopLeft,
                    size = pillSize,
                    cornerRadius = strokePx.labelCorner,
                    style = strokePx.labelBorder,
                )
                drawText(
                    textLayoutResult = layout,
                    color = (if (isSelected) accent else GalaxyStarWhite).copy(alpha = depthAlpha),
                    topLeft = Offset(labelX, labelY),
                )
            }

            // Priority 1: Selected star
            selectedNodeId?.let { selId ->
                nodeIndexById[selId]?.let { tryDrawLabel(it, forceDraw = true) }
            }
            // Priority 2: Direct neighbors of selected star
            if (selectedNeighbors.isNotEmpty()) {
                selectedNeighbors.forEach { neighborId ->
                    if (neighborId != selectedNodeId) {
                        nodeIndexById[neighborId]?.let { tryDrawLabel(it, forceDraw = false) }
                    }
                }
            }
            // Priority 3: Balanced core + spiral arm spotlight hubs (strictly obeying per-region budgets)
            for (i in rankedLabelIndices.indices) {
                if (drawnLabels >= maxLabels) break
                val idx = rankedLabelIndices[i]
                if (nodes[idx].memory.id != selectedNodeId) {
                    tryDrawLabel(idx, forceDraw = false)
                }
            }
        } else {
            // Empty vault or empty filter: still finish front-half ambient dust so the spiral breathes
            drawAmbientField(
                field = ambientField,
                projection = proj,
                animTime = animTime,
                zoomScale = zoomScale,
                is3DMode = is3DMode,
                drawFrontHalf = true,
                scratch = scratch,
            )
        }
    }
}

private fun DrawScope.drawPerspectiveGalaxyTexture(
    bitmap: Bitmap,
    projection: GalaxyProjection,
    tiltDeg: Float,
    scratch: GalaxyFrameScratch,
) {
    val bw = bitmap.width.toFloat()
    val bh = bitmap.height.toFloat()
    if (bw <= 0f || bh <= 0f) return

    val src = scratch.srcQuad8
    src[0] = 0f; src[1] = 0f
    src[2] = bw; src[3] = 0f
    src[4] = bw; src[5] = bh
    src[6] = 0f; src[7] = bh

    val dst = scratch.dstQuad8
    projection.projectDiskQuad(dst, scratch.tmp4)

    for (i in 0 until 8) {
        if (!dst[i].isFinite()) return
    }

    val matrix = scratch.polyMatrix
    matrix.reset()
    if (!matrix.setPolyToPoly(src, 0, dst, 0, 4)) return

    // Gently soften flat disk texture at near edge-on 3D angles while the volumetric bulge & halo shine
    val edgeFade = if (tiltDeg > 66f) {
        (1f - (tiltDeg - 66f) / 28f).coerceIn(0.45f, 1f)
    } else {
        1f
    }
    scratch.diskPaint.alpha = (224 * edgeFade).toInt().coerceIn(80, 235)
    drawContext.canvas.nativeCanvas.drawBitmap(bitmap, matrix, scratch.diskPaint)
}

private fun DrawScope.drawVolumetricGalacticCore(
    coreCenter: Offset,
    diameter: Float,
    tiltDeg: Float,
    animTime: Float,
    reduceMotion: Boolean,
) {
    val breathe = if (reduceMotion) 1f else 1f + sin(animTime.toDouble() * 0.7).toFloat() * 0.04f
    val edgeBoost = 1f + ((tiltDeg - 45f).coerceAtLeast(0f) / 40f) * 0.35f
    val coreRadius = (diameter * 0.145f * breathe * edgeBoost).coerceAtLeast(6f)
    if (!coreCenter.x.isFinite() || !coreCenter.y.isFinite()) return

    drawCircle(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0.0f to Color(0xFFFFF7E2).copy(alpha = 0.62f),
                0.24f to GalaxyCoreGold.copy(alpha = 0.42f),
                0.56f to SignalWaveLavender.copy(alpha = 0.14f),
                1.0f to Color.Transparent,
            ),
            center = coreCenter,
            radius = coreRadius,
        ),
        radius = coreRadius,
        center = coreCenter,
    )
}

private fun DrawScope.drawSpiralArms(
    arms: List<GalaxyArmGuide>,
    projection: GalaxyProjection,
    scratch: GalaxyFrameScratch,
    glowStroke: Stroke,
    coreStroke: Stroke,
) {
    val tmp = scratch.tmp4
    val path = scratch.scratchPath
    arms.forEach { arm ->
        if (arm.points.size < 2) return@forEach
        path.reset()
        arm.points.forEachIndexed { index, point ->
            projection.projectInto(point.x, point.y, point.z, tmp, 0)
            if (index == 0) path.moveTo(tmp[0], tmp[1])
            else path.lineTo(tmp[0], tmp[1])
        }
        val color = galaxyArmColor(arm.armIndex)
        drawPath(
            path = path,
            color = color.copy(alpha = 0.08f),
            style = glowStroke,
        )
        drawPath(
            path = path,
            color = color.copy(alpha = 0.20f),
            style = coreStroke,
        )
    }
}

private fun DrawScope.drawAmbientField(
    field: AmbientGalaxyField,
    projection: GalaxyProjection,
    animTime: Float,
    zoomScale: Float,
    is3DMode: Boolean,
    drawFrontHalf: Boolean,
    scratch: GalaxyFrameScratch,
) {
    val w = size.width
    val h = size.height
    val tmp = scratch.tmp4
    val baseSizePx = 1.25.dp.toPx() * zoomScale.coerceIn(0.7f, 1.6f)
    val degToRad = (PI / 180.0).toFloat()

    for (i in 0 until field.count) {
        val r = field.radius[i]
        val theta = field.baseTheta[i] + field.differentialDegPerSec[i] * animTime * degToRad
        val nx = 0.5f + cos(theta) * r
        val ny = 0.5f + sin(theta) * r
        val nz = field.z[i]

        projection.projectInto(nx, ny, nz, tmp, 0)
        val depth = tmp[2]
        if (drawFrontHalf) {
            if (depth < 0f) continue
        } else {
            if (depth >= 0f) continue
        }

        val sx = tmp[0]
        val sy = tmp[1]
        if (sx < -12f || sx > w + 12f || sy < -12f || sy > h + 12f) continue

        val persp = if (is3DMode) tmp[3].coerceIn(0.65f, 1.6f) else 1f
        val depthFade = if (is3DMode) GalaxyProjection.depthBrightness(depth) else 0.92f
        val alpha = (field.baseAlpha[i] * depthFade).coerceIn(0.08f, 0.82f)
        val radius = (baseSizePx * field.sizeFactor[i] * persp).coerceAtLeast(0.75f)
        val tint = if (i % 3 == 0) GalaxyStarWhite else galaxyArmColor(field.colorIndex[i])

        drawCircle(
            color = tint.copy(alpha = alpha * 0.28f),
            radius = radius * 2.2f,
            center = Offset(sx, sy),
        )
        drawCircle(
            color = tint.copy(alpha = alpha),
            radius = radius,
            center = Offset(sx, sy),
        )
    }
}

private fun DrawScope.drawMemoryStar(
    center: Offset,
    radius: Float,
    accent: Color,
    alpha: Float,
    spiked: Boolean,
    detailed: Boolean,
    haloScale: Float,
    spikeStrokeWidth: Float,
) {
    if (detailed) {
        drawCircle(color = accent.copy(alpha = 0.08f * alpha * haloScale), radius = radius * (1.8f + 1.6f * haloScale), center = center)
        drawCircle(color = accent.copy(alpha = 0.19f * alpha * haloScale), radius = radius * (1.45f + 0.75f * haloScale), center = center)
        drawCircle(color = accent.copy(alpha = 0.36f * alpha), radius = radius * 1.42f, center = center)
    } else {
        drawCircle(color = accent.copy(alpha = 0.16f * alpha * haloScale), radius = radius * (1.35f + 0.65f * haloScale), center = center)
    }
    if (spiked) {
        val spike = radius * 3.1f
        val spikeColor = GalaxyStarWhite.copy(alpha = 0.80f * alpha)
        drawLine(
            spikeColor,
            Offset(center.x - spike, center.y),
            Offset(center.x + spike, center.y),
            strokeWidth = spikeStrokeWidth,
            cap = StrokeCap.Round,
        )
        drawLine(
            spikeColor,
            Offset(center.x, center.y - spike),
            Offset(center.x, center.y + spike),
            strokeWidth = spikeStrokeWidth,
            cap = StrokeCap.Round,
        )
    }
    drawCircle(color = accent.copy(alpha = 0.96f * alpha), radius = radius, center = center)
    drawCircle(color = GalaxyStarWhite.copy(alpha = 0.95f * alpha), radius = radius * 0.42f, center = center)
}
