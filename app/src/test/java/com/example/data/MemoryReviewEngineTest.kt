package com.example.data

import com.example.data.local.MemoryEntity
import com.example.data.local.MemoryReviewAction
import com.example.data.local.MemoryReviewEngine
import com.example.data.local.MemoryReviewFilter
import com.example.data.local.Provenance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryReviewEngineTest {

    private fun mem(
        id: String,
        provenance: String,
        pinned: Boolean = false,
        quarantined: Boolean = false,
        updatedAt: Long = 100L,
    ) = MemoryEntity(
        id = id,
        title = "Title $id",
        body = "Body $id",
        tags = "",
        pinned = pinned,
        createdAt = 1L,
        updatedAt = updatedAt,
        provenance = provenance,
        isQuarantined = quarantined,
    )

    @Test
    fun pinnedExcludedFilterPrioritizesExcludedPinnedRowsAndRespectsAllowlist() {
        val rows = listOf(
            mem("leg-pin-1", Provenance.LEGACY_UNREVIEWED.name, pinned = true),
            mem("leg-pin-allow", Provenance.LEGACY_UNREVIEWED.name, pinned = true),
            mem("pres-pin", Provenance.PRESENTED_UNVERIFIED.name, pinned = true),
            mem("ver-pin", Provenance.VERIFIED.name, pinned = true),
            mem("tr-pin", Provenance.TRANSCRIPT.name, pinned = true),
            mem("ver-pin-quar", Provenance.VERIFIED.name, pinned = true, quarantined = true),
            mem("leg-unpin", Provenance.LEGACY_UNREVIEWED.name, pinned = false),
        )
        val allowlist = setOf("leg-pin-allow")
        val pinnedExcluded = MemoryReviewEngine.filterRows(rows, MemoryReviewFilter.PINNED_EXCLUDED, allowlist)
        assertEquals(setOf("leg-pin-1", "pres-pin", "ver-pin-quar"), pinnedExcluded.map { it.id }.toSet())

        val allowlisted = MemoryReviewEngine.filterRows(rows, MemoryReviewFilter.ALLOWLISTED, allowlist)
        assertEquals(listOf("leg-pin-allow"), allowlisted.map { it.id })
    }

    @Test
    fun bulkPreviewAlwaysSkipsQuarantinedUnknownAndRespectsRecallVsFactDistinction() {
        val rows = listOf(
            mem("leg-1", Provenance.LEGACY_UNREVIEWED.name, pinned = true, updatedAt = 10L),
            mem("leg-allow", Provenance.LEGACY_UNREVIEWED.name, pinned = true, updatedAt = 20L),
            mem("pres-1", Provenance.PRESENTED_UNVERIFIED.name, pinned = true, updatedAt = 30L),
            mem("quar-1", Provenance.LEGACY_UNREVIEWED.name, pinned = true, quarantined = true, updatedAt = 40L),
            mem("unk-1", "CUSTOM_UNKNOWN", pinned = true, updatedAt = 50L),
        )
        val allowlist = setOf("leg-allow")

        val allowPreview = MemoryReviewEngine.buildBulkPreview(
            visibleRows = rows,
            filterLabel = "Pinned Excluded",
            action = MemoryReviewAction.ALLOW_RECALL_EXCEPTION,
            legacyAllowlist = allowlist,
            batchId = "batch-1",
        )
        assertEquals(listOf("leg-1"), allowPreview.candidates.map { it.recordId })
        assertEquals(1, allowPreview.skippedQuarantined)
        assertEquals(1, allowPreview.skippedUnknown)
        assertEquals(1, allowPreview.skippedIneligibleType) // pres-1
        assertEquals(1, allowPreview.skippedAlreadyMatching) // leg-allow

        val expPreview = MemoryReviewEngine.buildBulkPreview(
            visibleRows = rows,
            filterLabel = "Pinned Excluded",
            action = MemoryReviewAction.MARK_EXPERIENCE_TRANSCRIPT,
            legacyAllowlist = allowlist,
            batchId = "batch-2",
        )
        assertEquals(setOf("leg-1", "leg-allow", "pres-1"), expPreview.candidates.map { it.recordId }.toSet())
        assertEquals(1, expPreview.skippedQuarantined)
        assertEquals(1, expPreview.skippedUnknown)
        assertEquals(Provenance.TRANSCRIPT.name, MemoryReviewEngine.targetProvenanceFor(MemoryReviewAction.MARK_EXPERIENCE_TRANSCRIPT, Provenance.LEGACY_UNREVIEWED.name))
        assertEquals(Provenance.LEGACY_UNREVIEWED.name, MemoryReviewEngine.targetProvenanceFor(MemoryReviewAction.ALLOW_RECALL_EXCEPTION, Provenance.LEGACY_UNREVIEWED.name))
        assertFalse(MemoryReviewAction.RELEASE_QUARANTINE.allowsBulk)
        assertTrue(MemoryReviewAction.ALLOW_RECALL_EXCEPTION.allowsBulk)
    }

    @Test(expected = IllegalArgumentException::class)
    fun bulkPreviewRejectsQuarantineReleaseAction() {
        MemoryReviewEngine.buildBulkPreview(
            visibleRows = listOf(mem("q1", Provenance.VERIFIED.name, quarantined = true)),
            filterLabel = "Quarantined",
            action = MemoryReviewAction.RELEASE_QUARANTINE,
        )
    }
}
