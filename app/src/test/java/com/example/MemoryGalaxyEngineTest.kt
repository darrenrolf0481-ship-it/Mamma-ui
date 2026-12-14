package com.example

import com.example.data.local.MemoryEntity
import com.example.ui.visualization.MemoryGalaxyEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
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
        assertTrue(first.arms.size in 2..4)
        assertTrue(first.dustMotes.isNotEmpty())

        first.nodes.forEach { node ->
            assertTrue("X out of bounds: ${node.normalizedX}", node.normalizedX in 0.10f..0.90f)
            assertTrue("Y out of bounds: ${node.normalizedY}", node.normalizedY in 0.10f..0.90f)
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
            memory("m3", "Gamma", "health", pinned = false),
        )

        val focusOnly = MemoryGalaxyEngine.buildGalaxy(items, selectedTag = "FOCUS")
        assertEquals(2, focusOnly.nodes.size)
        assertEquals(1, focusOnly.edges.size)
        assertEquals(3, focusOnly.tagStats.size)

        val pinnedOnly = MemoryGalaxyEngine.buildGalaxy(items, pinnedOnly = true)
        assertEquals(1, pinnedOnly.nodes.size)
        assertEquals("m1", pinnedOnly.nodes.single().memory.id)
        assertEquals(0.5f, pinnedOnly.nodes.single().normalizedX, 0.001f)
        assertEquals(0.5f, pinnedOnly.nodes.single().normalizedY, 0.001f)
    }

    @Test
    fun rotationProjectionPreservesDistanceFromCoreAndCentroidPanZoom() {
        val w = 1080f
        val h = 1920f
        val (cx, cy) = MemoryGalaxyEngine.projectGalaxyPoint(0.5f, 0.5f, w, h, 1f, 0f, 0f, 0f)
        assertEquals(w * 0.5f, cx, 0.01f)
        assertEquals(h * 0.5f, cy, 0.01f)

        val (x0, y0) = MemoryGalaxyEngine.projectGalaxyPoint(0.75f, 0.5f, w, h, 1.2f, 0f, 0f, 0f)
        val (x90, y90) = MemoryGalaxyEngine.projectGalaxyPoint(
            0.75f,
            0.5f,
            w,
            h,
            1.2f,
            0f,
            0f,
            (PI / 2.0).toFloat(),
        )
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
    fun animatedNodeBloomBezierPulsesAndFocusPanAreAccurate() {
        val galaxy = MemoryGalaxyEngine.buildGalaxy(
            listOf(
                memory("m1", "Core Routine", "focus", pinned = true),
                memory("m2", "Deep Work", "focus, work", pinned = false),
            )
        )
        val outer = galaxy.nodes.first { it.memory.id == "m2" }
        val w = 1000f
        val h = 1600f

        // At bloomProgress = 0, every star starts at the galactic core
        val (startX, startY) = MemoryGalaxyEngine.projectAnimatedNode(
            node = outer,
            width = w,
            height = h,
            zoom = 1f,
            panX = 0f,
            panY = 0f,
            rotationRad = 0.5f,
            clockSeconds = 3.2f,
            bloomProgress = 0f,
            animateDrift = true,
        )
        assertEquals(w * 0.5f, startX, 0.01f)
        assertEquals(h * 0.5f, startY, 0.01f)

        // With animateDrift = false and bloomProgress = 1, matches projectGalaxyPoint exactly
        val (staticX, staticY) = MemoryGalaxyEngine.projectGalaxyPoint(
            outer.normalizedX, outer.normalizedY, w, h, 1.3f, 20f, -15f, 0.4f,
        )
        val (animStaticX, animStaticY) = MemoryGalaxyEngine.projectAnimatedNode(
            node = outer,
            width = w,
            height = h,
            zoom = 1.3f,
            panX = 20f,
            panY = -15f,
            rotationRad = 0.4f,
            clockSeconds = 5f,
            bloomProgress = 1f,
            animateDrift = false,
        )
        assertEquals(staticX, animStaticX, 0.01f)
        assertEquals(staticY, animStaticY, 0.01f)

        // Quadratic Bezier endpoints & curved midpoint
        val (b0x, b0y) = MemoryGalaxyEngine.quadraticBezierPoint(0f, 0f, 50f, 100f, 100f, 0f, 0f)
        val (bMidX, bMidY) = MemoryGalaxyEngine.quadraticBezierPoint(0f, 0f, 50f, 100f, 100f, 0f, 0.5f)
        val (b1x, b1y) = MemoryGalaxyEngine.quadraticBezierPoint(0f, 0f, 50f, 100f, 100f, 0f, 1f)
        assertEquals(0f, b0x, 0.01f)
        assertEquals(0f, b0y, 0.01f)
        assertEquals(50f, bMidX, 0.01f)
        assertEquals(50f, bMidY, 0.01f)
        assertEquals(100f, b1x, 0.01f)
        assertEquals(0f, b1y, 0.01f)

        // Focus pan centers the target node in the viewport
        val (focusPanX, focusPanY) = MemoryGalaxyEngine.computeFocusPan(
            node = outer,
            width = w,
            height = h,
            targetZoom = 1.5f,
            rotationRad = 0.7f,
            clockSeconds = 4.5f,
            animateDrift = true,
        )
        val (focusedX, focusedY) = MemoryGalaxyEngine.projectAnimatedNode(
            node = outer,
            width = w,
            height = h,
            zoom = 1.5f,
            panX = focusPanX,
            panY = focusPanY,
            rotationRad = 0.7f,
            clockSeconds = 4.5f,
            bloomProgress = 1f,
            animateDrift = true,
        )
        assertEquals(w * 0.5f, focusedX, 0.05f)
        assertEquals(h * 0.5f, focusedY, 0.05f)
    }

    @Test
    fun perspective3DProjectionPreservesDepthOrderingAndElevation() {
        val galaxy = MemoryGalaxyEngine.buildGalaxy(
            listOf(
                memory("m1", "Core Anchor", "focus", pinned = true),
                memory("m2", "Outer Idea", "focus, notes", pinned = false),
            )
        )
        val pinned = galaxy.nodes.first { it.memory.id == "m1" }
        val outer = galaxy.nodes.first { it.memory.id == "m2" }

        val (_, py, _) = MemoryGalaxyEngine.nodeLocal3D(pinned, clockSeconds = 0f, bloomProgress = 1f, animateDrift = false)
        val (_, oy, _) = MemoryGalaxyEngine.nodeLocal3D(outer, clockSeconds = 0f, bloomProgress = 1f, animateDrift = false)
        assertTrue("Pinned Core star should hover higher in 3D than outer star ($py vs $oy)", py > oy)

        // Near point (-z in front when yaw=0, pitch=0) has smaller depth and larger perspective scale than far point (+z)
        val near = MemoryGalaxyEngine.project3DPoint(0f, 0f, -0.8f, 1080f, 1920f, yawRad = 0f, pitchRad = 0f, zoom = 1f)
        val far = MemoryGalaxyEngine.project3DPoint(0f, 0f, 0.8f, 1080f, 1920f, yawRad = 0f, pitchRad = 0f, zoom = 1f)
        assertTrue(near.visible && far.visible)
        assertTrue("Expected near depth (${near.depth}) < far depth (${far.depth})", near.depth < far.depth)
        assertTrue("Expected near scale (${near.scale}) > far scale (${far.scale})", near.scale > far.scale)

        // Elevated point projects higher (smaller screenY) and closer (smaller depth) when looking down from above
        val high = MemoryGalaxyEngine.project3DPoint(0.2f, 0.4f, 0f, 1080f, 1920f, yawRad = 0f, pitchRad = 0.4f, zoom = 1f)
        val plane = MemoryGalaxyEngine.project3DPoint(0.2f, 0f, 0f, 1080f, 1920f, yawRad = 0f, pitchRad = 0.4f, zoom = 1f)
        assertTrue("Expected elevated 3D star higher on screen (${high.screenY} < ${plane.screenY})", high.screenY < plane.screenY)
        assertTrue("Expected elevated 3D star closer to camera (${high.depth} < ${plane.depth})", high.depth < plane.depth)

        // Looking down at a tilted disk (pitch > 0): near edge (z < 0) sits lower on screen than far edge (z > 0)
        val frontEdge = MemoryGalaxyEngine.project3DPoint(0f, 0f, -0.8f, 1080f, 1920f, yawRad = 0f, pitchRad = 0.58f, zoom = 1f)
        val backEdge = MemoryGalaxyEngine.project3DPoint(0f, 0f, 0.8f, 1080f, 1920f, yawRad = 0f, pitchRad = 0.58f, zoom = 1f)
        assertTrue("Expected near edge closer (${frontEdge.depth} < ${backEdge.depth})", frontEdge.depth < backEdge.depth)
        assertTrue("Expected near edge lower on screen (${frontEdge.screenY} > ${backEdge.screenY})", frontEdge.screenY > backEdge.screenY)

        // 3D focus yaw centers any point across all four quadrants horizontally and brings it to the near/front side
        val originDepth = MemoryGalaxyEngine.project3DPoint(0f, 0f, 0f, 1080f, 1920f, yawRad = 0f, pitchRad = 0.58f, zoom = 1f).depth
        listOf(
            0.6f to 0.5f,
            -0.6f to 0.5f,
            0.6f to -0.5f,
            -0.6f to -0.5f,
            0f to 0.7f,
        ).forEach { (lx, lz) ->
            val yaw = MemoryGalaxyEngine.compute3DFocusYaw(lx, lz)
            val focused = MemoryGalaxyEngine.project3DPoint(lx, 0f, lz, 1080f, 1920f, yawRad = yaw, pitchRad = 0.58f, zoom = 1f)
            assertEquals("Expected centered screenX for ($lx, $lz)", 540f, focused.screenX, 0.1f)
            assertTrue("Expected focused star on front side of core (${focused.depth} < $originDepth) for ($lx, $lz)", focused.depth < originDepth)
        }
        assertEquals(1.23f, MemoryGalaxyEngine.compute3DFocusYaw(0f, 0f, fallbackYaw = 1.23f), 0.001f)

        // 3D Bezier curve midpoint lifts cleanly along control Y
        val (mx, my, mz) = MemoryGalaxyEngine.quadraticBezierPoint3D(
            0f, 0f, 0f,
            0.5f, 0.4f, 0.5f,
            1f, 0f, 1f,
            0.5f,
        )
        assertEquals(0.5f, mx, 0.001f)
        assertEquals(0.2f, my, 0.001f)
        assertEquals(0.5f, mz, 0.001f)
    }
}
