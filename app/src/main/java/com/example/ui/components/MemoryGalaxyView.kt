package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.MemoryEntity
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.SignalWaveAqua
import com.example.ui.theme.SignalWaveLavender
import com.example.ui.visualization.MemoryGalaxyData
import com.example.ui.visualization.MemoryGalaxyEdge
import com.example.ui.visualization.MemoryGalaxyEngine
import com.example.ui.visualization.MemoryGalaxyNode
import com.example.ui.visualization.TagClusterStat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private val GALAXY_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, yyyy • HH:mm").withZone(ZoneId.systemDefault())

private const val MAX_IDLE_EDGES = 150
private const val MAX_DIMMED_EDGES = 75
private const val ORBIT_PERIOD_SECONDS = 48f
private const val ORBIT_3D_PERIOD_SECONDS = 38f
private const val DEFAULT_3D_YAW = 0.42f
private const val DEFAULT_3D_PITCH = 0.58f
private const val MIN_3D_PITCH = 0.12f
private const val MAX_3D_PITCH = 1.48f

private enum class Camera3DPreset(val label: String, val pitchRad: Float, val zoom: Float) {
    ISO("Iso", DEFAULT_3D_PITCH, 1.05f),
    EDGE("Edge", 0.17f, 1.15f),
    TOP("Top", 1.42f, 1.0f),
    CORE("Core", 0.44f, 1.85f),
}

