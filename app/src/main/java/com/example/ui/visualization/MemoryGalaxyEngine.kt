package com.example.ui.visualization

import com.example.data.local.MemoryEntity
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin

data class MemoryGalaxyNode(
    val memory: MemoryEntity,
    val tags: List<String>,
    val normalizedX: Float, // [0.10f..0.90f]
    val normalizedY: Float, // [0.10f..0.90f]
    val degree: Int,
    val armIndex: Int = 0,
    val twinklePhase: Float = 0f,
)

/** A point in the galaxy's normalized disk, centered at (0.5, 0.5). */
data class GalaxyPoint(val x: Float, val y: Float)

/** Ideal logarithmic spiral curve for one tag arm, before star overlap nudging. */
data class GalaxyArmGuide(
    val armIndex: Int,
    val tag: String?,
    val points: List<GalaxyPoint>,
)

/** Faint cosmic dust speck along a spiral arm for depth and rotation readability. */
data class GalaxyDustMote(
    val normalizedX: Float,
    val normalizedY: Float,
    val armIndex: Int,
    val radiusDp: Float,
    val alpha: Float,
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
    val dustMotes: List<GalaxyDustMote> = emptyList(),
)

/**
 * Pure, deterministic in-memory spiral galaxy layout & projection engine for Mamma's Memory Vault.
 * Zero Android dependencies, zero disk I/O, zero logging of memory contents.
 */
object MemoryGalaxyEngine {

    /** Outer dust disk radius fraction relative to the shorter viewport edge. */
    const val GALAXY_DISK_FRACTION = 1.18f

