package com.example.data

import com.example.data.local.MemoryEntity
import com.example.data.local.Provenance
import org.junit.Assert.*
import org.junit.Test

class TranscriptRecallTest {
    private val room = "123456789012345678"
    private fun log(day: String = "2026-12-28", time: Long = 2L) = MemoryEntity(
        id = "discord-obs-$room-$day",
        title = "[SAGE-MAMA:SPIRITUAL-SOCIETY] Discord Observer Log — $day (#$room)",
        body = "opening " + "x".repeat(3200) + " closing",
        tags = "discord-observer,sage-mama,spiritual-society",
        createdAt = time, updatedAt = time,
        provenance = Provenance.PRESENTED_UNVERIFIED.name
    )

    @Test fun ownerOnlyViewDoesNotPromoteOrModifyOriginal() {
        val original = log()
        val view = requireNotNull(TranscriptRecall.view(original, true))
        assertEquals(Provenance.TRANSCRIPT.name, view.provenance)
        assertEquals(Provenance.PRESENTED_UNVERIFIED.name, original.provenance)
        assertEquals(original.body, view.body)
        assertNull(TranscriptRecall.view(original, false))
        assertNull(TranscriptRecall.view(view, false))
        assertFalse(TranscriptRecall.readable(original))
        assertTrue(TranscriptRecall.readable(view))
    }

    @Test fun quarantineAndProvenanceRemainEffective() {
        val held = requireNotNull(TranscriptRecall.view(log().copy(isQuarantined = true), true))
        assertFalse(TranscriptRecall.readable(held))
        assertEquals("Memory unavailable.", TranscriptRecall.page(held, 0))
        assertNull(TranscriptRecall.view(log().copy(tags = "discord-observer"), true))
        assertNull(TranscriptRecall.view(log().copy(id = "unrelated"), true))
        assertNull(TranscriptRecall.view(log().copy(provenance = Provenance.LORE.name), true))
        val other = log().copy(id = "note", title = "note", tags = "")
        assertFalse(TranscriptRecall.readable(requireNotNull(TranscriptRecall.view(other, true))))
    }

    @Test fun recentScopeAndPagedRead() {
        val row = requireNotNull(TranscriptRecall.view(log(), true))
        val old = requireNotNull(TranscriptRecall.view(log("2026-12-27", 1L), true))
        val rows = listOf(old, row)
        assertEquals(row, TranscriptRecall.prioritize(rows, "what happened last night?").first())
        assertEquals(listOf(old), TranscriptRecall.prioritize(rows, "discord 2026-12-27"))
        assertTrue(TranscriptRecall.prioritize(rows, "discord 999999999999999999").isEmpty())
        assertTrue(TranscriptRecall.preview(row, 600, "last night").endsWith("closing"))
        assertTrue(TranscriptRecall.preview(row, 400, "opening").startsWith("opening"))
        assertTrue(TranscriptRecall.page(row, 0).contains("nextOffset=3000"))
        assertTrue(TranscriptRecall.page(row, 3000).contains("closing"))
        assertTrue(TranscriptRecall.page(row, 3000).contains(TranscriptRecall.LABEL))
        assertEquals("Memory unavailable.", TranscriptRecall.page(row, Int.MAX_VALUE))
    }
}