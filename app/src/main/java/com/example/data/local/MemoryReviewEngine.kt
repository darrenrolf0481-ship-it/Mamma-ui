package com.example.data.local

import java.util.UUID

/**
 * Owner-local review queue filters for Phase 2 Memory Review Center.
 * Defaults to [PINNED_EXCLUDED] so excluded pinned memories are prioritized first.
 */
enum class MemoryReviewFilter(val label: String) {
    PINNED_EXCLUDED("Pinned Excluded"),
    PENDING("Pending"),
    LEGACY_UNREVIEWED("Legacy"),
    PRESENTED_UNVERIFIED("Presented"),
    ALLOWLISTED("Exceptions"),
    VERIFIED("Verified"),
    TRANSCRIPT("Experience"),
    LORE("Lore"),
    UNKNOWN("Unknown"),
    QUARANTINED("Quarantined"),
}

/**
 * Explicit review actions. Crucially separates **recall permission** from **factual verification**:
 * - [ALLOW_RECALL_EXCEPTION]: grants recall eligibility to a `LEGACY_UNREVIEWED` row via the
 *   owner-managed allowlist **without** relabeling it `VERIFIED`.
 * - [MARK_EXPERIENCE_TRANSCRIPT]: marks a row `TRANSCRIPT` so the companion can remember a past
 *   belief, question, or conversation **without** certifying its contents as factual truth.
 * - [VERIFY_FACT]: explicitly certifies contents as objectively factual (`VERIFIED`).
 * - [RELEASE_QUARANTINE]: strictly separate action, never bundled in bulk actions.
 */
enum class MemoryReviewAction(val label: String, val historyCode: String, val allowsBulk: Boolean) {
    ALLOW_RECALL_EXCEPTION("Allow Recall (Keep Label)", "ALLOW_RECALL_EXCEPTION", allowsBulk = true),
    REMOVE_RECALL_EXCEPTION("Remove Exception", "REMOVE_RECALL_EXCEPTION", allowsBulk = false),
    MARK_EXPERIENCE_TRANSCRIPT("Remember as Experience", "MARK_EXPERIENCE_TRANSCRIPT", allowsBulk = true),
    VERIFY_FACT("Verify as Fact", "VERIFY_FACT", allowsBulk = true),
    CLASSIFY_LORE("Classify as Lore", "CLASSIFY_LORE", allowsBulk = false),
    RECLASSIFY_PRESENTED("Return to Presented", "RECLASSIFY_PRESENTED", allowsBulk = false),
    DEFER("Defer", "DEFER", allowsBulk = false),
    REJECT("Reject (Keep Excluded)", "REJECT", allowsBulk = false),
    RELEASE_QUARANTINE("Release Quarantine", "RELEASE_QUARANTINE", allowsBulk = false),
}

data class BulkReviewCandidate(
    val recordId: String,
    val versionAtPreview: Long,
    val previousProvenance: String,
)

data class BulkReviewPreview(
    val batchId: String,
    val action: MemoryReviewAction,
    val filterLabel: String,
    val candidates: List<BulkReviewCandidate>,
    val skippedQuarantined: Int,
    val skippedUnknown: Int,
    val skippedIneligibleType: Int,
    val skippedAlreadyMatching: Int,
) {
    val totalToApply: Int get() = candidates.size
}

data class BulkReviewResult(
    val batchId: String,
    val appliedCount: Int,
    val skippedStaleCount: Int,
    val skippedQuarantinedCount: Int,
    val skippedUnknownCount: Int,
)

data class ReviewDecisionResult(
    val applied: Boolean,
    val reason: String,
)

object MemoryReviewEngine {
    const val ACTOR_OWNER_LOCAL = "owner_local"

    fun filterRows(
        memories: List<MemoryEntity>,
        filter: MemoryReviewFilter,
        legacyAllowlist: Set<String> = SecurityContextPolicy.LEGACY_CORE_ALLOWLIST,
    ): List<MemoryEntity> {
        return memories.filter { m ->
            val rawCat = MemoryAuditRunner.classifyRaw(m.provenance)
            val decision = SecurityContextPolicy.evaluateEligibility(
                id = m.id,
                provenanceRaw = m.provenance,
                isQuarantined = m.isQuarantined,
                legacyCoreAllowlist = legacyAllowlist,
            )
            when (filter) {
                MemoryReviewFilter.PINNED_EXCLUDED -> m.pinned && decision is EligibilityDecision.Exclude
                MemoryReviewFilter.PENDING ->
                    rawCat == MemoryAuditCategory.PRESENTED_UNVERIFIED ||
                        rawCat == MemoryAuditCategory.LEGACY_UNREVIEWED
                MemoryReviewFilter.LEGACY_UNREVIEWED -> rawCat == MemoryAuditCategory.LEGACY_UNREVIEWED
                MemoryReviewFilter.PRESENTED_UNVERIFIED -> rawCat == MemoryAuditCategory.PRESENTED_UNVERIFIED
                MemoryReviewFilter.ALLOWLISTED -> m.id in legacyAllowlist
                MemoryReviewFilter.VERIFIED -> rawCat == MemoryAuditCategory.VERIFIED
                MemoryReviewFilter.TRANSCRIPT -> rawCat == MemoryAuditCategory.TRANSCRIPT
                MemoryReviewFilter.LORE -> rawCat == MemoryAuditCategory.LORE
                MemoryReviewFilter.UNKNOWN -> rawCat == MemoryAuditCategory.UNKNOWN
                MemoryReviewFilter.QUARANTINED -> m.isQuarantined
            }
        }
    }

