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
}
