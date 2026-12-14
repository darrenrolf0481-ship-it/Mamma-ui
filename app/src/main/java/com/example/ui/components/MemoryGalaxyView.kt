package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.data.local.MemoryEntity
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.SignalWaveAqua
import com.example.ui.theme.SignalWaveLavender
import com.example.ui.visualization.GalaxyProjection
import com.example.ui.visualization.MemoryGalaxyData
import com.example.ui.visualization.MemoryGalaxyEngine
import com.example.ui.visualization.MemoryGalaxyNode
import com.example.ui.visualization.TagClusterStat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

private val GALAXY_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, yyyy • HH:mm").withZone(ZoneId.systemDefault())

private enum class Camera3DPreset(val label: String, val tiltDegrees: Float, val zoom: Float) {
    ISO("Iso", GalaxyProjection.DEFAULT_TILT_DEGREES, 0.92f),
    EDGE("Edge", 78f, 0.84f),
    TOP("Top", 16f, 0.90f),
    CORE("Core", 44f, 1.75f),
}

/**
 * Interactive 2D & 3D slow-spiraling Memory Galaxy visualization for Mamma's local Room Memory Vault.
 *
 * Designed to scale smoothly to hundreds (500–1,000+) of memories at 60fps:
 * - Off-main-thread layout via [produceState] on [Dispatchers.Default]
 * - Zero Compose recompositions during animation (all camera/swirl states read inside Canvas draw)
 * - Lifecycle-aware slow galactic rotation (`repeatOnLifecycle(STARTED)`), honoring [LocalReduceMotion]
 * - Unified 2D face-on slow spiraling orbit and 3D tilted perspective orbit with high-res spiral
 *   nebula textures, 260 ambient Keplerian dust motes, volumetric core, LOD stars, and overlap-culled labels
 * - Zero network calls, zero extra dependencies, zero logging of memory contents.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemoryGalaxyView(
    memories: List<MemoryEntity>,
    onTogglePin: (MemoryEntity) -> Unit,
    onEditMemory: (MemoryEntity) -> Unit,
    modifier: Modifier = Modifier,
    initial3DMode: Boolean = false,
    on3DModeChange: ((Boolean) -> Unit)? = null,
) {
    val reduceMotion = LocalReduceMotion.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var is3DMode by rememberSaveable(initial3DMode) { mutableStateOf(initial3DMode) }
    var active3DPreset by rememberSaveable { mutableStateOf(Camera3DPreset.ISO.name) }
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    var pinnedOnly by rememberSaveable { mutableStateOf(false) }
    var selectedNodeId by rememberSaveable { mutableStateOf<String?>(null) }
    var showArmPanel by rememberSaveable { mutableStateOf(false) }
    var driftPaused by rememberSaveable { mutableStateOf(false) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    // Camera & animation states read strictly inside Canvas draw / derivedStateOf (zero recompositions)
    val zoomAnim = remember { Animatable(0.92f) }
    val panXAnim = remember { Animatable(0f) }
    val panYAnim = remember { Animatable(0f) }
    val tiltDegAnim = remember { Animatable(GalaxyProjection.DEFAULT_TILT_DEGREES) }
    val orbitYawDegState = remember { mutableFloatStateOf(0f) }
    val animTimeSecState = remember { mutableFloatStateOf(0f) }
    var cameraAnimJob by remember { mutableStateOf<Job?>(null) }

    fun shortestDegreeDelta(fromDeg: Float, toDeg: Float): Float {
        var delta = (toDeg - fromDeg) % 360f
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        return delta
    }

    // Lifecycle-aware continuous slow galactic swirl (pauses cleanly in background or when paused)
    val isSwirling = !reduceMotion && !driftPaused
    LaunchedEffect(isSwirling, lifecycleOwner) {
        if (!isSwirling) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var lastNanos = 0L
            while (true) {
                withFrameNanos { nowNanos ->
                    if (lastNanos != 0L) {
                        val dt = ((nowNanos - lastNanos) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.05f)
                        animTimeSecState.floatValue += dt
                    }
                    lastNanos = nowNanos
                }
            }
        }
    }

    // Build 2D/3D spiral galaxy layout off the main thread so 500–1,000+ memories never jank the UI
    val galaxyState by produceState<MemoryGalaxyData?>(
        initialValue = null,
        key1 = memories,
        key2 = selectedTag,
        key3 = pinnedOnly,
    ) {
        value = withContext(Dispatchers.Default) {
            MemoryGalaxyEngine.buildGalaxy(
                memories = memories,
                selectedTag = selectedTag,
                pinnedOnly = pinnedOnly,
            )
        }
    }
    val galaxyData = galaxyState ?: MemoryGalaxyData(
        nodes = emptyList(),
        edges = emptyList(),
        tagStats = emptyList(),
        totalMemoryCount = memories.size,
        pinnedCount = 0,
        arms = emptyList(),
        visiblePinnedCount = 0,
        armCount = 2,
    )

    val zoomProvider = remember { { zoomAnim.value } }
    val panProvider = remember { { Offset(panXAnim.value, panYAnim.value) } }
    val tiltProvider = remember { { tiltDegAnim.value } }
    val orbitYawProvider = remember { { orbitYawDegState.floatValue } }
    val animTimeProvider = remember { { animTimeSecState.floatValue } }

    val selectedNode = remember(galaxyData.nodes, selectedNodeId) {
        galaxyData.nodes.firstOrNull { it.memory.id == selectedNodeId }
    }

    val apply3DPreset: (Camera3DPreset) -> Unit = { preset ->
        active3DPreset = preset.name
        cameraAnimJob?.cancel()
        cameraAnimJob = scope.launch {
            if (reduceMotion) {
                tiltDegAnim.snapTo(preset.tiltDegrees)
                zoomAnim.snapTo(preset.zoom)
                panXAnim.snapTo(0f)
                panYAnim.snapTo(0f)
            } else {
                val spec = spring<Float>(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                )
                launch { tiltDegAnim.animateTo(preset.tiltDegrees, spec) }
                launch { zoomAnim.animateTo(preset.zoom, spec) }
                launch { panXAnim.animateTo(0f, spec) }
                launch { panYAnim.animateTo(0f, spec) }
            }
        }
    }

    val smoothResetViewport: () -> Unit = {
        selectedNodeId = null
        active3DPreset = Camera3DPreset.ISO.name
        cameraAnimJob?.cancel()
        cameraAnimJob = scope.launch {
            if (reduceMotion) {
                zoomAnim.snapTo(0.92f)
                panXAnim.snapTo(0f)
                panYAnim.snapTo(0f)
                tiltDegAnim.snapTo(GalaxyProjection.DEFAULT_TILT_DEGREES)
                orbitYawDegState.floatValue = 0f
            } else {
                val spec = spring<Float>(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                )
                val startYaw = orbitYawDegState.floatValue
                val deltaYaw = shortestDegreeDelta(startYaw, 0f)
                val yawAnim = Animatable(startYaw)
                launch {
                    yawAnim.animateTo(startYaw + deltaYaw, spec) {
                        orbitYawDegState.floatValue = value
                    }
                }
                launch { zoomAnim.animateTo(0.92f, spec) }
                launch { panXAnim.animateTo(0f, spec) }
                launch { panYAnim.animateTo(0f, spec) }
                launch { tiltDegAnim.animateTo(GalaxyProjection.DEFAULT_TILT_DEGREES, spec) }
            }
        }
    }

    val smoothFocusNode: (MemoryGalaxyNode) -> Unit = { node ->
        if (viewportSize.width > 0 && viewportSize.height > 0) {
            val w = viewportSize.width.toFloat()
            val h = viewportSize.height.toFloat()
            val targetZoom = max(zoomAnim.value, 1.55f).coerceAtMost(2.35f)
            val animTime = animTimeSecState.floatValue
            val targetTilt = if (node.memory.pinned) 44f else 54f
            val targetYaw = if (is3DMode) {
                GalaxyProjection.computeFocusOrbitYawDegrees(
                    node = node,
                    timeSeconds = animTime,
                    fallbackYawDegrees = orbitYawDegState.floatValue,
                )
            } else {
                orbitYawDegState.floatValue
            }
            val targetSwirlDeg = GalaxyProjection.swirlAngleDegrees(animTime, targetYaw)
            val (targetPanX, targetPanY) = GalaxyProjection.computeFocusPan(
                node = node,
                width = w,
                height = h,
                targetZoom = targetZoom,
                rotationDegrees = targetSwirlDeg,
                is3DMode = is3DMode,
                tiltDegrees = targetTilt,
                timeSeconds = animTime,
                animateDrift = !reduceMotion,
            )

            active3DPreset = ""
            cameraAnimJob?.cancel()
            cameraAnimJob = scope.launch {
                if (reduceMotion) {
                    if (is3DMode) {
                        orbitYawDegState.floatValue = targetYaw
                        tiltDegAnim.snapTo(targetTilt)
                    }
                    zoomAnim.snapTo(targetZoom)
                    panXAnim.snapTo(targetPanX)
                    panYAnim.snapTo(targetPanY)
                } else {
                    val spec = spring<Float>(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    )
                    if (is3DMode) {
                        val startYaw = orbitYawDegState.floatValue
                        val deltaYaw = shortestDegreeDelta(startYaw, targetYaw)
                        val yawAnim = Animatable(startYaw)
                        launch {
                            yawAnim.animateTo(startYaw + deltaYaw, spec) {
                                orbitYawDegState.floatValue = value
                            }
                        }
                        launch { tiltDegAnim.animateTo(targetTilt, spec) }
                    }
                    launch { zoomAnim.animateTo(targetZoom, spec) }
                    launch { panXAnim.animateTo(targetPanX, spec) }
                    launch { panYAnim.animateTo(targetPanY, spec) }
                }
            }
        }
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
                    GalaxyStatPill("STARS", galaxyData.nodes.size, SignalWaveAqua, Modifier.weight(1f))
                    GalaxyStatPill("ARCS", galaxyData.edges.size, SignalWaveLavender, Modifier.weight(1f))
                    GalaxyStatPill("CORES", galaxyData.visiblePinnedCount, GalaxyCoreGold, Modifier.weight(1f))
                    GalaxyDimensionSwitcher(
                        is3DMode = is3DMode,
                        onSelect3D = { enabled ->
                            is3DMode = enabled
                            on3DModeChange?.invoke(enabled)
                        },
                    )
                }

                // Filter chip row + play/pause swirl + reset controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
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

                        galaxyData.tagStats.take(12).forEach { stat ->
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
                                .minimumInteractiveComponentSize()
                                .size(40.dp)
                                .testTag("memory_galaxy_motion_toggle"),
                        ) {
                            Icon(
                                imageVector = if (driftPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                contentDescription = if (driftPaused) "Resume galaxy orbit" else "Pause galaxy orbit",
                                tint = if (driftPaused) MaterialTheme.colorScheme.onSurfaceVariant else CyanPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    IconButton(
                        onClick = smoothResetViewport,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(40.dp)
                            .testTag("memory_galaxy_reset_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CenterFocusStrong,
                            contentDescription = "Reset galaxy view",
                            tint = CyanPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        // Cosmic slow-spiraling 2D / 3D galaxy viewport
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { viewportSize = it }
                .clip(RoundedCornerShape(18.dp))
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        listOf(
                            SignalWaveAqua.copy(alpha = 0.78f),
                            SignalWaveLavender.copy(alpha = 0.58f),
                            GalaxyCoreGold.copy(alpha = 0.68f),
                        )
                    ),
                    shape = RoundedCornerShape(18.dp),
                )
                .background(GalaxyVoid),
        ) {
            GalaxyBackdrop(Modifier.fillMaxSize())

            GalaxySwirlCanvas(
                galaxyData = galaxyData,
                is3DMode = is3DMode,
                selectedNodeId = selectedNodeId,
                zoomProvider = zoomProvider,
                panProvider = panProvider,
                tiltProvider = tiltProvider,
                orbitYawProvider = orbitYawProvider,
                animTimeProvider = animTimeProvider,
                reduceMotion = reduceMotion,
                onOrbitDrag = { dx, dy ->
                    if (dx.isFinite() && dy.isFinite()) {
                        cameraAnimJob?.cancel()
                        active3DPreset = ""
                        orbitYawDegState.floatValue = (orbitYawDegState.floatValue + dx * 0.28f) % 360f
                        val nextTilt = (tiltDegAnim.value - dy * 0.24f)
                            .coerceIn(GalaxyProjection.MIN_TILT_DEGREES, GalaxyProjection.MAX_TILT_DEGREES)
                        scope.launch {
                            tiltDegAnim.snapTo(nextTilt)
                        }
                    }
                },
                onPinchPan = { zoomDelta, panDelta, centroid, viewport ->
                    if (
                        zoomDelta.isFinite() &&
                        panDelta.x.isFinite() && panDelta.y.isFinite() &&
                        centroid.x.isFinite() && centroid.y.isFinite() &&
                        viewport.x > 0f && viewport.y > 0f
                    ) {
                        cameraAnimJob?.cancel()
                        val currentZoom = zoomAnim.value
                        val nextZoom = (currentZoom * zoomDelta).coerceIn(0.45f, 4.2f)
                        val (nextPanX, nextPanY) = MemoryGalaxyEngine.panAfterGesture(
                            panX = panXAnim.value,
                            panY = panYAnim.value,
                            zoom = currentZoom,
                            nextZoom = nextZoom,
                            centroidX = centroid.x,
                            centroidY = centroid.y,
                            panDeltaX = panDelta.x,
                            panDeltaY = panDelta.y,
                            centerX = viewport.x / 2f,
                            centerY = viewport.y / 2f,
                        )
                        if (nextPanX.isFinite() && nextPanY.isFinite()) {
                            val panLimit = max(viewport.x, viewport.y).coerceAtLeast(1f) * 0.95f * nextZoom
                            val clampedX = nextPanX.coerceIn(-panLimit, panLimit)
                            val clampedY = nextPanY.coerceIn(-panLimit, panLimit)
                            scope.launch {
                                zoomAnim.snapTo(nextZoom)
                                panXAnim.snapTo(clampedX)
                                panYAnim.snapTo(clampedY)
                            }
                        }
                    }
                },
                onSelectNode = { nodeId ->
                    selectedNodeId = if (selectedNodeId == nodeId) null else nodeId
                },
                onDoubleTapNode = { nodeId ->
                    val node = galaxyData.nodes.firstOrNull { it.memory.id == nodeId }
                    if (node != null) {
                        selectedNodeId = node.memory.id
                        smoothFocusNode(node)
                    } else {
                        smoothResetViewport()
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(if (is3DMode) "memory_galaxy_3d_canvas" else "memory_galaxy_canvas"),
            )

            GalaxyHudPill(
                is3DMode = is3DMode,
                tiltProvider = tiltProvider,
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
                    GalaxyLegendDot(color = GalaxyStarWhite, label = "Star")
                }
            }

            if (is3DMode) {
                Galaxy3DPresetBar(
                    activePreset = active3DPreset,
                    onSelectPreset = apply3DPreset,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp),
                )
            }

            if (galaxyState != null && galaxyData.nodes.isEmpty()) {
                EmptyGalaxyState(
                    hasActiveFilter = pinnedOnly || selectedTag != null,
                    is3DMode = is3DMode,
                    onClearFilters = {
                        pinnedOnly = false
                        selectedTag = null
                        selectedNodeId = null
                    },
                    modifier = Modifier.align(Alignment.Center),
                )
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
                    onFocus = { smoothFocusNode(node) },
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
    value: Int,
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
            AnimatedContent(
                targetState = value,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                label = "galaxy_stat_$label",
            ) { animatedValue ->
                Text(
                    text = "$animatedValue",
                    style = MaterialTheme.typography.titleSmall,
                    color = accent,
                )
            }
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
private fun GalaxyHudPill(
    is3DMode: Boolean,
    tiltProvider: () -> Float,
    zoomProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    val hudText by remember(is3DMode, tiltProvider, zoomProvider) {
        derivedStateOf {
            val zoomPct = (zoomProvider() * 100f).roundToInt()
            if (is3DMode) {
                val tiltDeg = tiltProvider().roundToInt()
                "3D ${tiltDeg}° • ${zoomPct}% • Drag to orbit · Pinch"
            } else {
                "2D • ${zoomPct}% • Drag to pan · Pinch"
            }
        }
    }
    Surface(
        color = ObsidianBg.copy(alpha = 0.80f),
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(0.5.dp, SignalWaveAqua.copy(alpha = 0.48f)),
        modifier = modifier.testTag(if (is3DMode) "memory_galaxy_3d_hud" else "memory_galaxy_2d_hud"),
    ) {
        Text(
            text = hudText,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectedStarInspectorCard(
    node: MemoryGalaxyNode,
    onTogglePin: () -> Unit,
    onEdit: () -> Unit,
    onFocus: () -> Unit,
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
                    onClick = onFocus,
                    modifier = Modifier.testTag("memory_galaxy_inspector_focus_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.CenterFocusStrong,
                        contentDescription = "Center star in galaxy",
                        tint = accent,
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
                        val animatedFill by animateFloatAsState(
                            targetValue = if (expanded) stat.ratio.coerceIn(0.08f, 1f) else 0.05f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioLowBouncy,
                                stiffness = Spring.StiffnessLow,
                            ),
                            label = "galaxy_arm_bar_${stat.tag}",
                        )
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
                                        .fillMaxWidth(animatedFill)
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
    is3DMode: Boolean,
    onClearFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = ObsidianBg.copy(alpha = 0.84f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(0.75.dp, SignalWaveAqua.copy(alpha = 0.42f)),
        modifier = modifier.padding(horizontal = 24.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.AutoAwesome,
                contentDescription = null,
                tint = SignalWaveAqua,
                modifier = Modifier.size(28.dp),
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
                } else if (is3DMode) {
                    "Save memories with tags to populate the slowly orbiting 3D spiral."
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

@Composable
private fun GalaxyDimensionSwitcher(
    is3DMode: Boolean,
    onSelect3D: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = ObsidianBg.copy(alpha = 0.92f),
        border = BorderStroke(
            width = 1.dp,
            color = if (is3DMode) SignalWaveAqua.copy(alpha = 0.72f) else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = modifier.testTag("memory_galaxy_dimension_switcher"),
    ) {
        Row(
            modifier = Modifier.padding(2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (!is3DMode) SignalWaveLavender.copy(alpha = 0.28f) else Color.Transparent)
                    .clickable { onSelect3D(false) }
                    .padding(horizontal = 10.dp, vertical = 7.dp)
                    .testTag("memory_galaxy_2d_button"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "2D",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (!is3DMode) GalaxyStarWhite else GalaxyMist.copy(alpha = 0.65f),
                )
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (is3DMode) SignalWaveAqua.copy(alpha = 0.28f) else Color.Transparent)
                    .clickable { onSelect3D(true) }
                    .padding(horizontal = 10.dp, vertical = 7.dp)
                    .testTag("memory_galaxy_3d_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.ViewInAr,
                    contentDescription = "3D Galaxy mode",
                    tint = if (is3DMode) SignalWaveAqua else GalaxyMist.copy(alpha = 0.65f),
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = "3D",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (is3DMode) GalaxyStarWhite else GalaxyMist.copy(alpha = 0.65f),
                )
            }
        }
    }
}

@Composable
private fun Galaxy3DPresetBar(
    activePreset: String,
    onSelectPreset: (Camera3DPreset) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = ObsidianBg.copy(alpha = 0.84f),
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(0.75.dp, SignalWaveAqua.copy(alpha = 0.45f)),
        modifier = modifier.testTag("memory_galaxy_3d_presets"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Camera3DPreset.entries.forEach { preset ->
                val isSelected = activePreset == preset.name
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (isSelected) SignalWaveAqua.copy(alpha = 0.28f) else Color.Transparent)
                        .clickable { onSelectPreset(preset) }
                        .padding(horizontal = 11.dp, vertical = 5.dp)
                        .testTag("memory_galaxy_3d_preset_${preset.label.lowercase()}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = preset.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isSelected) GalaxyStarWhite else GalaxyMist.copy(alpha = 0.72f),
                    )
                }
            }
        }
    }
}