    private const val MAX_ARMS = 4
    private const val BOUND_MIN = 0.10
    private const val BOUND_MAX = 0.90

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
                dustMotes = emptyList(),
            )
        }

        // Build shared-tag constellation edges
        val edges = ArrayList<MemoryGalaxyEdge>()
        val degreeMap = HashMap<String, Int>(visibleMemories.size)
        val tagSets = visibleMemories.associate { it.id to (parsedById[it.id]?.toSet() ?: emptySet()) }

        for (i in visibleMemories.indices) {
            val a = visibleMemories[i]
            val tagsA = tagSets[a.id].orEmpty()
            if (tagsA.isEmpty()) continue
            for (j in (i + 1) until visibleMemories.size) {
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

        val n = visibleMemories.size
        val xs = DoubleArray(n)
        val ys = DoubleArray(n)
        val armOf = IntArray(n)
        val arms: List<GalaxyArmGuide>
        val armCount: Int

        if (n == 1) {
            xs[0] = 0.5
            ys[0] = 0.5
            armCount = 2
            arms = buildArmGuides(armCount = 2, armTags = emptyList())
        } else {
            val armTags = visibleMemories
                .mapNotNull { dominantTag(parsedById[it.id].orEmpty(), tagCounts) }
                .distinct()
                .sortedWith(compareByDescending<String> { tagCounts[it] ?: 0 }.thenBy { it })
            armCount = when {
                armTags.isEmpty() -> 2
                armTags.size == 1 -> 2
                else -> min(MAX_ARMS, armTags.size)
            }

            visibleMemories.forEachIndexed { idx, mem ->
                armOf[idx] = armIndexFor(mem, idx, armTags, armCount, parsedById, tagCounts)
            }

            val members = Array(armCount) { ArrayList<Int>() }
            for (idx in 0 until n) {
                members[armOf[idx]].add(idx)
            }
            for (arm in 0 until armCount) {
                val placed = members[arm]
                placed.forEachIndexed { order, idx ->
                    val count = placed.size
                    val t = if (count <= 1) 0.45 else order.toDouble() / (count - 1).toDouble()
                    val (x, y) = spiralPoint(arm, armCount, t, visibleMemories[idx].pinned)
                    xs[idx] = x
                    ys[idx] = y
                }
            }

            separateOverlappingStars(xs, ys)
            arms = buildArmGuides(armCount = armCount, armTags = armTags)
        }

        val dustMotes = buildDustMotes(armCount)

        val nodes = visibleMemories.mapIndexed { idx, mem ->
            val phaseSeed = ((mem.id.hashCode().toLong() and 0x7FFFFFFFL) % 1000L) / 1000f
            MemoryGalaxyNode(
                memory = mem,
                tags = parsedById[mem.id].orEmpty(),
                normalizedX = xs[idx].toFloat().coerceIn(BOUND_MIN.toFloat(), BOUND_MAX.toFloat()),
                normalizedY = ys[idx].toFloat().coerceIn(BOUND_MIN.toFloat(), BOUND_MAX.toFloat()),
                degree = degreeMap[mem.id] ?: 0,
                armIndex = armOf[idx],
                twinklePhase = phaseSeed,
            )
        }

        return MemoryGalaxyData(
            nodes = nodes,
            edges = edges,
            tagStats = tagStats,
            totalMemoryCount = memories.size,
            pinnedCount = totalPinned,
            arms = arms,
            dustMotes = dustMotes,
        )
    }

    /**
     * Projects a normalized galaxy coordinate [normalizedX], [normalizedY] (centered at 0.5, 0.5)
     * onto screen pixels, applying live orbital [rotationRad], [zoom], and [panX]/[panY].
     * Uses the shorter viewport side so wide screens keep the spiral disk circular.
     */
    fun projectGalaxyPoint(
        normalizedX: Float,
        normalizedY: Float,
        width: Float,
        height: Float,
        zoom: Float,
        panX: Float,
        panY: Float,
        rotationRad: Float = 0f,
    ): Pair<Float, Float> {
        val dx = normalizedX - 0.5f
        val dy = normalizedY - 0.5f
        val rx: Float
        val ry: Float
        if (rotationRad == 0f) {
            rx = dx
            ry = dy
        } else {
            val c = cos(rotationRad.toDouble()).toFloat()
            val s = sin(rotationRad.toDouble()).toFloat()
            rx = dx * c - dy * s
            ry = dx * s + dy * c
        }
        val scale = min(width, height) * zoom
        val screenX = width * 0.5f + panX + rx * scale
        val screenY = height * 0.5f + panY + ry * scale
        return screenX to screenY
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

    private fun buildArmGuides(armCount: Int, armTags: List<String>): List<GalaxyArmGuide> =
        List(armCount) { arm ->
            val samples = 44
            GalaxyArmGuide(
                armIndex = arm,
                tag = armTags.getOrNull(arm),
                points = List(samples) { step ->
                    val t = step.toDouble() / (samples - 1).toDouble()
                    val (x, y) = spiralPoint(arm, armCount, t, pinned = false)
                    GalaxyPoint(
                        x = x.toFloat().coerceIn(BOUND_MIN.toFloat(), BOUND_MAX.toFloat()),
                        y = y.toFloat().coerceIn(BOUND_MIN.toFloat(), BOUND_MAX.toFloat()),
                    )
                },
            )
        }

    private fun buildDustMotes(armCount: Int): List<GalaxyDustMote> {
        val rng = kotlin.random.Random(0x4D414D41 + armCount)
        val perArm = 26
        return buildList(armCount * perArm) {
            for (arm in 0 until armCount) {
                repeat(perArm) {
                    val t = rng.nextDouble()
                    val (bx, by) = spiralPoint(arm, armCount, t, pinned = false)
                    val spread = 0.018 + 0.036 * t
                    val jitterAngle = rng.nextDouble() * 2.0 * PI
                    val jitterRadius = rng.nextDouble() * spread
                    val x = (bx + cos(jitterAngle) * jitterRadius).toFloat().coerceIn(0.06f, 0.94f)
                    val y = (by + sin(jitterAngle) * jitterRadius).toFloat().coerceIn(0.06f, 0.94f)
                    add(
                        GalaxyDustMote(
                            normalizedX = x,
                            normalizedY = y,
                            armIndex = arm,
                            radiusDp = 0.7f + rng.nextFloat() * 1.35f,
                            alpha = (0.16f + rng.nextFloat() * 0.34f) * (1f - t.toFloat() * 0.35f),
                        )
                    )
                }
            }
        }
    }

    private fun dominantTag(tags: List<String>, counts: Map<String, Int>): String? {
        if (tags.isEmpty()) return null
        return tags.maxWith(compareBy<String> { counts[it] ?: 0 }.thenByDescending { it })
    }

    private fun armIndexFor(
        mem: MemoryEntity,
        idx: Int,
        armTags: List<String>,
        armCount: Int,
        parsedById: Map<String, List<String>>,
        tagCounts: Map<String, Int>,
    ): Int {
        if (armCount <= 1) return 0
        if (armTags.isEmpty() || armTags.size == 1) return idx % armCount
        val tag = dominantTag(parsedById[mem.id].orEmpty(), tagCounts) ?: return idx % armCount
        val slot = armTags.indexOf(tag)
        if (slot < 0) return idx % armCount
        return slot % armCount
    }

    private fun spiralPoint(armIndex: Int, armCount: Int, t: Double, pinned: Boolean): Pair<Double, Double> {
        val radius = if (pinned) 0.065 + 0.12 * t else 0.115 + 0.265 * t
        val pitch = when (armCount) {
            2 -> 3.18
            3 -> 2.75
            else -> 2.36
        }
        val theta = -PI / 2.0 + 2.0 * PI * armIndex / armCount + pitch * ln((radius + 0.025) / 0.1)
        return (0.5 + cos(theta) * radius) to (0.5 + sin(theta) * radius)
    }

    private fun separateOverlappingStars(xs: DoubleArray, ys: DoubleArray) {
        val n = xs.size
        val anchorX = xs.copyOf()
        val anchorY = ys.copyOf()
        val minDist = 0.054
        repeat(16) {
            val dx = DoubleArray(n)
            val dy = DoubleArray(n)
            for (i in 0 until n) {
                for (j in (i + 1) until n) {
                    var vx = xs[i] - xs[j]
                    var vy = ys[i] - ys[j]
                    var dist = hypot(vx, vy)
                    if (dist < 0.0001) {
                        vx = 0.001 * (i + 1)
                        vy = 0.001 * (j + 1)
                        dist = hypot(vx, vy)
                    }
                    if (dist < minDist) {
                        val push = (minDist - dist) * 0.45
                        val ux = vx / dist
                        val uy = vy / dist
                        dx[i] += ux * push
                        dy[i] += uy * push
                        dx[j] -= ux * push
                        dy[j] -= uy * push
                    }
                }
                dx[i] += (anchorX[i] - xs[i]) * 0.4
                dy[i] += (anchorY[i] - ys[i]) * 0.4
            }
            for (i in 0 until n) {
                xs[i] = (xs[i] + dx[i].coerceIn(-0.03, 0.03)).coerceIn(BOUND_MIN, BOUND_MAX)
                ys[i] = (ys[i] + dy[i].coerceIn(-0.03, 0.03)).coerceIn(BOUND_MIN, BOUND_MAX)
            }
        }
    }
}