    /**
     * Builds a snapshot-bound preview for an owner-approved bulk action.
     * Invariants:
     * - Quarantined rows are ALWAYS skipped (must be released separately).
     * - UNKNOWN raw provenance rows are ALWAYS skipped (must be reviewed individually).
     * - [MemoryReviewAction.ALLOW_RECALL_EXCEPTION] applies ONLY to `LEGACY_UNREVIEWED` rows.
     */
    fun buildBulkPreview(
        visibleRows: List<MemoryEntity>,
        filterLabel: String,
        action: MemoryReviewAction,
        legacyAllowlist: Set<String> = SecurityContextPolicy.LEGACY_CORE_ALLOWLIST,
        batchId: String = UUID.randomUUID().toString(),
    ): BulkReviewPreview {
        require(action.allowsBulk) { "Action ${action.name} cannot be executed in bulk." }

        val candidates = mutableListOf<BulkReviewCandidate>()
        var skippedQuarantined = 0
        var skippedUnknown = 0
        var skippedIneligibleType = 0
        var skippedAlreadyMatching = 0

        for (row in visibleRows) {
            if (row.isQuarantined) {
                skippedQuarantined += 1
                continue
            }
            val rawCat = MemoryAuditRunner.classifyRaw(row.provenance)
            if (rawCat == MemoryAuditCategory.UNKNOWN) {
                skippedUnknown += 1
                continue
            }
            when (action) {
                MemoryReviewAction.ALLOW_RECALL_EXCEPTION -> {
                    if (rawCat != MemoryAuditCategory.LEGACY_UNREVIEWED) {
                        skippedIneligibleType += 1
                        continue
                    }
                    if (row.id in legacyAllowlist) {
                        skippedAlreadyMatching += 1
                        continue
                    }
                }
                MemoryReviewAction.MARK_EXPERIENCE_TRANSCRIPT -> {
                    if (rawCat == MemoryAuditCategory.TRANSCRIPT) {
                        skippedAlreadyMatching += 1
                        continue
                    }
                }
                MemoryReviewAction.VERIFY_FACT -> {
                    if (rawCat == MemoryAuditCategory.VERIFIED) {
                        skippedAlreadyMatching += 1
                        continue
                    }
                }
                else -> error("Unsupported bulk action: $action")
            }
            candidates.add(
                BulkReviewCandidate(
                    recordId = row.id,
                    versionAtPreview = row.updatedAt,
                    previousProvenance = row.provenance,
                )
            )
        }

        return BulkReviewPreview(
            batchId = batchId,
            action = action,
            filterLabel = filterLabel,
            candidates = candidates,
            skippedQuarantined = skippedQuarantined,
            skippedUnknown = skippedUnknown,
            skippedIneligibleType = skippedIneligibleType,
            skippedAlreadyMatching = skippedAlreadyMatching,
        )
    }

    fun targetProvenanceFor(action: MemoryReviewAction, currentProvenance: String): String = when (action) {
        MemoryReviewAction.VERIFY_FACT -> Provenance.VERIFIED.name
        MemoryReviewAction.MARK_EXPERIENCE_TRANSCRIPT -> Provenance.TRANSCRIPT.name
        MemoryReviewAction.CLASSIFY_LORE -> Provenance.LORE.name
        MemoryReviewAction.RECLASSIFY_PRESENTED -> Provenance.PRESENTED_UNVERIFIED.name
        MemoryReviewAction.ALLOW_RECALL_EXCEPTION,
        MemoryReviewAction.REMOVE_RECALL_EXCEPTION,
        MemoryReviewAction.DEFER,
        MemoryReviewAction.REJECT,
        MemoryReviewAction.RELEASE_QUARANTINE,
        -> currentProvenance
    }
}
