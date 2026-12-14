package com.example.ui.visualization

import com.example.data.local.MemoryEntity
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class MemoryGalaxyNode(
    val memory: MemoryEntity,
    val tags: List<String>,
    val normalizedX: Float, // [0.10f..0.90f]
    val normalizedY: Float, // [0.10f..0.90f]
    val degree: Int,
    val armIndex: Int = 0,
    val normalizedZ: Float = 0f,      // 3D galactic altitude [-0.14f..+0.14f]
    val radialFraction: Float = 0.5f, // 0f = galactic core, 1f = outer rim
    val phaseOffset: Float = 0f,      // deterministic [0..2π) phase for twinkle & epicyclic drift
)

/** A point in the galaxy's normalized 3D disk, centered at (0.5, 0.5, 0). */
data class GalaxyPoint(val x: Float, val y: Float, val z: Float = 0f)

/** Ideal logarithmic spiral curve for one tag arm, before star overlap nudging. */
data class GalaxyArmGuide(
    val armIndex: Int,
    val tag: String?,
    val points: List<GalaxyPoint>,
)

data class MemoryGalaxyEdge(
    val fromId: String,
    val toId: String,
    val sharedTags: List<String>,
) {
    val weight: Int get() = sharedTags.size
}

data class TagClusterStat(
    val tag: String,
    val count: Int,
    val ratio: Float,
)

data class MemoryGalaxyData(
    val nodes: List<MemoryGalaxyNode>,
    val edges: List<MemoryGalaxyEdge>,
    val tagStats: List<TagClusterStat>,
    val totalMemoryCount: Int,
    val pinnedCount: Int,
    val arms: List<GalaxyArmGuide> = emptyList(),
    val visiblePinnedCount: Int = pinnedCount,
    val armCount: Int = arms.size.coerceIn(2, 4),
)

/**
 * Structure-of-arrays container for lightweight 3D ambient cosmic star/dust particles
 * that swirl differentially around the galactic core alongside memory stars.
 */
class AmbientGalaxyField(
    val count: Int,
    val radius: FloatArray,
    val baseTheta: FloatArray,
    val z: FloatArray,
    val sizeFactor: FloatArray,
    val colorIndex: IntArray,
    val differentialDegPerSec: FloatArray,
    val baseAlpha: FloatArray,
)

/**
 * Pure, deterministic in-memory 2D & 3D spiral galaxy layout engine for Mamma's Memory Vault.
 * Scales cleanly from 1 to 1,000+ memories in milliseconds with O(N) spatial-grid separation
 * and bounded inverted-index constellation edge construction.
 * Zero Android dependencies, zero disk I/O, zero logging of memory contents.
 */
object MemoryGalaxyEngine {

    /** Outer dust fades to black; memory stars stay within ~0.39 of the galactic center. */
    const val GALAXY_DISK_FRACTION = 1.2f

    private const val MAX_ARMS = 4
    private const val BOUND_MIN = 0.10
    private const val BOUND_MAX = 0.90
    private const val MAX_Z = 0.14
    private const val EXACT_PAIRWISE_THRESHOLD = 40
    private const val LARGE_BUCKET_THRESHOLD = 32
    private const val MAX_EDGES_PER_NODE = 6
    private const val MAX_TOTAL_EDGES = 480