/**
 * Galaxy-inspired animated visualization of Mamma's local Room Memory Vault.
 *
 * Performance & privacy invariants:
 * - Zero network calls, zero extra dependencies, zero logging of memory contents.
 * - Animation clock (`rotationRad`, `clockSeconds`, `bloomProgress`) and camera animatables
 *   are read strictly inside Canvas draw scopes via lambda providers so parent composables
 *   and text layouts never recompose per frame.
 * - Lifecycle-aware (pauses when backgrounded), honors `LocalReduceMotion.current`, and
 *   provides a one-tap Play/Pause orbit control plus smooth spring camera focus & reset.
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
    val lifecycleState by lifecycleOwner.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val isResumed = lifecycleState == Lifecycle.State.RESUMED
    val scope = rememberCoroutineScope()

    var is3DMode by rememberSaveable(initial3DMode) { mutableStateOf(initial3DMode) }
    var active3DPreset by rememberSaveable { mutableStateOf(Camera3DPreset.ISO.name) }
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    var pinnedOnly by rememberSaveable { mutableStateOf(false) }
    var selectedNodeId by rememberSaveable { mutableStateOf<String?>(null) }
    var showArmPanel by rememberSaveable { mutableStateOf(false) }
    var driftPaused by rememberSaveable { mutableStateOf(false) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    // Smoothly animated 2D camera state (read via providers in draw phase)
    val zoomAnim = remember { Animatable(1f) }
    val panXAnim = remember { Animatable(0f) }
    val panYAnim = remember { Animatable(0f) }

    // Smoothly animated 3D spherical camera state (read via providers in draw phase)
    val yaw3DState = remember { mutableFloatStateOf(DEFAULT_3D_YAW) }
    val pitch3DAnim = remember { Animatable(DEFAULT_3D_PITCH) }
    val zoom3DAnim = remember { Animatable(1.05f) }
    var camera3DAnimJob by remember { mutableStateOf<Job?>(null) }

    fun shortestYawDelta(fromRad: Float, toRad: Float): Float {
        var delta = (toRad - fromRad) % GALAXY_TWO_PI_F
        if (delta > PI.toFloat()) delta -= GALAXY_TWO_PI_F
        if (delta < -PI.toFloat()) delta += GALAXY_TWO_PI_F
        return delta
    }

    // Entrance & filter-change spiral bloom animation (0 -> 1)
    val bloomAnim = remember { Animatable(if (reduceMotion) 1f else 0f) }

    // Continuous draw-phase-only animation state (never read during composition)
    val rotationRadState = remember { mutableFloatStateOf(0f) }
    val clockSecondsState = remember { mutableFloatStateOf(0f) }

    val animateGalaxy = isResumed && !reduceMotion && !driftPaused
    LaunchedEffect(animateGalaxy, is3DMode) {
        if (!animateGalaxy) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dt = ((frameNanos - lastNanos) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.06f)
                    clockSecondsState.floatValue = (clockSecondsState.floatValue + dt) % 3600f
                    if (is3DMode) {
                        if (camera3DAnimJob?.isActive != true) {
                            yaw3DState.floatValue =
                                (yaw3DState.floatValue + dt * (GALAXY_TWO_PI_F / ORBIT_3D_PERIOD_SECONDS)) % GALAXY_TWO_PI_F
                        }
                    } else {
                        rotationRadState.floatValue =
                            (rotationRadState.floatValue + dt * (GALAXY_TWO_PI_F / ORBIT_PERIOD_SECONDS)) % GALAXY_TWO_PI_F
                    }
                }
                lastNanos = frameNanos
            }
        }
    }

    val galaxyData: MemoryGalaxyData = remember(memories, selectedTag, pinnedOnly) {
        MemoryGalaxyEngine.buildGalaxy(
            memories = memories,
            selectedTag = selectedTag,
            pinnedOnly = pinnedOnly,
        )
    }

    // Smooth spiral unfurl bloom whenever the galaxy opens, switches 2D/3D, or changes filters
    LaunchedEffect(is3DMode, selectedTag, pinnedOnly, galaxyData.nodes.size == 0, reduceMotion) {
        if (reduceMotion) {
            bloomAnim.snapTo(1f)
        } else {
            bloomAnim.snapTo(0f)
            bloomAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 820, easing = FastOutSlowInEasing),
            )
        }
    }

    val zoomProvider = remember { { zoomAnim.value } }
    val panProvider = remember { { Offset(panXAnim.value, panYAnim.value) } }
    val rotationProvider = remember { { rotationRadState.floatValue } }
    val yaw3DProvider = remember { { yaw3DState.floatValue } }
    val pitch3DProvider = remember { { pitch3DAnim.value } }
    val zoom3DProvider = remember { { zoom3DAnim.value } }
    val clockProvider = remember { { clockSecondsState.floatValue } }
    val bloomProvider = remember { { bloomAnim.value } }

    val selectedNode = remember(galaxyData.nodes, selectedNodeId) {
        galaxyData.nodes.firstOrNull { it.memory.id == selectedNodeId }
    }

    val apply3DPreset: (Camera3DPreset) -> Unit = { preset ->
        active3DPreset = preset.name
        camera3DAnimJob?.cancel()
        camera3DAnimJob = scope.launch {
            if (reduceMotion) {
                pitch3DAnim.snapTo(preset.pitchRad)
                zoom3DAnim.snapTo(preset.zoom)
            } else {
                val spec = spring<Float>(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                )
                launch { pitch3DAnim.animateTo(preset.pitchRad, spec) }
                launch { zoom3DAnim.animateTo(preset.zoom, spec) }
            }
        }
    }

    val smoothResetViewport: () -> Unit = {
        selectedNodeId = null
        if (is3DMode) {
            active3DPreset = Camera3DPreset.ISO.name
            camera3DAnimJob?.cancel()
            camera3DAnimJob = scope.launch {
                if (reduceMotion) {
                    yaw3DState.floatValue = DEFAULT_3D_YAW
                    pitch3DAnim.snapTo(DEFAULT_3D_PITCH)
                    zoom3DAnim.snapTo(1.05f)
                } else {
                    val spec = spring<Float>(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    )
                    val startYaw = yaw3DState.floatValue
                    val deltaYaw = shortestYawDelta(startYaw, DEFAULT_3D_YAW)
                    val yawAnim = Animatable(startYaw)
                    launch {
                        yawAnim.animateTo(startYaw + deltaYaw, spec) {
                            yaw3DState.floatValue = value
                        }
                    }
                    launch { pitch3DAnim.animateTo(DEFAULT_3D_PITCH, spec) }
                    launch { zoom3DAnim.animateTo(1.05f, spec) }
                }
            }
        } else {
            scope.launch {
                if (reduceMotion) {
                    zoomAnim.snapTo(1f)
                    panXAnim.snapTo(0f)
                    panYAnim.snapTo(0f)
                } else {
                    val spec = spring<Float>(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    )
                    launch { zoomAnim.animateTo(1f, spec) }
                    launch { panXAnim.animateTo(0f, spec) }
                    launch { panYAnim.animateTo(0f, spec) }
                }
            }
        }
    }

    val smoothFocusNode: (MemoryGalaxyNode) -> Unit = { node ->
        if (is3DMode) {
            val (lx, _, lz) = MemoryGalaxyEngine.nodeLocal3D(
                node = node,
                clockSeconds = clockSecondsState.floatValue,
                bloomProgress = 1f,
                animateDrift = !reduceMotion,
            )
            val targetYaw = MemoryGalaxyEngine.compute3DFocusYaw(
                lx = lx,
                lz = lz,
                fallbackYaw = yaw3DState.floatValue,
            )
            val targetPitch = if (node.memory.pinned) 0.44f else 0.56f
            val targetZoom = max(zoom3DAnim.value, 1.55f).coerceAtMost(2.25f)
            active3DPreset = ""
            camera3DAnimJob?.cancel()
            camera3DAnimJob = scope.launch {
                if (reduceMotion) {
                    yaw3DState.floatValue = targetYaw
                    pitch3DAnim.snapTo(targetPitch)
                    zoom3DAnim.snapTo(targetZoom)
                } else {
                    val spec = spring<Float>(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    )
                    val startYaw = yaw3DState.floatValue
                    val deltaYaw = shortestYawDelta(startYaw, targetYaw)
                    val yawAnim = Animatable(startYaw)
                    launch {
                        yawAnim.animateTo(startYaw + deltaYaw, spec) {
                            yaw3DState.floatValue = value
                        }
                    }
                    launch { pitch3DAnim.animateTo(targetPitch, spec) }
                    launch { zoom3DAnim.animateTo(targetZoom, spec) }
                }
            }
        } else if (viewportSize.width > 0 && viewportSize.height > 0) {
            val targetZoom = max(zoomAnim.value, 1.45f).coerceAtMost(2.2f)
            val (targetPanX, targetPanY) = MemoryGalaxyEngine.computeFocusPan(
                node = node,
                width = viewportSize.width.toFloat(),
                height = viewportSize.height.toFloat(),
                targetZoom = targetZoom,
                rotationRad = rotationRadState.floatValue,
                clockSeconds = clockSecondsState.floatValue,
                animateDrift = !reduceMotion,
            )
            scope.launch {
                if (reduceMotion) {
                    zoomAnim.snapTo(targetZoom)
                    panXAnim.snapTo(targetPanX)
                    panYAnim.snapTo(targetPanY)
                } else {
                    val spec = spring<Float>(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    )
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
                    GalaxyStatPill("CORES", galaxyData.pinnedCount, GalaxyCoreGold, Modifier.weight(1f))
                    GalaxyDimensionSwitcher(
                        is3DMode = is3DMode,
                        onSelect3D = { enabled ->
                            is3DMode = enabled
                            on3DModeChange?.invoke(enabled)
                        },
                    )
                }

                // Filter chip row + motion/reset controls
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

        // Cosmic spiral viewport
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
            if (is3DMode) {
                Galaxy3DCanvas(
                    galaxyData = galaxyData,
                    selectedNodeId = selectedNodeId,
                    yawProvider = yaw3DProvider,
                    pitchProvider = pitch3DProvider,
                    zoomProvider = zoom3DProvider,
                    clockProvider = clockProvider,
                    bloomProvider = bloomProvider,
                    reduceMotion = reduceMotion,
                    onOrbitGesture = { yawDeltaRad, pitchDeltaRad, zoomDelta ->
                        if (yawDeltaRad.isFinite() && pitchDeltaRad.isFinite() && zoomDelta.isFinite()) {
                            camera3DAnimJob?.cancel()
                            active3DPreset = ""
                            yaw3DState.floatValue = (yaw3DState.floatValue + yawDeltaRad) % GALAXY_TWO_PI_F
                            val nextPitch = (pitch3DAnim.value + pitchDeltaRad).coerceIn(MIN_3D_PITCH, MAX_3D_PITCH)
                            val nextZoom = (zoom3DAnim.value * zoomDelta).coerceIn(0.60f, 2.60f)
                            scope.launch {
                                pitch3DAnim.snapTo(nextPitch)
                                zoom3DAnim.snapTo(nextZoom)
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
                        .testTag("memory_galaxy_3d_canvas"),
                )

                Galaxy3DHudPill(
                    pitchProvider = pitch3DProvider,
                    zoomProvider = zoom3DProvider,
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

                Galaxy3DPresetBar(
                    activePreset = active3DPreset,
                    onSelectPreset = apply3DPreset,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp),
                )

                if (galaxyData.nodes.isEmpty()) {
                    Surface(
                        color = ObsidianBg.copy(alpha = 0.86f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.5.dp, SignalWaveAqua.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 24.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = if (pinnedOnly || selectedTag != null) {
                                    "No stars match filter — drag to orbit 3D core"
                                } else {
                                    "Save memories to populate the 3D galaxy"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = GalaxyMist,
                                textAlign = TextAlign.Center,
                            )
                            if (pinnedOnly || selectedTag != null) {
                                OutlinedButton(
                                    onClick = {
                                        pinnedOnly = false
                                        selectedTag = null
                                        selectedNodeId = null
                                    },
                                    border = BorderStroke(1.dp, SignalWaveAqua.copy(alpha = 0.5f)),
                                ) {
                                    Text("Clear filters", color = SignalWaveAqua, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            } else {
                CosmicNebulaBackdrop(
                    clockProvider = clockProvider,
                    panProvider = panProvider,
                    reduceMotion = reduceMotion,
                    modifier = Modifier.fillMaxSize(),
                )

                if (galaxyData.nodes.isEmpty()) {
                    AmbientEmptyGalaxyCanvas(
                        rotationProvider = rotationProvider,
                        clockProvider = clockProvider,
                        reduceMotion = reduceMotion,
                        modifier = Modifier.fillMaxSize(),
                    )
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
                    bloomProvider = bloomProvider,
                    reduceMotion = reduceMotion,
                    onTransform = { zoomDelta, panDelta, centroid, viewport ->
                        if (
                            zoomDelta.isFinite() &&
                            panDelta.x.isFinite() && panDelta.y.isFinite() &&
                            centroid.x.isFinite() && centroid.y.isFinite() &&
                            viewport.x > 0f && viewport.y > 0f
                        ) {
                            val currentZoom = zoomAnim.value
                            val nextZoom = (currentZoom * zoomDelta).coerceIn(0.55f, 3.2f)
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
                                val panLimit = max(viewport.x, viewport.y).coerceAtLeast(1f) * 0.9f * nextZoom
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
                        .testTag("memory_galaxy_canvas"),
                )

                SelectedStarPulseRing(
                    selectedNode = selectedNode,
                    zoomProvider = zoomProvider,
                    panProvider = panProvider,
                    rotationProvider = rotationProvider,
                    clockProvider = clockProvider,
                    bloomProvider = bloomProvider,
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
private fun AnimatedGalaxyCanvas(
    galaxyData: MemoryGalaxyData,
    selectedNodeId: String?,
    zoomProvider: () -> Float,
    panProvider: () -> Offset,
    rotationProvider: () -> Float,
    clockProvider: () -> Float,
    bloomProvider: () -> Float,
    reduceMotion: Boolean,
    onTransform: (zoomDelta: Float, panDelta: Offset, centroid: Offset, viewport: Offset) -> Unit,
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
    val latestClockProvider = rememberUpdatedState(clockProvider)
    val latestBloomProvider = rememberUpdatedState(bloomProvider)
    val latestReduceMotion = rememberUpdatedState(reduceMotion)
    val latestOnTransform = rememberUpdatedState(onTransform)
    val latestOnSelectNode = rememberUpdatedState(onSelectNode)
    val latestOnDoubleTapNode = rememberUpdatedState(onDoubleTapNode)

    fun hitTestNode(tapOffset: Offset, width: Float, height: Float): String? {
        val zoom = latestZoomProvider.value()
        val pan = latestPanProvider.value()
        val rot = latestRotationProvider.value()
        val clock = latestClockProvider.value()
        val bloom = latestBloomProvider.value()
        val animateDrift = !latestReduceMotion.value
        val hitRadiusPx = baseHitRadiusPx * zoom.coerceIn(0.85f, 1.45f)
        var bestId: String? = null
        var bestDist = hitRadiusPx
        latestNodes.value.forEach { node ->
            val (screenX, screenY) = MemoryGalaxyEngine.projectAnimatedNode(
                node = node,
                width = width,
                height = height,
                zoom = zoom,
                panX = pan.x,
                panY = pan.y,
                rotationRad = rot,
                clockSeconds = clock,
                bloomProgress = bloom,
                animateDrift = animateDrift,
            )
            val dist = hypot(tapOffset.x - screenX, tapOffset.y - screenY)
            if (dist <= bestDist) {
                bestDist = dist
                bestId = node.memory.id
            }
        }
        return bestId
    }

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
                detectTapGestures(
                    onTap = { tapOffset ->
                        val hitId = hitTestNode(tapOffset, size.width.toFloat(), size.height.toFloat())
                        latestOnSelectNode.value(hitId)
                    },
                    onDoubleTap = { tapOffset ->
                        val hitId = hitTestNode(tapOffset, size.width.toFloat(), size.height.toFloat())
                        latestOnDoubleTapNode.value(hitId)
                    },
                )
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
        val bloom = bloomProvider()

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
        val coreBreath = if (reduceMotion) {
            1f
        } else {
            0.92f + 0.14f * sin((clock * 1.55f).toDouble()).toFloat()
        }

        drawGalaxyCoreAndRings(
            core = core,
            minDim = minDim,
            zoom = zoomScale,
            coreBreath = coreBreath,
            clock = clock,
            reduceMotion = reduceMotion,
        )
        drawSpiralArms(
            arms = galaxyData.arms,
            project = project,
            zoom = zoomScale,
            clock = clock,
            bloom = bloom,
            reduceMotion = reduceMotion,
            scratchPath = scratchPath,
        )
        drawDustMotes(
            motes = galaxyData.dustMotes,
            project = project,
            width = w,
            height = h,
            zoom = zoomScale,
            clock = clock,
            bloom = bloom,
            reduceMotion = reduceMotion,
        )

        val projected = HashMap<String, Offset>(galaxyData.nodes.size)
        galaxyData.nodes.forEach { node ->
            val (x, y) = MemoryGalaxyEngine.projectAnimatedNode(
                node = node,
                width = w,
                height = h,
                zoom = zoomScale,
                panX = panOffset.x,
                panY = panOffset.y,
                rotationRad = rotationRad,
                clockSeconds = clock,
                bloomProgress = bloom,
                animateDrift = !reduceMotion,
            )
            projected[node.memory.id] = Offset(x, y)
        }

        drawConstellationEdges(
            edges = edgesToDraw,
            projected = projected,
            nodeById = nodeById,
            selectedNodeId = selectedNodeId,
            core = core,
            clock = clock,
            bloom = bloom,
            reduceMotion = reduceMotion,
            scratchPath = scratchPath,
        )

        val labelPadH = 4.dp.toPx()
        val labelPadV = 1.5.dp.toPx()
        val labelCorner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
        val labelGap = 4.dp.toPx()
        val labelBloomAlpha = ((bloom - 0.35f) / 0.65f).coerceIn(0f, 1f)

        // Alive memory stars & crisp pill labels
        galaxyData.nodes.forEach { node ->
            val pos = projected[node.memory.id] ?: return@forEach
            val isSelected = node.memory.id == selectedNodeId
            val isDimmed = selectedNodeId != null && node.memory.id !in selectedNeighbors
            val shimmer = if (reduceMotion) {
                1f
            } else {
                0.82f + 0.18f * sin((clock * 2.2f + node.twinklePhase * GALAXY_TWO_PI_F).toDouble()).toFloat()
            }
            val haloBreath = if (reduceMotion) {
                1f
            } else {
                0.90f + 0.22f * sin((clock * 1.45f + node.twinklePhase * GALAXY_TWO_PI_F).toDouble()).toFloat()
            }
            val flareAngleRad = if (reduceMotion) {
                0f
            } else {
                clock * (if (isSelected) 0.85f else 0.35f) + node.twinklePhase * GALAXY_TWO_PI_F
            }
            val alpha = (if (isDimmed) 0.26f else 1f) * shimmer * bloom.coerceIn(0.2f, 1f)
            val accent = if (node.memory.pinned) GalaxyCoreGold else galaxyArmColor(node.armIndex)
            val baseRadius = (
                3.8f + node.degree.coerceAtMost(6) * 0.65f + if (node.memory.pinned) 1.7f else 0f
                ).dp.toPx()
            val radius = baseRadius * zoomScale.coerceIn(0.8f, 1.55f) * (0.65f + 0.35f * bloom)

            drawMemoryStar(
                center = pos,
                radius = radius,
                accent = accent,
                alpha = alpha,
                spiked = node.memory.pinned || isSelected,
                flareAngleRad = flareAngleRad,
                haloBreath = haloBreath,
            )

            val layout = labelLayouts[node.memory.id]
            if (!isDimmed && layout != null && labelBloomAlpha > 0.05f) {
                val labelAlpha = (alpha * labelBloomAlpha).coerceIn(0f, 1f)
                val labelX = pos.x - layout.size.width / 2f
                val labelY = pos.y + radius + labelGap
                if (labelX < w && labelX + layout.size.width > 0f && labelY < h && labelY + layout.size.height > 0f) {
                    drawRoundRect(
                        color = GalaxyVoid.copy(alpha = 0.72f * labelAlpha),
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
private fun Galaxy3DHudPill(
    pitchProvider: () -> Float,
    zoomProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    val hudText by remember(pitchProvider, zoomProvider) {
        derivedStateOf {
            val tiltDeg = (pitchProvider() * (180.0 / PI)).roundToInt()
            val zoomPct = (zoomProvider() * 100f).roundToInt()
            "3D • ${tiltDeg}° tilt • ${zoomPct}% • Drag to orbit"
        }
    }
    Surface(
        color = ObsidianBg.copy(alpha = 0.80f),
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(0.5.dp, SignalWaveAqua.copy(alpha = 0.55f)),
        modifier = modifier.testTag("memory_galaxy_3d_hud"),
    ) {
        Text(
            text = hudText,
            style = MaterialTheme.typography.labelSmall,
            color = SignalWaveAqua,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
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
                        color = if (isSelected) GalaxyStarWhite else GalaxyMist.copy(alpha = 0.78f),
                    )
                }
            }
        }
    }
}

