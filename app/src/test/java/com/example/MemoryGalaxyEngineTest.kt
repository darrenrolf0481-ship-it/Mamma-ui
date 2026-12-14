package com.example

import com.example.data.local.MemoryEntity
import com.example.ui.visualization.GalaxyDepthOrder
import com.example.ui.visualization.GalaxyProjection
import com.example.ui.visualization.MemoryGalaxyEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class MemoryGalaxyEngineTest {

    private fun memory(
        id: String,
        title: String,
        tags: String = "",
        pinned: Boolean = false,
        updatedAt: Long = 1_000L,
    ) = MemoryEntity(
        id = id,
        title = title,
        body = "Body for $title",
        tags = tags,
        pinned = pinned,
        createdAt = updatedAt,
        updatedAt = updatedAt,
    )

    @Test
    fun parsesAndNormalizesTagsWithoutDuplicates() {
        assertEquals(
            listOf("work", "android", "ux"),
            MemoryGalaxyEngine.parseTags(" Work , android, WORK,  , UX "),
        )
        assertTrue(MemoryGalaxyEngine.parseTags("   ").isEmpty())
    }

    @Test
    fun buildsDeterministicSpiralArmsEdgesAndBounds() {
        val items = listOf(
            memory("m1", "Core Routine", "focus, morning", pinned = true, updatedAt = 5000),
            memory("m2", "Hydration", "morning, health", pinned = false, updatedAt = 4000),
            memory("m3", "Project Ideas", "work, focus", pinned = false, updatedAt = 3000),
            memory("m4", "Book Notes", "reading", pinned = false, updatedAt = 2000),
            memory("m5", "Evening Walk", "health", pinned = false, updatedAt = 1000),
        )

        val first = MemoryGalaxyEngine.buildGalaxy(items)
        val second = MemoryGalaxyEngine.buildGalaxy(items)

        assertEquals(first.nodes, second.nodes)
        assertEquals(first.edges, second.edges)
        assertEquals(5, first.nodes.size)
        assertEquals(1, first.pinnedCount)
        assertEquals(1, first.visiblePinnedCount)
        assertTrue(first.arms.size in 2..4)

        first.nodes.forEach { node ->
            assertTrue("X out of bounds: ${node.normalizedX}", node.normalizedX in 0.10f..0.90f)
            assertTrue("Y out of bounds: ${node.normalizedY}", node.normalizedY in 0.10f..0.90f)
            assertTrue("Z out of bounds: ${node.normalizedZ}", node.normalizedZ in -0.14f..0.14f)
        }

        // m1 shares "morning" with m2 and "focus" with m3; m2 shares "health" with m5
        assertEquals(3, first.edges.size)
        val coreNode = first.nodes.first { it.memory.id == "m1" }
        assertEquals(2, coreNode.degree)

        // Pinned star should stay closer to center (0.5, 0.5) than outer unpinned stars
        val coreDist = hypot((coreNode.normalizedX - 0.5f).toDouble(), (coreNode.normalizedY - 0.5f).toDouble())
        assertTrue("Expected pinned core star near center, got dist=$coreDist", coreDist < 0.25)
    }

    @Test
    fun filtersByTagAndPinnedOnlyWhileKeepingGlobalTagStats() {
        val items = listOf(
            memory("m1", "Alpha", "focus, work", pinned = true),
            memory("m2", "Beta", "focus", pinned = false),
            memory("m3", "Gamma", "health", pinned = true),
        )

        val focusOnly = MemoryGalaxyEngine.buildGalaxy(items, selectedTag = "FOCUS")
        assertEquals(2, focusOnly.nodes.size)
        assertEquals(1, focusOnly.edges.size)
        assertEquals(3, focusOnly.tagStats.size)
        assertEquals(2, focusOnly.pinnedCount)
        assertEquals(1, focusOnly.visiblePinnedCount)

        val pinnedOnly = MemoryGalaxyEngine.buildGalaxy(items, pinnedOnly = true)
        assertEquals(2, pinnedOnly.nodes.size)
        assertEquals(2, pinnedOnly.visiblePinnedCount)

        val single = MemoryGalaxyEngine.buildGalaxy(listOf(memory("only", "Solo", "solo")))
        assertEquals(1, single.nodes.size)
        assertEquals(0.5f, single.nodes.single().normalizedX, 0.001f)
        assertEquals(0.5f, single.nodes.single().normalizedY, 0.001f)
        assertTrue(single.arms.isEmpty())
    }

    @Test
    fun groupsDominantTagsOntoSeparateSpiralArms() {
        val list = listOf(
            memory("a1", "A1", "alpha", updatedAt = 5),
            memory("a2", "A2", "alpha, extra", updatedAt = 4),
            memory("b1", "B1", "beta", updatedAt = 3),
            memory("b2", "B2", "beta", pinned = true, updatedAt = 2),
        )

        val galaxy = MemoryGalaxyEngine.buildGalaxy(list)
        assertEquals(2, galaxy.arms.size)
        val armOf = galaxy.nodes.associate { it.memory.id to it.armIndex }
        assertEquals(armOf.getValue("a1"), armOf.getValue("a2"))
        assertEquals(armOf.getValue("b1"), armOf.getValue("b2"))
        assertNotEquals(armOf.getValue("a1"), armOf.getValue("b1"))
    }

    @Test
    fun rotating2DProjectionPreservesDistanceFromCoreAndCentroidPanZoom() {
        val w = 1080f
        val h = 1920f
        val (cx, cy) = MemoryGalaxyEngine.projectGalaxyPoint(0.5f, 0.5f, w, h, 1f, 0f, 0f, 0f)
        assertEquals(w * 0.5f, cx, 0.01f)
        assertEquals(h * 0.5f, cy, 0.01f)

        val (x0, y0) = MemoryGalaxyEngine.projectGalaxyPoint(0.75f, 0.5f, w, h, 1.2f, 0f, 0f, 0f)
        val (x90, y90) = MemoryGalaxyEngine.projectGalaxyPoint(0.75f, 0.5f, w, h, 1.2f, 0f, 0f, 90f)
        val d0 = hypot((x0 - cx).toDouble(), (y0 - cy).toDouble())
        val d90 = hypot((x90 - cx).toDouble(), (y90 - cy).toDouble())
        assertEquals(d0, d90, 0.05)
        assertEquals(cx, x90, 0.1f)
        assertTrue(y90 > cy)

        // Pinching around centroid keeps focal point stable
        val (panX, panY) = MemoryGalaxyEngine.panAfterGesture(
            panX = 0f,
            panY = 0f,
            zoom = 1f,
            nextZoom = 2f,
            centroidX = 300f,
            centroidY = 400f,
            panDeltaX = 0f,
            panDeltaY = 0f,
            centerX = 540f,
            centerY = 960f,
        )
        assertEquals(240f, panX, 0.01f)
        assertEquals(560f, panY, 0.01f)
    }

    @Test
    fun buildsGalaxyForFiveHundredMemoriesRapidlyWithBoundedEdgesAnd3DDepth() {
        val topics = listOf("cosmos", "journal", "dreams", "code", "music", "family")
        val memories = (0 until 500).map { i ->
            val primary = topics[i % topics.size]
            val secondary = topics[(i / 7) % topics.size]
            memory(
                id = "mem_$i",
                title = "Memory Star #$i",
                tags = "$primary, $secondary, shared_all",
                pinned = i % 15 == 0,
                updatedAt = 1_000_000L + i,
            )
        }

        val startNanos = System.nanoTime()
        val galaxy = MemoryGalaxyEngine.buildGalaxy(memories)
        val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L

        assertEquals(500, galaxy.nodes.size)
        assertEquals(4, galaxy.arms.size)
        assertEquals(4, galaxy.armCount)
        assertEquals(galaxy.pinnedCount, galaxy.visiblePinnedCount)
        // Must avoid O(N^2) K_N = 124,750 clique explosion
        assertTrue("Expected bounded edges, got ${galaxy.edges.size}", galaxy.edges.size in 50..480)
        assertTrue("Expected fast 500-memory layout (<1500ms), took ${elapsedMs}ms", elapsedMs < 1500L)

        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        galaxy.nodes.forEach { node ->
            assertTrue(node.normalizedX.isFinite() && node.normalizedX in 0.10f..0.90f)
            assertTrue(node.normalizedY.isFinite() && node.normalizedY in 0.10f..0.90f)
            assertTrue(node.normalizedZ.isFinite() && node.normalizedZ in -0.14f..0.14f)
            assertTrue(node.radialFraction in 0f..1f)
            if (node.normalizedZ < minZ) minZ = node.normalizedZ
            if (node.normalizedZ > maxZ) maxZ = node.normalizedZ
        }
        assertTrue("Expected positive and negative 3D Z dispersion, got [$minZ, $maxZ]", minZ < -0.03f && maxZ > 0.03f)

        // Filtering by tag updates visiblePinnedCount accurately without exceeding visible stars
        val filtered = MemoryGalaxyEngine.buildGalaxy(memories, selectedTag = "cosmos")
        assertTrue(filtered.nodes.size < 500)
        assertTrue(filtered.visiblePinnedCount <= filtered.nodes.size)
        assertTrue(filtered.visiblePinnedCount < filtered.pinnedCount)

        // Deterministic layout across repeated invocations
        val repeatGalaxy = MemoryGalaxyEngine.buildGalaxy(memories)
        assertEquals(galaxy.nodes.map { it.normalizedX }, repeatGalaxy.nodes.map { it.normalizedX })
        assertEquals(galaxy.nodes.map { it.normalizedZ }, repeatGalaxy.nodes.map { it.normalizedZ })
    }

    @Test
    fun drawsEachStarOnceAfterRemovingAndRestoringFilters() {
        val order = GalaxyDepthOrder()
        val depths = floatArrayOf(3f, 2f, 1f, 0f)
        assertEquals(listOf(3, 2, 1, 0), order.sort(depths, 4).take(4))
        assertEquals(listOf(1, 0), order.sort(depths, 2).take(2))
        assertEquals(listOf(3, 2, 1, 0), order.sort(depths, 4).take(4))
        depths[0] = -1f
        assertEquals(listOf(0, 3, 2, 1), order.sort(depths, 4).take(4))
    }

    @Test
    fun projects2DAnd3DPerspectiveTiltSwirlKeplerianDustAndFocusCleanly() {
        val proj = GalaxyProjection(
            width = 1000f,
            height = 1000f,
            zoom = 1f,
            panX = 0f,
            panY = 0f,
            rotationDegrees = 0f,
            tiltDegrees = 60f,
            positionAngle = 0f,
        )

        val nearOut = FloatArray(4)
        val farOut = FloatArray(4)
        val topBulgeOut = FloatArray(4)
        val bottomBulgeOut = FloatArray(4)

        // Near edge of tilted disk (y = 0.85) is closer to viewer than far edge (y = 0.15)
        proj.projectInto(0.5f, 0.85f, 0f, nearOut)
        proj.projectInto(0.5f, 0.15f, 0f, farOut)
        assertTrue("Near side depth (${nearOut[2]}) should exceed far side (${farOut[2]})", nearOut[2] > farOut[2])
        assertTrue("Near side perspective scale (${nearOut[3]}) should exceed far side (${farOut[3]})", nearOut[3] > farOut[3])
        assertTrue(GalaxyProjection.depthBrightness(nearOut[2]) > GalaxyProjection.depthBrightness(farOut[2]))

        // Positive Z altitude above core projects higher on screen (smaller Y) than negative Z below core
        proj.projectInto(0.5f, 0.5f, 0.10f, topBulgeOut)
        proj.projectInto(0.5f, 0.5f, -0.10f, bottomBulgeOut)
        assertTrue("Positive Z should project higher on screen", topBulgeOut[1] < bottomBulgeOut[1])

        // Perspective disk quad corners are finite and form a non-degenerate trapezoid
        val quad = FloatArray(8)
        proj.projectDiskQuad(quad)
        quad.forEach { assertTrue(it.isFinite()) }
        val farEdgeWidth = abs(quad[2] - quad[0])
        val nearEdgeWidth = abs(quad[4] - quad[6])
        assertTrue("Near edge ($nearEdgeWidth) should be wider than far edge ($farEdgeWidth)", nearEdgeWidth > farEdgeWidth)

        // Continuous slow galactic swirl advances calmly and wraps within [0..360)
        val a0 = GalaxyProjection.swirlAngleDegrees(0f, 0f)
        val a1 = GalaxyProjection.swirlAngleDegrees(10f, 0f)
        val aWrap = GalaxyProjection.swirlAngleDegrees(200f, -45f)
        assertTrue(a1 > a0 && a1 < 90f) // slow swirl (~3.2 deg/sec)
        assertTrue(aWrap in 0f..360f)

        // Ambient 3D particle field exhibits faster inner Keplerian swirl than outer rim
        val ambient = MemoryGalaxyEngine.buildAmbientField(armCount = 3, particleCount = 260)
        assertEquals(260, ambient.count)
        val innerAvgSpeed = (0 until ambient.count).filter { ambient.radius[it] < 0.12f }
            .map { ambient.differentialDegPerSec[it] }.average()
        val outerAvgSpeed = (0 until ambient.count).filter { ambient.radius[it] > 0.30f }
            .map { ambient.differentialDegPerSec[it] }.average()
        assertTrue("Inner dust ($innerAvgSpeed) should swirl faster than outer rim ($outerAvgSpeed)", innerAvgSpeed > outerAvgSpeed)

        // Focus pan centers target star cleanly in both 2D and 3D modes
        val galaxy = MemoryGalaxyEngine.buildGalaxy(
            listOf(
                memory("m1", "Core Anchor", "focus", pinned = true),
                memory("m2", "Outer Star", "focus, notes", pinned = false),
            )
        )
        val outer = galaxy.nodes.first { it.memory.id == "m2" }

        val (pan2DX, pan2DY) = GalaxyProjection.computeFocusPan(
            node = outer,
            width = 1000f,
            height = 1600f,
            targetZoom = 1.6f,
            rotationDegrees = 42f,
            is3DMode = false,
            timeSeconds = 5f,
            animateDrift = true,
        )
        val focused2D = GalaxyProjection.faceOnOrthographic(1000f, 1600f, 1.6f, pan2DX, pan2DY, 42f)
        val out2D = FloatArray(4)
        focused2D.projectAnimatedNodeInto(outer, 5f, out2D, 0, animateDrift = true)
        assertEquals(500f, out2D[0], 0.1f)
        assertEquals(800f, out2D[1], 0.1f)

        val focusYaw = GalaxyProjection.computeFocusOrbitYawDegrees(outer, timeSeconds = 5f)
        val swirl3D = GalaxyProjection.swirlAngleDegrees(5f, focusYaw)
        val (pan3DX, pan3DY) = GalaxyProjection.computeFocusPan(
            node = outer,
            width = 1000f,
            height = 1600f,
            targetZoom = 1.6f,
            rotationDegrees = swirl3D,
            is3DMode = true,
            tiltDegrees = 54f,
            timeSeconds = 5f,
            animateDrift = true,
        )
        val focused3D = GalaxyProjection(1000f, 1600f, 1.6f, pan3DX, pan3DY, swirl3D, tiltDegrees = 54f)
        val out3D = FloatArray(4)
        focused3D.projectAnimatedNodeInto(outer, 5f, out3D, 0, animateDrift = true)
        assertEquals(500f, out3D[0], 0.1f)
        assertEquals(800f, out3D[1], 0.1f)
        assertTrue("Expected focused 3D star rotated onto front/near side (tz=${out3D[2]})", out3D[2] > 0f)
    }
}