    fun parseTags(rawTags: String): List<String> {
        if (rawTags.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        rawTags.split(",").forEach { part ->
            val normalized = part.trim().lowercase()
            if (normalized.isNotEmpty()) {
                seen.add(normalized)
            }
        }
        return seen.toList()
    }

    fun buildGalaxy(
        memories: List<MemoryEntity>,
        selectedTag: String? = null,
        pinnedOnly: Boolean = false,
        searchQuery: String = "",
    ): MemoryGalaxyData {
        // Compute global tag distribution across all memories (for filter chips & arm panel)
        val tagCounts = HashMap<String, Int>()
        val parsedById = HashMap<String, List<String>>(memories.size)
        var totalPinned = 0

        memories.forEach { mem ->
            if (mem.pinned) totalPinned++
            val tags = parseTags(mem.tags)
            parsedById[mem.id] = tags
            tags.forEach { tag ->
                tagCounts[tag] = (tagCounts[tag] ?: 0) + 1
            }
        }

        val maxTagCount = tagCounts.values.maxOrNull()?.coerceAtLeast(1) ?: 1
        val tagStats = tagCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { (tag, count) ->
                TagClusterStat(
                    tag = tag,
                    count = count,
                    ratio = count.toFloat() / maxTagCount.toFloat(),
                )
            }

        val normalizedSelectedTag = selectedTag?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val normalizedQuery = searchQuery.trim().lowercase()

        val visibleMemories = memories
            .filter { mem ->
                val pinOk = !pinnedOnly || mem.pinned
                val tagOk = normalizedSelectedTag == null ||
                    (parsedById[mem.id]?.contains(normalizedSelectedTag) == true)
                val queryOk = normalizedQuery.isEmpty() ||
                    mem.title.lowercase().contains(normalizedQuery) ||
                    mem.body.lowercase().contains(normalizedQuery) ||
                    mem.tags.lowercase().contains(normalizedQuery)
                pinOk && tagOk && queryOk
            }
            .sortedWith(
                compareByDescending<MemoryEntity> { it.pinned }
                    .thenByDescending { it.updatedAt }
                    .thenBy { it.id }
            )

        if (visibleMemories.isEmpty()) {
            return MemoryGalaxyData(
                nodes = emptyList(),
                edges = emptyList(),
                tagStats = tagStats,
                totalMemoryCount = memories.size,
                pinnedCount = totalPinned,
                arms = emptyList(),
                visiblePinnedCount = 0,
                armCount = 2,
            )
        }

        val visiblePinned = visibleMemories.count { it.pinned }
        val n = visibleMemories.size
        val xs = DoubleArray(n)
        val ys = DoubleArray(n)
        val zs = DoubleArray(n)
        val armOf = IntArray(n)
        val radialFractions = FloatArray(n)
        val phases = FloatArray(n)
        val arms: List<GalaxyArmGuide>
        val armCount: Int

        if (n == 1) {
            xs[0] = 0.5
            ys[0] = 0.5
            zs[0] = 0.0
            radialFractions[0] = 0f
            phases[0] = (stableUnitHash(visibleMemories[0].id, 17L) * 2.0 * PI).toFloat()
            arms = emptyList()
            armCount = 2
        } else {
            val visibleTagCounts = HashMap<String, Int>()
            visibleMemories.forEach { mem ->
                parsedById[mem.id].orEmpty().forEach { tag ->
                    visibleTagCounts[tag] = (visibleTagCounts[tag] ?: 0) + 1
                }
            }
            val armTags = visibleMemories
                .mapNotNull { dominantTag(parsedById[it.id].orEmpty(), tagCounts, visibleTagCounts, n) }
                .distinct()
                .sortedWith(compareByDescending<String> { visibleTagCounts[it] ?: 0 }.thenBy { it })
            armCount = when {
                armTags.isEmpty() -> 2
                armTags.size == 1 -> 2
                else -> min(MAX_ARMS, armTags.size)
            }

            visibleMemories.forEachIndexed { idx, mem ->
                armOf[idx] = armIndexFor(mem, idx, armTags, armCount, parsedById, tagCounts, visibleTagCounts, n)
            }

            val members = Array(armCount) { ArrayList<Int>() }
            for (idx in 0 until n) {
                members[armOf[idx]].add(idx)
            }

            for (arm in 0 until armCount) {
                val placed = members[arm]
                val count = placed.size
                val pinnedInArm = placed.count { visibleMemories[it].pinned }
                // Scale perpendicular arm band width smoothly for dense galaxies (hundreds of stars)
                val densityFactor = ((count - 8).coerceAtLeast(0).toDouble() / 42.0).coerceIn(0.0, 1.0)
                val coreDensity = ((pinnedInArm - 4).coerceAtLeast(0).toDouble() / 12.0).coerceIn(0.0, 1.0)
                placed.forEachIndexed { order, idx ->
                    val mem = visibleMemories[idx]
                    val linearT = if (count <= 1) 0.45 else order.toDouble() / (count - 1).toDouble()
                    // Gentle area-weighted radial placement so busy arms stay evenly spread instead of piling at the tip
                    val t = if (count > 12) {
                        0.52 * linearT + 0.48 * sqrt(linearT)
                    } else {
                        linearT
                    }

                    val (baseX, baseY) = spiralPoint(arm, armCount, t, mem.pinned)
                    val dxCenter = baseX - 0.5
                    val dyCenter = baseY - 0.5
                    val baseR = hypot(dxCenter, dyCenter).coerceAtLeast(0.001)
                    val baseTheta = atan2(dyCenter, dxCenter)

                    // Deterministic Gaussian-like transverse spread across the spiral arm band
                    val spreadNormal = stableCenteredGaussian(mem.id, 31L)
                    val armHalfWidth = if (mem.pinned) {
                        0.010 + 0.032 * coreDensity
                    } else {
                        (0.012 + 0.050 * densityFactor) * (0.65 + 0.75 * t)
                    }
                    // Angular jitter along the arm so dense clusters separate into distinct individual stars
                    val angularJitter = stableCenteredGaussian(mem.id, 53L) * if (mem.pinned) {
                        0.08 + 0.28 * coreDensity
                    } else {
                        0.06 + 0.22 * densityFactor
                    }
                    val finalR = (baseR + spreadNormal * armHalfWidth).coerceIn(
                        if (mem.pinned) 0.045 else 0.105,
                        if (mem.pinned) (0.19 + 0.045 * coreDensity) else 0.39,
                    )
                    val finalTheta = baseTheta + angularJitter

                    xs[idx] = (0.5 + cos(finalTheta) * finalR).coerceIn(BOUND_MIN, BOUND_MAX)
                    ys[idx] = (0.5 + sin(finalTheta) * finalR).coerceIn(BOUND_MIN, BOUND_MAX)

                    // 3D galactic bulge + disk + outer flare vertical profile
                    val zNormal = stableCenteredGaussian(mem.id, 97L)
                    val bulgeWeight = exp(-finalR * finalR / 0.018) // spherical bulge near core
                    val diskSigma = if (mem.pinned) {
                        0.045 + 0.045 * bulgeWeight
                    } else {
                        0.022 + 0.038 * bulgeWeight + 0.018 * t
                    }
                    // ~6% of outer stars sit slightly higher in the galactic halo for rich 3D parallax
                    val haloBoost = if (!mem.pinned && stableUnitHash(mem.id, 131L) < 0.06) 1.75 else 1.0
                    zs[idx] = (zNormal * diskSigma * haloBoost).coerceIn(-MAX_Z, MAX_Z)

                    radialFractions[idx] = ((finalR - 0.04) / 0.35).toFloat().coerceIn(0f, 1f)
                    phases[idx] = (stableUnitHash(mem.id, 17L) * 2.0 * PI).toFloat()
                }
            }

            separateOverlappingStars(xs, ys, zs)

            arms = List(armCount) { arm ->
                val samples = 42
                GalaxyArmGuide(
                    armIndex = arm,
                    tag = armTags.getOrNull(arm),
                    points = List(samples) { step ->
                        val t = step.toDouble() / (samples - 1).toDouble()
                        val (x, y) = spiralPoint(arm, armCount, t, pinned = false)
                        GalaxyPoint(
                            x = x.toFloat().coerceIn(BOUND_MIN.toFloat(), BOUND_MAX.toFloat()),
                            y = y.toFloat().coerceIn(BOUND_MIN.toFloat(), BOUND_MAX.toFloat()),
                            z = 0f,
                        )
                    },
                )
            }
        }

        // Build shared-tag edges cleanly without O(N^2) blowup for hundreds of memories
        val (edges, degreeMap) = buildEdgesScalable(
            visibleMemories = visibleMemories,
            parsedById = parsedById,
            xs = xs,
            ys = ys,
        )

        val nodes = visibleMemories.mapIndexed { idx, mem ->
            MemoryGalaxyNode(
                memory = mem,
                tags = parsedById[mem.id].orEmpty(),
                normalizedX = xs[idx].toFloat().coerceIn(BOUND_MIN.toFloat(), BOUND_MAX.toFloat()),
                normalizedY = ys[idx].toFloat().coerceIn(BOUND_MIN.toFloat(), BOUND_MAX.toFloat()),
                degree = degreeMap[mem.id] ?: 0,
                armIndex = armOf[idx],
                normalizedZ = zs[idx].toFloat().coerceIn(-MAX_Z.toFloat(), MAX_Z.toFloat()),
                radialFraction = radialFractions[idx],
                phaseOffset = phases[idx],
            )
        }

        return MemoryGalaxyData(
            nodes = nodes,
            edges = edges,
            tagStats = tagStats,
            totalMemoryCount = memories.size,
            pinnedCount = totalPinned,
            arms = arms,
            visiblePinnedCount = visiblePinned,
            armCount = armCount,
        )
    }

    /**
     * Generates a deterministic 3D field of ambient cosmic micro-stars and dust motes distributed
     * along the spiral arms, central bulge, and sparse galactic halo so both 2D and 3D views have
     * rich depth and visible slow differential Keplerian swirling motion.
     */
    fun buildAmbientField(armCount: Int, particleCount: Int = 260): AmbientGalaxyField {
        val arms = armCount.coerceIn(2, MAX_ARMS)
        val count = particleCount.coerceAtLeast(0)
        val radius = FloatArray(count)
        val baseTheta = FloatArray(count)
        val z = FloatArray(count)
        val sizeFactor = FloatArray(count)
        val colorIndex = IntArray(count)
        val diffSpeed = FloatArray(count)
        val baseAlpha = FloatArray(count)

        val pitch = spiralPitchFor(arms)
        for (i in 0 until count) {
            val u1 = stableUnitHash("amb_$i", 11L)
            val u2 = stableUnitHash("amb_$i", 29L)
            val u3 = stableUnitHash("amb_$i", 47L)
            val u4 = stableUnitHash("amb_$i", 71L)
            val g1 = stableCenteredGaussian("amb_$i", 89L)
            val g2 = stableCenteredGaussian("amb_$i", 107L)

            val region = u1
            val r: Double
            val theta: Double
            val zz: Double
            val arm: Int

            when {
                region < 0.26 -> {
                    // Luminous 3D galactic bulge
                    r = 0.015 + 0.115 * u2 * u2
                    theta = u3 * 2.0 * PI
                    zz = (g1 * (0.075 * (1.0 - r / 0.16).coerceAtLeast(0.25))).coerceIn(-0.12, 0.12)
                    arm = 2 // warm gold tint bias in core
                }
                region < 0.88 -> {
                    // Swirling 3D logarithmic spiral arm dust & star clusters
                    arm = i % arms
                    val t = 0.15 * u2 + 0.85 * sqrt(u2)
                    val baseR = 0.08 + 0.36 * t
                    val idealTheta = -PI / 2.0 + 2.0 * PI * arm / arms.toDouble() +
                        pitch * ln((baseR + 0.025) / 0.1)
                    r = (baseR + g1 * (0.022 + 0.035 * t)).coerceIn(0.06, 0.46)
                    theta = idealTheta + g2 * (0.14 + 0.20 * t)
                    zz = (g1 * (0.018 + 0.025 * t)).coerceIn(-0.08, 0.08)
                }
                else -> {
                    // Outer globular halo motes for unmistakable 3D parallax when tilting edge-on
                    arm = i % arms
                    r = 0.16 + 0.30 * sqrt(u2)
                    theta = u3 * 2.0 * PI
                    zz = (g2 * 0.095).coerceIn(-0.15, 0.15)
                }
            }

            radius[i] = r.toFloat()
            baseTheta[i] = theta.toFloat()
            z[i] = zz.toFloat()
            sizeFactor[i] = (0.55 + u4 * 1.15).toFloat()
            colorIndex[i] = arm
            // True differential Keplerian vortex: inner dust swirls gently faster than outer rim
            val invR = (0.14 / (r + 0.06)).coerceIn(0.25, 1.9)
            diffSpeed[i] = (0.9 + 2.8 * invR).toFloat()
            baseAlpha[i] = (0.22 + 0.50 * (1.0 - (r / 0.52).coerceIn(0.0, 0.82)) * (0.5 + 0.5 * u4)).toFloat()
        }

        return AmbientGalaxyField(
            count = count,
            radius = radius,
            baseTheta = baseTheta,
            z = z,
            sizeFactor = sizeFactor,
            colorIndex = colorIndex,
            differentialDegPerSec = diffSpeed,
            baseAlpha = baseAlpha,
        )
    }

    /**
     * Maps a normalized galaxy coordinate onto the canvas using 2D face-on orthographic projection.
     * The disk stays circular in the shorter viewport side so wide viewports never stretch it.
     */
    fun projectGalaxyPoint(
        normalizedX: Float,
        normalizedY: Float,
        width: Float,
        height: Float,
        zoom: Float,
        panX: Float,
        panY: Float,
        rotationDegrees: Float = 0f,
    ): Pair<Float, Float> {
        val faceOn = GalaxyProjection.faceOnOrthographic(
            width = width,
            height = height,
            zoom = zoom,
            panX = panX,
            panY = panY,
            rotationDegrees = rotationDegrees,
        )
        return faceOn.screenX(normalizedX, normalizedY) to faceOn.screenY(normalizedX, normalizedY)
    }

    /**
     * Pinch-zoom around the gesture centroid so the star beneath the user's fingers stays anchored.
     */
    fun panAfterGesture(
        panX: Float,
        panY: Float,
        zoom: Float,
        nextZoom: Float,
        centroidX: Float,
        centroidY: Float,
        panDeltaX: Float,
        panDeltaY: Float,
        centerX: Float,
        centerY: Float,
    ): Pair<Float, Float> {
        val ratio = if (zoom <= 0f) 1f else nextZoom / zoom
        val prevFocalX = centroidX - panDeltaX
        val prevFocalY = centroidY - panDeltaY
        val newPanX = (prevFocalX - centerX) * (1f - ratio) + panX * ratio + panDeltaX
        val newPanY = (prevFocalY - centerY) * (1f - ratio) + panY * ratio + panDeltaY
        return newPanX to newPanY
    }

    private fun buildEdgesScalable(
        visibleMemories: List<MemoryEntity>,
        parsedById: Map<String, List<String>>,
        xs: DoubleArray,
        ys: DoubleArray,
    ): Pair<List<MemoryGalaxyEdge>, Map<String, Int>> {
        val n = visibleMemories.size
        val degreeMap = HashMap<String, Int>(n)
        if (n <= 1) return emptyList<MemoryGalaxyEdge>() to degreeMap

        if (n <= EXACT_PAIRWISE_THRESHOLD) {
            val edges = ArrayList<MemoryGalaxyEdge>()
            val tagSets = visibleMemories.associate { it.id to (parsedById[it.id]?.toSet() ?: emptySet()) }
            for (i in 0 until n) {
                val a = visibleMemories[i]
                val tagsA = tagSets[a.id].orEmpty()
                if (tagsA.isEmpty()) continue
                for (j in (i + 1) until n) {
                    val b = visibleMemories[j]
                    val tagsB = tagSets[b.id].orEmpty()
                    if (tagsB.isEmpty()) continue
                    val shared = tagsA.intersect(tagsB).sorted()
                    if (shared.isNotEmpty()) {
                        edges.add(MemoryGalaxyEdge(fromId = a.id, toId = b.id, sharedTags = shared))
                        degreeMap[a.id] = (degreeMap[a.id] ?: 0) + 1
                        degreeMap[b.id] = (degreeMap[b.id] ?: 0) + 1
                    }
                }
            }
            return edges to degreeMap
        }

        // Scalable path for hundreds (or thousands) of memories: inverted tag index + bounded local constellation links
        val tagBuckets = HashMap<String, ArrayList<Int>>()
        for (idx in 0 until n) {
            val tags = parsedById[visibleMemories[idx].id].orEmpty()
            for (tag in tags) {
                tagBuckets.getOrPut(tag) { ArrayList() }.add(idx)
            }
        }

        val pairSharedTags = HashMap<Long, MutableList<String>>(min(n * 6, MAX_TOTAL_EDGES * 4))

        fun recordPair(i: Int, j: Int, tag: String) {
            if (i == j) return
            val lo = min(i, j)
            val hi = max(i, j)
            val key = (lo.toLong() shl 32) or (hi.toLong() and 0xFFFFFFFFL)
            val list = pairSharedTags.getOrPut(key) { ArrayList(2) }
            if (list.size < 6 && !list.contains(tag)) {
                list.add(tag)
            }
        }

        for ((tag, members) in tagBuckets) {
            val size = members.size
            if (size < 2) continue
            if (size <= LARGE_BUCKET_THRESHOLD) {
                for (a in 0 until size) {
                    val i = members[a]
                    for (b in (a + 1) until size) {
                        recordPair(i, members[b], tag)
                    }
                }
            } else {
                // Sort bucket spatially along angle/radius so constellation filaments follow the spiral arms cleanly
                val ordered = members.sortedBy { idx ->
                    val dx = xs[idx] - 0.5
                    val dy = ys[idx] - 0.5
                    atan2(dy, dx) + hypot(dx, dy) * 3.0
                }
                val pinnedHubs = ordered.filter { visibleMemories[it].pinned }.take(2)
                for (pos in ordered.indices) {
                    val i = ordered[pos]
                    if (pos + 1 < ordered.size) recordPair(i, ordered[pos + 1], tag)
                    if (pos + 2 < ordered.size) recordPair(i, ordered[pos + 2], tag)
                    if (pos % 6 == 0) {
                        for (hub in pinnedHubs) {
                            recordPair(i, hub, tag)
                        }
                    }
                }
            }
        }

        data class ScoredPair(
            val i: Int,
            val j: Int,
            val shared: List<String>,
            val pinScore: Int,
        )

        val candidates = ArrayList<ScoredPair>(pairSharedTags.size)
        for ((key, shared) in pairSharedTags) {
            val i = (key ushr 32).toInt()
            val j = (key and 0xFFFFFFFFL).toInt()
            val pinScore = (if (visibleMemories[i].pinned) 1 else 0) + (if (visibleMemories[j].pinned) 1 else 0)
            shared.sort()
            candidates.add(ScoredPair(i, j, shared, pinScore))
        }

        candidates.sortWith(
            compareByDescending<ScoredPair> { it.shared.size }
                .thenByDescending { it.pinScore }
                .thenBy { visibleMemories[it.i].id }
                .thenBy { visibleMemories[it.j].id }
        )

        val perNodeCount = IntArray(n)
        val edges = ArrayList<MemoryGalaxyEdge>(min(candidates.size, MAX_TOTAL_EDGES))
        for (c in candidates) {
            if (edges.size >= MAX_TOTAL_EDGES) break
            if (perNodeCount[c.i] >= MAX_EDGES_PER_NODE || perNodeCount[c.j] >= MAX_EDGES_PER_NODE) continue
            perNodeCount[c.i]++
            perNodeCount[c.j]++
            val aId = visibleMemories[c.i].id
            val bId = visibleMemories[c.j].id
            edges.add(MemoryGalaxyEdge(fromId = aId, toId = bId, sharedTags = c.shared))
            degreeMap[aId] = (degreeMap[aId] ?: 0) + 1
            degreeMap[bId] = (degreeMap[bId] ?: 0) + 1
        }

        return edges to degreeMap
    }

    private fun dominantTag(
        tags: List<String>,
        counts: Map<String, Int>,
        visibleCounts: Map<String, Int>,
        visibleTotal: Int,
    ): String? {
        if (tags.isEmpty()) return null
        // Prefer discriminating tags over universal tags shared by 100% of visible memories
        // (e.g., an active tag filter or a vault-wide tag), so memories still form rich topic arms.
        val discriminating = tags.filter { (visibleCounts[it] ?: 0) < visibleTotal }
        val pool = discriminating.ifEmpty { tags }
        return pool.maxWith(
            compareBy<String> { visibleCounts[it] ?: counts[it] ?: 0 }.thenByDescending { it }
        )
    }

    private fun armIndexFor(
        mem: MemoryEntity,
        idx: Int,
        armTags: List<String>,
        armCount: Int,
        parsedById: Map<String, List<String>>,
        tagCounts: Map<String, Int>,
        visibleTagCounts: Map<String, Int>,
        visibleTotal: Int,
    ): Int {
        if (armCount <= 1) return 0
        if (armTags.isEmpty() || armTags.size == 1) return idx % armCount
        val tag = dominantTag(parsedById[mem.id].orEmpty(), tagCounts, visibleTagCounts, visibleTotal)
            ?: return idx % armCount
        val slot = armTags.indexOf(tag)
        if (slot < 0) return idx % armCount
        return slot % armCount
    }

    private fun spiralPitchFor(armCount: Int): Double = when (armCount) {
        2 -> 3.18
        3 -> 2.75
        else -> 2.36
    }

    private fun spiralPoint(armIndex: Int, armCount: Int, t: Double, pinned: Boolean): Pair<Double, Double> {
        // Match the pitch and phase of the corresponding galaxy_2/3/4 spiral dust texture.
        val clampedT = t.coerceIn(0.0, 1.0)
        val radius = if (pinned) 0.065 + 0.115 * clampedT else 0.115 + 0.265 * clampedT
        val pitch = spiralPitchFor(armCount)
        val theta = -PI / 2.0 + 2.0 * PI * armIndex / armCount.toDouble() + pitch * ln((radius + 0.025) / 0.1)
        return (0.5 + cos(theta) * radius) to (0.5 + sin(theta) * radius)
    }

    /**
     * O(N) spatial-grid overlap relaxation. Keeps small vaults generously spaced and smoothly
     * adapts separation distance for hundreds of stars so the galaxy never freezes or clamps
     * onto the bounding box walls.
     */
    private fun separateOverlappingStars(xs: DoubleArray, ys: DoubleArray, zs: DoubleArray) {
        val n = xs.size
        if (n <= 1) return

        val anchorX = xs.copyOf()
        val anchorY = ys.copyOf()

        val minDist = if (n <= 24) {
            0.052
        } else {
            (0.054 * sqrt(28.0 / n.toDouble())).coerceAtLeast(0.013)
        }
        val minDistSq = minDist * minDist
        val passes = when {
            n <= 80 -> 12
            n <= 260 -> 8
            else -> 4
        }

        val span = BOUND_MAX - BOUND_MIN
        val gridDim = max(4, min(64, floor(span / minDist).toInt() + 1))
        val cellSize = span / gridDim.toDouble()
        val head = IntArray(gridDim * gridDim)
        val next = IntArray(n)
        val dx = DoubleArray(n)
        val dy = DoubleArray(n)

        repeat(passes) {
            head.fill(-1)
            dx.fill(0.0)
            dy.fill(0.0)

            for (i in 0 until n) {
                val cx = ((xs[i] - BOUND_MIN) / cellSize).toInt().coerceIn(0, gridDim - 1)
                val cy = ((ys[i] - BOUND_MIN) / cellSize).toInt().coerceIn(0, gridDim - 1)
                val cell = cy * gridDim + cx
                next[i] = head[cell]
                head[cell] = i
            }

            for (i in 0 until n) {
                val cx = ((xs[i] - BOUND_MIN) / cellSize).toInt().coerceIn(0, gridDim - 1)
                val cy = ((ys[i] - BOUND_MIN) / cellSize).toInt().coerceIn(0, gridDim - 1)

                val minNy = max(0, cy - 1)
                val maxNy = min(gridDim - 1, cy + 1)
                val minNx = max(0, cx - 1)
                val maxNx = min(gridDim - 1, cx + 1)

                for (ny in minNy..maxNy) {
                    val rowBase = ny * gridDim
                    for (nx in minNx..maxNx) {
                        var j = head[rowBase + nx]
                        while (j != -1) {
                            if (j > i) {
                                // Only strongly separate stars near the same 3D vertical plane
                                val vz = (zs[i] - zs[j]) * 0.85
                                var vx = xs[i] - xs[j]
                                var vy = ys[i] - ys[j]
                                val distSq = vx * vx + vy * vy + vz * vz
                                if (distSq < minDistSq) {
                                    var dist = sqrt(distSq)
                                    if (dist < 0.0001) {
                                        vx = 0.001 * ((i % 7) + 1)
                                        vy = 0.001 * ((j % 7) + 1)
                                        dist = hypot(vx, vy)
                                    }
                                    val push = (minDist - dist) * 0.42
                                    val planarDist = hypot(vx, vy).coerceAtLeast(0.0001)
                                    val ux = vx / planarDist
                                    val uy = vy / planarDist
                                    dx[i] += ux * push
                                    dy[i] += uy * push
                                    dx[j] -= ux * push
                                    dy[j] -= uy * push
                                }
                            }
                            j = next[j]
                        }
                    }
                }
                dx[i] += (anchorX[i] - xs[i]) * 0.42
                dy[i] += (anchorY[i] - ys[i]) * 0.42
            }

            val maxStep = min(0.03, minDist * 0.65)
            for (i in 0 until n) {
                xs[i] = (xs[i] + dx[i].coerceIn(-maxStep, maxStep)).coerceIn(BOUND_MIN, BOUND_MAX)
                ys[i] = (ys[i] + dy[i].coerceIn(-maxStep, maxStep)).coerceIn(BOUND_MIN, BOUND_MAX)
            }
        }
    }

    /** SplitMix64 deterministic hash producing a uniform double in [0.0, 1.0). */
    private fun stableUnitHash(key: String, salt: Long): Double {
        var h = -0x61c8864680b583ebL xor salt
        for (i in key.indices) {
            h = (h xor key[i].code.toLong()) * -0x4b120e3748c600b5L
            h = h xor (h ushr 31)
        }
        h = (h xor (h ushr 30)) * -0x40a7b892e31b1a47L
        h = (h xor (h ushr 27)) * -0x6b2fb644ecceee15L
        h = h xor (h ushr 31)
        val mantissa = (h ushr 11) and 0x1FFFFFFFFFFFFFL
        return mantissa.toDouble() / 9007199254740992.0 // 2^53
    }

    /** Approximate standard normal in [-1.5, +1.5] via sum of 3 uniform hashes (Irwin-Hall). */
    private fun stableCenteredGaussian(key: String, salt: Long): Double {
        val u1 = stableUnitHash(key, salt)
        val u2 = stableUnitHash(key, salt + 101L)
        val u3 = stableUnitHash(key, salt + 211L)
        return u1 + u2 + u3 - 1.5
    }
}
