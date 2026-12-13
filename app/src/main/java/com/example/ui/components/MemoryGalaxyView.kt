package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.MemoryEntity
import com.example.ui.theme.AmberOnContainer
import com.example.ui.theme.AmberTertiary
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldOk
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.SignalStarlight
import com.example.ui.theme.SignalWaveAqua
import com.example.ui.theme.SignalWaveCobalt
import com.example.ui.theme.SignalWaveCyan
import com.example.ui.theme.SignalWaveIndigo
import com.example.ui.theme.SignalWaveLavender
import com.example.ui.visualization.GalaxyArmGuide
import com.example.ui.visualization.MemoryGalaxyData
import com.example.ui.visualization.MemoryGalaxyEdge
import com.example.ui.visualization.MemoryGalaxyEngine
import com.example.ui.visualization.MemoryGalaxyNode
import com.example.ui.visualization.TagClusterStat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private val GALAXY_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, yyyy • HH:mm").withZone(ZoneId.systemDefault())

private val GalaxyVoid = Color(0xFF060A15)
private val GalaxyCoreGold = AmberTertiary
private val GalaxyCoreCream = AmberOnContainer
private val GalaxyStarWhite = Color(0xFFF5F8FF)
private val GalaxyMist = SignalStarlight
private val GalaxyArmPalette = listOf(
    SignalWaveAqua,
    SignalWaveLavender,
    SignalWaveCyan,
    SignalWaveCobalt,
)
private val GalaxyOrbitDashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 12f))
private const val MAX_IDLE_EDGES = 150
private const val MAX_DIMMED_EDGES = 75
private const val TWO_PI_F = (2.0 * PI).toFloat()

private data class CosmicFieldStar(
    val x: Float,
    val y: Float,
    val radiusDp: Float,
    val phase: Float,
    val speed: Float,
    val brightness: Float,
    val spiked: Boolean,
    val white: Boolean,
    val colorIndex: Int,
)

private val mamaFieldStars: List<CosmicFieldStar> = buildList {
    val rng = kotlin.random.Random(0x4D414D41)
    repeat(112) { index ->
        add(
            CosmicFieldStar(
                x = rng.nextFloat(),
                y = rng.nextFloat(),
                radiusDp = if (index < 9) 1.3f + rng.nextFloat() * 0.7f else 0.35f + rng.nextFloat() * 0.85f,
                phase = rng.nextFloat() * TWO_PI_F,
                speed = 0.65f + rng.nextFloat() * 1.45f,
                brightness = 0.38f + rng.nextFloat() * 0.62f,
                spiked = index < 9,
                white = rng.nextFloat() < 0.70f,
                colorIndex = rng.nextInt(GalaxyArmPalette.size),
            )
        )
    }
}

private fun galaxyArmColor(armIndex: Int): Color =
    GalaxyArmPalette[armIndex.mod(GalaxyArmPalette.size)]

/**
 * Galaxy-inspired animated visualization of Mamma's local Room Memory Vault.
 *
 * Performance & privacy invariants:
 * - Zero network calls, zero extra dependencies, zero logging of memory contents.
 * - Animation clock (`rotationRad`, `clockSeconds`) is read strictly inside Canvas draw scopes
 *   via lambda providers so parent composables and text layouts never recompose per frame.
 * - Honors `LocalReduceMotion.current` and provides a one-tap Play/Pause orbit control.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemoryGalaxyView(
    memories: List<MemoryEntity>,
    onTogglePin: (MemoryEntity) -> Unit,
    onEditMemory: (MemoryEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current

    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    var pinnedOnly by rememberSaveable { mutableStateOf(false) }
    var selectedNodeId by rememberSaveable { mutableStateOf<String?>(null) }
    var showArmPanel by rememberSaveable { mutableStateOf(false) }
    var driftPaused by rememberSaveable { mutableStateOf(false) }

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    // Continuous draw-phase-only animation state (never read during composition)
    val rotationRadState = remember { mutableFloatStateOf(0f) }
    val clockSecondsState = remember { mutableFloatStateOf(0f) }

    val animateGalaxy = !reduceMotion && !driftPaused
    LaunchedEffect(animateGalaxy) {
        if (!animateGalaxy) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dt = ((frameNanos - lastNanos) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.06f)
                    clockSecondsState.floatValue = (clockSecondsState.floatValue + dt) % 3600f
                    // Gentle cosmic rotation (~1 full revolution every 140 seconds)
                    rotationRadState.floatValue =
                        (rotationRadState.floatValue + dt * (TWO_PI_F / 140f)) % TWO_PI_F
                }
                lastNanos = frameNanos
            }
        }
    }

    val zoomProvider = remember { { zoomScale } }
    val panProvider = remember { { panOffset } }
    val rotationProvider = remember { { rotationRadState.floatValue } }
    val clockProvider = remember { { clockSecondsState.floatValue } }

    val galaxyData: MemoryGalaxyData = remember(memories, selectedTag, pinnedOnly) {
        MemoryGalaxyEngine.buildGalaxy(
            memories = memories,
            selectedTag = selectedTag,
            pinnedOnly = pinnedOnly,
        )
    }

    val selectedNode = remember(galaxyData.nodes, selectedNodeId) {
        galaxyData.nodes.firstOrNull { it.memory.id == selectedNodeId }
    }

    val resetViewport = {
        zoomScale = 1f
        panOffset = Offset.Zero
        selectedNodeId = null
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("memory_galaxy_view"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Compact telemetry + controls bar
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = ObsidianSurface.copy(alpha = 0.92f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GalaxyStatPill("STARS", "${galaxyData.nodes.size}", SignalWaveAqua, Modifier.weight(1f))
                    GalaxyStatPill("ARCS", "${galaxyData.edges.size}", SignalWaveLavender, Modifier.weight(1f))
                    GalaxyStatPill("CORES", "${galaxyData.pinnedCount}", GalaxyCoreGold, Modifier.weight(1f))
                    GalaxyStatPill("ARMS", "${galaxyData.tagStats.size}", EmeraldOk, Modifier.weight(1f))
                }

                // Filter chip row + motion/reset controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = pinnedOnly,
                            onClick = {
                                pinnedOnly = !pinnedOnly
                                selectedNodeId = null
                            },
                            label = { Text("Cores", style = MaterialTheme.typography.labelSmall) },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (pinnedOnly) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                            },
                            modifier = Modifier.testTag("memory_galaxy_pinned_filter"),
                        )

                        if (selectedTag != null) {
                            FilterChip(
                                selected = true,
                                onClick = {
                                    selectedTag = null
                                    selectedNodeId = null
                                },
                                label = { Text("#$selectedTag ×", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("memory_galaxy_clear_tag_chip"),
                            )
                        }

                        galaxyData.tagStats.take(10).forEach { stat ->
                            if (stat.tag != selectedTag) {
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        selectedTag = stat.tag
                                        selectedNodeId = null
                                    },
                                    label = {
                                        Text(
                                            text = "#${stat.tag} (${stat.count})",
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    },
                                    modifier = Modifier.testTag("memory_galaxy_tag_${stat.tag}"),
                                )
                            }
                        }
                    }

                    if (!reduceMotion) {
                        IconButton(
                            onClick = { driftPaused = !driftPaused },
                            modifier = Modifier
                                .size(34.dp)
                                .testTag("memory_galaxy_motion_toggle"),
                        ) {
                            Icon(
                                imageVector = if (driftPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                contentDescription = if (driftPaused) "Resume galaxy orbit" else "Pause galaxy orbit",
                                tint = CyanPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    IconButton(
                        onClick = resetViewport,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("memory_galaxy_reset_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CenterFocusStrong,
                            contentDescription = "Reset galaxy view",
                            tint = CyanPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        // Cosmic spiral viewport
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        listOf(
                            SignalWaveAqua.copy(alpha = 0.75f),
                            SignalWaveLavender.copy(alpha = 0.55f),
                            GalaxyCoreGold.copy(alpha = 0.65f),
                        )
                    ),
                    shape = RoundedCornerShape(18.dp),
                )
                .background(GalaxyVoid),
        ) {
            CosmicNebulaBackdrop(
                clockProvider = clockProvider,
                reduceMotion = reduceMotion || driftPaused,
                modifier = Modifier.fillMaxSize(),
            )

            if (galaxyData.nodes.isEmpty()) {
                EmptyGalaxyState(
                    hasActiveFilter = pinnedOnly || selectedTag != null,
                    onClearFilters = {
                        pinnedOnly = false
                        selectedTag = null
                        selectedNodeId = null
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                AnimatedGalaxyCanvas(
                    galaxyData = galaxyData,
                    selectedNodeId = selectedNodeId,
                    zoomProvider = zoomProvider,
                    panProvider = panProvider,
                    rotationProvider = rotationProvider,
                    clockProvider = clockProvider,
                    onTransform = { zoomDelta, panDelta, centroid, viewport ->
                        if (
                            zoomDelta.isFinite() &&
                            panDelta.x.isFinite() && panDelta.y.isFinite() &&
                            centroid.x.isFinite() && centroid.y.isFinite() &&
                            viewport.x > 0f && viewport.y > 0f
                        ) {
                            val nextZoom = (zoomScale * zoomDelta).coerceIn(0.55f, 3.2f)
                            val (nextPanX, nextPanY) = MemoryGalaxyEngine.panAfterGesture(
                                panX = panOffset.x,
                                panY = panOffset.y,
                                zoom = zoomScale,
                                nextZoom = nextZoom,
                                centroidX = centroid.x,
                                centroidY = centroid.y,
                                panDeltaX = panDelta.x,
                                panDeltaY = panDelta.y,
                                centerX = viewport.x / 2f,
                                centerY = viewport.y / 2f,
                            )
                            if (nextPanX.isFinite() && nextPanY.isFinite()) {
                                val panLimit = max(viewport.x, viewport.y).coerceAtLeast(1f) * 0.9f * nextZoom
                                zoomScale = nextZoom
                                panOffset = Offset(
                                    x = nextPanX.coerceIn(-panLimit, panLimit),
                                    y = nextPanY.coerceIn(-panLimit, panLimit),
                                )
                            }
                        }
                    },
                    onSelectNode = { nodeId ->
                        selectedNodeId = if (selectedNodeId == nodeId) null else nodeId
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("memory_galaxy_canvas"),
                )

                SelectedStarPulseRing(
                    selectedNode = selectedNode,
                    zoomProvider = zoomProvider,
                    panProvider = panProvider,
                    rotationProvider = rotationProvider,
                    reduceMotion = reduceMotion,
                    modifier = Modifier.fillMaxSize(),
                )

                GalaxyZoomPill(
                    zoomProvider = zoomProvider,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp),
                )

                Surface(
                    color = ObsidianBg.copy(alpha = 0.80f),
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(0.5.dp, GalaxyCoreGold.copy(alpha = 0.42f)),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GalaxyLegendDot(color = GalaxyCoreGold, label = "Core")
                        GalaxyLegendDot(color = SignalWaveAqua, label = "Star")
                    }
                }
            }
        }

        // Selected Star Inspector
        AnimatedVisibility(
            visible = selectedNode != null,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            selectedNode?.let { node ->
                SelectedStarInspectorCard(
                    node = node,
                    onTogglePin = { onTogglePin(node.memory) },
                    onEdit = { onEditMemory(node.memory) },
                    onSelectTag = { tag ->
                        selectedTag = if (selectedTag == tag) null else tag
                    },
                    onDismiss = { selectedNodeId = null },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // Collapsible Tag Arm Distribution Panel
        if (galaxyData.tagStats.isNotEmpty()) {
            GalaxyTagArmPanel(
                tagStats = galaxyData.tagStats.take(5),
                selectedTag = selectedTag,
                expanded = showArmPanel,
                onToggleExpanded = { showArmPanel = !showArmPanel },
                onToggleTag = { tag ->
                    selectedTag = if (selectedTag == tag) null else tag
                    selectedNodeId = null
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun GalaxyStatPill(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = ObsidianBg.copy(alpha = 0.72f),
        border = BorderStroke(0.5.dp, accent.copy(alpha = 0.35f)),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                color = accent,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 9.sp,
            )
        }
    }
}

@Composable
private fun GalaxyZoomPill(
    zoomProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    val zoomPercent by remember(zoomProvider) {
        derivedStateOf { (zoomProvider() * 100).toInt() }
    }
    Surface(
        color = ObsidianBg.copy(alpha = 0.80f),
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(0.5.dp, SignalWaveAqua.copy(alpha = 0.42f)),
        modifier = modifier,
    ) {
        Text(
            text = "$zoomPercent%  •  Drag, pinch, tap a star",
            style = MaterialTheme.typography.labelSmall,
            color = GalaxyMist,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun GalaxyLegendDot(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = GalaxyMist,
            fontSize = 10.sp,
        )
    }
}

@Composable
private fun CosmicNebulaBackdrop(
    clockProvider: () -> Float,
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
                    colors = listOf(Color(0xFF1A2B55).copy(alpha = 0.85f), Color.Transparent),
                    center = Offset(w * 0.5f, h * 0.46f),
                    radius = (minDim * 0.82f).coerceAtLeast(1f),
                )
                val violetCenter = Offset(w * 0.22f, h * 0.24f)
                val violetRadius = (minDim * 0.46f).coerceAtLeast(1f)
                val violetNebula = Brush.radialGradient(
                    colors = listOf(SignalWaveIndigo.copy(alpha = 0.30f), Color.Transparent),
                    center = violetCenter,
                    radius = violetRadius,
                )
                val cyanCenter = Offset(w * 0.80f, h * 0.76f)
                val cyanRadius = (minDim * 0.50f).coerceAtLeast(1f)
                val cyanNebula = Brush.radialGradient(
                    colors = listOf(SignalWaveCyan.copy(alpha = 0.22f), Color.Transparent),
                    center = cyanCenter,
                    radius = cyanRadius,
                )
                val amberCenter = Offset(w * 0.74f, h * 0.22f)
                val amberRadius = (minDim * 0.34f).coerceAtLeast(1f)
                val amberNebula = Brush.radialGradient(
                    colors = listOf(GalaxyCoreGold.copy(alpha = 0.14f), Color.Transparent),
                    center = amberCenter,
                    radius = amberRadius,
                )

                onDrawBehind {
                    drawRect(GalaxyVoid)
                    drawRect(brush = centralNebula)
                    drawCircle(brush = violetNebula, radius = violetRadius, center = violetCenter)
                    drawCircle(brush = cyanNebula, radius = cyanRadius, center = cyanCenter)
                    drawCircle(brush = amberNebula, radius = amberRadius, center = amberCenter)

                    val t = if (reduceMotion) 0f else clockProvider()
                    mamaFieldStars.forEach { star ->
                        val twinkle = if (reduceMotion) {
                            0.72f
                        } else {
                            0.55f + 0.45f * sin((t * star.speed + star.phase).toDouble()).toFloat()
                        }
                        val alpha = (twinkle * star.brightness).coerceIn(0.12f, 1f)
                        val center = Offset(star.x * w, star.y * h)
                        val radius = star.radiusDp.dp.toPx()
                        val tint = if (star.white) GalaxyStarWhite else galaxyArmColor(star.colorIndex)
                        if (star.spiked) {
                            val spike = radius * 5.2f
                            val spikeColor = tint.copy(alpha = alpha * 0.72f)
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
                }
            }
        }
    )
}

@Composable
private fun SelectedStarPulseRing(
    selectedNode: MemoryGalaxyNode?,
    zoomProvider: () -> Float,
    panProvider: () -> Offset,
    rotationProvider: () -> Float,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    if (selectedNode == null) return
    val pulse = remember { Animatable(0f) }
    LaunchedEffect(selectedNode.memory.id, reduceMotion) {
        if (reduceMotion) {
            pulse.snapTo(0.45f)
            return@LaunchedEffect
        }
        while (true) {
            pulse.snapTo(0f)
            pulse.animateTo(1f, tween(durationMillis = 1700, easing = LinearEasing))
        }
    }
    val accent = if (selectedNode.memory.pinned) GalaxyCoreGold else galaxyArmColor(selectedNode.armIndex)
    val baseRadiusDp = 3.5f + selectedNode.degree.coerceAtMost(6) * 0.65f +
        if (selectedNode.memory.pinned) 1.6f else 0f

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val p = pulse.value
        if (p <= 0f) return@Canvas
        val zoom = zoomProvider()
        val pan = panProvider()
        val rot = rotationProvider()
        val (x, y) = MemoryGalaxyEngine.projectGalaxyPoint(
            normalizedX = selectedNode.normalizedX,
            normalizedY = selectedNode.normalizedY,
            width = w,
            height = h,
            zoom = zoom,
            panX = pan.x,
            panY = pan.y,
            rotationRad = rot,
        )
        val radius = baseRadiusDp.dp.toPx() * zoom.coerceIn(0.8f, 1.55f)
        drawCircle(
            color = accent.copy(alpha = (1f - p) * 0.78f),
            radius = radius + (18.dp.toPx() * p),
            center = Offset(x, y),
            style = Stroke(width = 1.6.dp.toPx()),
        )
    }
}

@Composable
private fun AnimatedGalaxyCanvas(
    galaxyData: MemoryGalaxyData,
    selectedNodeId: String?,
    zoomProvider: () -> Float,
    panProvider: () -> Offset,
    rotationProvider: () -> Float,
    clockProvider: () -> Float,
    onTransform: (zoomDelta: Float, panDelta: Offset, centroid: Offset, viewport: Offset) -> Unit,
    onSelectNode: (String?) -> Unit,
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
                            (if (nodeById[it.fromId]?.memory?.pinned == true) 1 else 0) +
                                (if (nodeById[it.toId]?.memory?.pinned == true) 1 else 0)
                        }
                        .thenBy { it.fromId }
                        .thenBy { it.toId }
                )
                .take(MAX_IDLE_EDGES)
        }
    }

    val scratchPath = remember { Path() }
    val baseHitRadiusPx = with(density) { 28.dp.toPx() }
    val latestNodes = rememberUpdatedState(galaxyData.nodes)
    val latestZoomProvider = rememberUpdatedState(zoomProvider)
    val latestPanProvider = rememberUpdatedState(panProvider)
    val latestRotationProvider = rememberUpdatedState(rotationProvider)
    val latestOnTransform = rememberUpdatedState(onTransform)
    val latestOnSelectNode = rememberUpdatedState(onSelectNode)

    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    latestOnTransform.value(
                        zoom,
                        pan,
                        centroid,
                        Offset(size.width.toFloat(), size.height.toFloat()),
                    )
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { tapOffset ->
                    val zoom = latestZoomProvider.value()
                    val pan = latestPanProvider.value()
                    val rot = latestRotationProvider.value()
                    val hitRadiusPx = baseHitRadiusPx * zoom.coerceIn(0.85f, 1.45f)
                    var bestId: String? = null
                    var bestDist = hitRadiusPx
                    val width = size.width.toFloat()
                    val height = size.height.toFloat()
                    latestNodes.value.forEach { node ->
                        val (screenX, screenY) = MemoryGalaxyEngine.projectGalaxyPoint(
                            normalizedX = node.normalizedX,
                            normalizedY = node.normalizedY,
                            width = width,
                            height = height,
                            zoom = zoom,
                            panX = pan.x,
                            panY = pan.y,
                            rotationRad = rot,
                        )
                        val dist = hypot(tapOffset.x - screenX, tapOffset.y - screenY)
                        if (dist <= bestDist) {
                            bestDist = dist
                            bestId = node.memory.id
                        }
                    }
                    latestOnSelectNode.value(bestId)
                }
            }
    ) {
        val w = size.width
        val h = size.height
        val minDim = min(w, h)
        if (w <= 0f || h <= 0f || minDim <= 0f) return@Canvas

        val zoomScale = zoomProvider()
        val panOffset = panProvider()
        val rotationRad = rotationProvider()
        val clock = clockProvider()

        val project = { nx: Float, ny: Float ->
            val (x, y) = MemoryGalaxyEngine.projectGalaxyPoint(
                normalizedX = nx,
                normalizedY = ny,
                width = w,
                height = h,
                zoom = zoomScale,
                panX = panOffset.x,
                panY = panOffset.y,
                rotationRad = rotationRad,
            )
            Offset(x, y)
        }

        val core = project(0.5f, 0.5f)
        val coreBreath = 0.94f + 0.08f * sin((clock * 1.15f).toDouble()).toFloat()
        drawGalaxyCoreAndRings(core, minDim, zoomScale, coreBreath)
        drawSpiralArms(galaxyData.arms, project, zoomScale, scratchPath)

        // Cosmic spiral dust motes
        galaxyData.dustMotes.forEach { mote ->
            val pos = project(mote.normalizedX, mote.normalizedY)
            if (pos.x in -12f..(w + 12f) && pos.y in -12f..(h + 12f)) {
                drawCircle(
                    color = galaxyArmColor(mote.armIndex).copy(alpha = mote.alpha),
                    radius = mote.radiusDp.dp.toPx() * zoomScale.coerceIn(0.7f, 1.5f),
                    center = pos,
                )
            }
        }

        val projected = HashMap<String, Offset>(galaxyData.nodes.size)
        galaxyData.nodes.forEach { node ->
            projected[node.memory.id] = project(node.normalizedX, node.normalizedY)
        }

        // Curved constellation filament arcs
        edgesToDraw.forEach { edge ->
            val p1 = projected[edge.fromId] ?: return@forEach
            val p2 = projected[edge.toId] ?: return@forEach
            val isHighlighted = selectedNodeId != null &&
                (edge.fromId == selectedNodeId || edge.toId == selectedNodeId)
            val edgeAlpha = when {
                isHighlighted -> 0.92f
                selectedNodeId != null -> 0.08f
                else -> 0.42f
            }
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
                color = accent.copy(alpha = edgeAlpha * 0.26f),
                style = Stroke(width = strokePx * 3.4f, cap = StrokeCap.Round),
            )
            drawPath(
                path = scratchPath,
                color = accent.copy(alpha = edgeAlpha),
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
        }

        val labelPadH = 4.dp.toPx()
        val labelPadV = 1.5.dp.toPx()
        val labelCorner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
        val labelGap = 4.dp.toPx()

        // Memory stars & crisp pill labels
        galaxyData.nodes.forEach { node ->
            val pos = projected[node.memory.id] ?: return@forEach
            val isSelected = node.memory.id == selectedNodeId
            val isDimmed = selectedNodeId != null && node.memory.id !in selectedNeighbors
            val shimmer = 0.88f + 0.12f * sin((clock * 1.8f + node.twinklePhase * TWO_PI_F).toDouble()).toFloat()
            val alpha = (if (isDimmed) 0.26f else 1f) * shimmer
            val accent = if (node.memory.pinned) GalaxyCoreGold else galaxyArmColor(node.armIndex)
            val baseRadius = (
                3.5f + node.degree.coerceAtMost(6) * 0.65f + if (node.memory.pinned) 1.6f else 0f
                ).dp.toPx()
            val radius = baseRadius * zoomScale.coerceIn(0.8f, 1.55f)

            drawMemoryStar(
                center = pos,
                radius = radius,
                accent = accent,
                alpha = alpha,
                spiked = node.memory.pinned || isSelected,
            )

            val layout = labelLayouts[node.memory.id]
            if (!isDimmed && layout != null) {
                val labelX = pos.x - layout.size.width / 2f
                val labelY = pos.y + radius + labelGap
                if (labelX < w && labelX + layout.size.width > 0f && labelY < h && labelY + layout.size.height > 0f) {
                    drawRoundRect(
                        color = GalaxyVoid.copy(alpha = 0.72f * alpha),
                        topLeft = Offset(labelX - labelPadH, labelY - labelPadV),
                        size = Size(
                            layout.size.width + labelPadH * 2f,
                            layout.size.height + labelPadV * 2f,
                        ),
                        cornerRadius = labelCorner,
                    )
                    drawText(
                        textLayoutResult = layout,
                        color = (if (isSelected) accent else GalaxyStarWhite).copy(alpha = alpha.coerceAtMost(1f)),
                        topLeft = Offset(labelX, labelY),
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawGalaxyCoreAndRings(
    core: Offset,
    minDim: Float,
    zoom: Float,
    coreBreath: Float,
) {
    val disk = minDim * MemoryGalaxyEngine.GALAXY_DISK_FRACTION * zoom
    val coreRadius = (disk * 0.21f * coreBreath).coerceAtLeast(1f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                GalaxyCoreCream.copy(alpha = 0.42f),
                GalaxyCoreGold.copy(alpha = 0.28f),
                SignalWaveLavender.copy(alpha = 0.14f),
                Color.Transparent,
            ),
            center = core,
            radius = coreRadius,
        ),
        radius = coreRadius,
        center = core,
    )
    drawCircle(
        color = SignalWaveAqua.copy(alpha = 0.14f),
        radius = disk * 0.40f,
        center = core,
        style = Stroke(width = 1.dp.toPx()),
    )
    drawCircle(
        color = SignalWaveLavender.copy(alpha = 0.13f),
        radius = disk * 0.27f,
        center = core,
        style = Stroke(
            width = 1.dp.toPx(),
            pathEffect = GalaxyOrbitDashEffect,
        ),
    )
    drawCircle(
        color = GalaxyCoreGold.copy(alpha = 0.12f),
        radius = disk * 0.15f,
        center = core,
        style = Stroke(width = 0.8.dp.toPx()),
    )
}

private fun DrawScope.drawSpiralArms(
    arms: List<GalaxyArmGuide>,
    project: (Float, Float) -> Offset,
    zoom: Float,
    scratchPath: Path,
) {
    val outerGlowWidth = (11.5f * zoom.coerceIn(0.75f, 1.8f)).dp.toPx()
    val midGlowWidth = (5.0f * zoom.coerceIn(0.75f, 1.8f)).dp.toPx()
    val coreWidth = 1.25.dp.toPx()
    arms.forEach { arm ->
        if (arm.points.size < 2) return@forEach
        scratchPath.reset()
        arm.points.forEachIndexed { index, point ->
            val projected = project(point.x, point.y)
            if (index == 0) scratchPath.moveTo(projected.x, projected.y)
            else scratchPath.lineTo(projected.x, projected.y)
        }
        val color = galaxyArmColor(arm.armIndex)
        drawPath(
            path = scratchPath,
            color = color.copy(alpha = 0.06f),
            style = Stroke(width = outerGlowWidth, cap = StrokeCap.Round),
        )
        drawPath(
            path = scratchPath,
            color = color.copy(alpha = 0.14f),
            style = Stroke(width = midGlowWidth, cap = StrokeCap.Round),
        )
        drawPath(
            path = scratchPath,
            color = color.copy(alpha = 0.34f),
            style = Stroke(width = coreWidth, cap = StrokeCap.Round),
        )
    }
}

private fun DrawScope.drawMemoryStar(
    center: Offset,
    radius: Float,
    accent: Color,
    alpha: Float,
    spiked: Boolean,
) {
    val clampedAlpha = alpha.coerceIn(0f, 1f)
    drawCircle(color = accent.copy(alpha = 0.09f * clampedAlpha), radius = radius * 3.8f, center = center)
    drawCircle(color = accent.copy(alpha = 0.22f * clampedAlpha), radius = radius * 2.4f, center = center)
    drawCircle(color = accent.copy(alpha = 0.42f * clampedAlpha), radius = radius * 1.55f, center = center)
    if (spiked) {
        val spike = radius * 3.6f
        val spikeColor = GalaxyStarWhite.copy(alpha = 0.84f * clampedAlpha)
        val stroke = 1.15.dp.toPx()
        drawLine(
            spikeColor,
            Offset(center.x - spike, center.y),
            Offset(center.x + spike, center.y),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            spikeColor,
            Offset(center.x, center.y - spike),
            Offset(center.x, center.y + spike),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
    drawCircle(color = accent.copy(alpha = 0.96f * clampedAlpha), radius = radius, center = center)
    drawCircle(color = GalaxyStarWhite.copy(alpha = 0.95f * clampedAlpha), radius = radius * 0.42f, center = center)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectedStarInspectorCard(
    node: MemoryGalaxyNode,
    onTogglePin: () -> Unit,
    onEdit: () -> Unit,
    onSelectTag: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = if (node.memory.pinned) GalaxyCoreGold else galaxyArmColor(node.armIndex)
    val updatedText = remember(node.memory.updatedAt) {
        GALAXY_DATE_FORMATTER.format(Instant.ofEpochMilli(node.memory.updatedAt))
    }

    Surface(
        color = ObsidianSurface.copy(alpha = 0.96f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
        modifier = modifier.testTag("memory_galaxy_inspector_card"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = node.memory.title.ifBlank { "Untitled" },
                        style = MaterialTheme.typography.titleSmall,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${node.degree} linked star(s) • $updatedText",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                IconButton(
                    onClick = onTogglePin,
                    modifier = Modifier.testTag("memory_galaxy_inspector_pin_button"),
                ) {
                    Icon(
                        imageVector = if (node.memory.pinned) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                        contentDescription = if (node.memory.pinned) "Unpin memory" else "Pin memory",
                        tint = if (node.memory.pinned) GalaxyCoreGold else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.testTag("memory_galaxy_inspector_edit_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = "Edit memory",
                        tint = CyanPrimary,
                    )
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("memory_galaxy_inspector_close_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close star inspector",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (node.memory.body.isNotBlank()) {
                Text(
                    text = node.memory.body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (node.tags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    node.tags.forEach { tag ->
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = accent.copy(alpha = 0.16f),
                            border = BorderStroke(0.5.dp, accent.copy(alpha = 0.45f)),
                            modifier = Modifier.clickable { onSelectTag(tag) },
                        ) {
                            Text(
                                text = "#$tag",
                                style = MaterialTheme.typography.labelSmall,
                                color = accent,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GalaxyTagArmPanel(
    tagStats: List<TagClusterStat>,
    selectedTag: String?,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onToggleTag: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ObsidianSurface.copy(alpha = 0.90f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpanded),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Spiral Arm Clusters (${tagStats.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = CyanPrimary,
                )
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                    contentDescription = if (expanded) "Collapse clusters" else "Expand clusters",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    tagStats.forEachIndexed { idx, stat ->
                        val armAccent = galaxyArmColor(idx)
                        val isSelected = selectedTag == stat.tag
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isSelected) armAccent.copy(alpha = 0.16f) else Color.Transparent
                                )
                                .clickable { onToggleTag(stat.tag) }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "#${stat.tag}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) armAccent else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.width(88.dp),
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(ObsidianBg),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(stat.ratio.coerceIn(0.08f, 1f))
                                        .height(7.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(armAccent.copy(alpha = 0.85f)),
                                )
                            }
                            Text(
                                text = "${stat.count}",
                                style = MaterialTheme.typography.labelSmall,
                                color = armAccent,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyGalaxyState(
    hasActiveFilter: Boolean,
    onClearFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.AutoAwesome,
                contentDescription = null,
                tint = SignalWaveAqua,
                modifier = Modifier.size(34.dp),
            )
            Text(
                text = if (hasActiveFilter) {
                    "No stars match this filter"
                } else {
                    "Mamma's Memory Galaxy is waiting for its first star"
                },
                style = MaterialTheme.typography.titleSmall,
                color = GalaxyStarWhite,
                textAlign = TextAlign.Center,
            )
            Text(
                text = if (hasActiveFilter) {
                    "Clear the active core or tag filter to see the full spiral."
                } else {
                    "Save memories with tags to form glowing spiral arms and constellations."
                },
                style = MaterialTheme.typography.bodySmall,
                color = GalaxyMist.copy(alpha = 0.85f),
                textAlign = TextAlign.Center,
            )
            if (hasActiveFilter) {
                OutlinedButton(
                    onClick = onClearFilters,
                    border = BorderStroke(1.dp, SignalWaveAqua.copy(alpha = 0.5f)),
                ) {
                    Text("Clear filters", color = SignalWaveAqua)
                }
            }
        }
    }
}
