package com.example.data.local

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Raw provenance classification bucket for Phase 1 read-only inventory.
 *
 * [UNKNOWN] is preserved *before* [Provenance.parseOrLegacy] fallback so unexpected labels
 * are counted accurately without printing or retaining their raw values.
 */
enum class MemoryAuditCategory(val label: String) {
    VERIFIED("VERIFIED"),
    PRESENTED_UNVERIFIED("PRESENTED_UNVERIFIED"),
    TRANSCRIPT("TRANSCRIPT"),
    LORE("LORE"),
    LEGACY_UNREVIEWED("LEGACY_UNREVIEWED"),
    UNKNOWN("UNKNOWN"),
}

data class MemoryAuditCategoryCount(
    val category: MemoryAuditCategory,
    val total: Int,
    val quarantined: Int,
    val pinned: Int,
)

/**
 * Strictly counts-only snapshot of the local `memories` table.
 * Contains no IDs, titles, bodies, tags, reasons, hashes, secrets, raw unknown labels,
 * or participant breakdowns.
 */
data class MemoryAuditReport(
    val auditedAtEpochMs: Long,
    val categories: List<MemoryAuditCategoryCount>,
    val totalRows: Int,
    val quarantinedTotal: Int,
    val pinnedTotal: Int,
    val eligibleByCurrentPolicy: Int,
    val eligibleByLegacyAllowlist: Int,
    val excludedTotal: Int,
    val pinnedButExcluded: Int,
    val legacyAllowlistSize: Int,
    val outOfScopeStores: List<String> = DEFAULT_OUT_OF_SCOPE_STORES,
) {
    val eligibleTotal: Int get() = eligibleByCurrentPolicy + eligibleByLegacyAllowlist

    fun toAggregateJsonMap(): Map<String, Any?> = linkedMapOf(
        "scope" to "local_memories_only",
        "auditedAtUtc" to MemoryAuditRunner.formatTimestampUtc(auditedAtEpochMs),
        "auditedAtEpochMs" to auditedAtEpochMs,
        "totalRows" to totalRows,
        "categories" to categories.map { c ->
            linkedMapOf(
                "category" to c.category.name,
                "total" to c.total,
                "quarantined" to c.quarantined,
                "pinned" to c.pinned,
            )
        },
        "overlapping" to linkedMapOf(
            "quarantined" to quarantinedTotal,
            "pinned" to pinnedTotal,
            "pinnedButExcluded" to pinnedButExcluded,
        ),
        "eligibility" to linkedMapOf(
            "eligibleByCurrentPolicy" to eligibleByCurrentPolicy,
            "eligibleByLegacyAllowlist" to eligibleByLegacyAllowlist,
            "eligibleTotal" to eligibleTotal,
            "excluded" to excludedTotal,
            "legacyAllowlistSize" to legacyAllowlistSize,
        ),
        "eligibleEqualsRecalled" to false,
        "outOfScopeStores" to outOfScopeStores,
    )

    companion object {
        val DEFAULT_OUT_OF_SCOPE_STORES: List<String> = listOf(
            "journal_entries",
            "dreams",
            "chat_messages",
            "documents",
            "scoped_discord_notes",
            "backups",
            "supermemory",
        )
    }
}

sealed interface MemoryAuditState {
    data object Idle : MemoryAuditState
    data object Loading : MemoryAuditState
    data class Ready(val report: MemoryAuditReport) : MemoryAuditState
    data class Unavailable(val safeReason: String, val attemptedAtEpochMs: Long) : MemoryAuditState
}

object MemoryAuditRunner {
    private val UTC_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC)

    /**
     * Classifies a raw provenance column value strictly before [Provenance.parseOrLegacy] fallback.
     * Unexpected, null, or blank strings collapse into [MemoryAuditCategory.UNKNOWN] without
     * printing or storing the raw value.
     */
    fun classifyRaw(raw: String?): MemoryAuditCategory = when (raw) {
        Provenance.VERIFIED.name -> MemoryAuditCategory.VERIFIED
        Provenance.PRESENTED_UNVERIFIED.name -> MemoryAuditCategory.PRESENTED_UNVERIFIED
        Provenance.TRANSCRIPT.name -> MemoryAuditCategory.TRANSCRIPT
        Provenance.LORE.name -> MemoryAuditCategory.LORE
        Provenance.LEGACY_UNREVIEWED.name -> MemoryAuditCategory.LEGACY_UNREVIEWED
        else -> MemoryAuditCategory.UNKNOWN
    }

    /**
     * Computes a counts-only inventory from a single consistent projection read of `memories`.
     * Uses the real [SecurityContextPolicy.evaluateEligibility] and legacy allowlist.
     * Never retains or returns IDs or raw unknown labels.
     */
    fun compute(
        rows: List<MemoryAuditProjection>,
        legacyCoreAllowlist: Set<String> = SecurityContextPolicy.LEGACY_CORE_ALLOWLIST,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): MemoryAuditReport {
        val totals = IntArray(MemoryAuditCategory.entries.size)
        val quarantinedByCategory = IntArray(MemoryAuditCategory.entries.size)
        val pinnedByCategory = IntArray(MemoryAuditCategory.entries.size)

        var quarantinedTotal = 0
        var pinnedTotal = 0
        var eligibleByCurrentPolicy = 0
        var eligibleByLegacyAllowlist = 0
        var excludedTotal = 0
        var pinnedButExcluded = 0

        for (row in rows) {
            val category = classifyRaw(row.provenance)
            val idx = category.ordinal
            totals[idx] += 1
            if (row.isQuarantined) {
                quarantinedByCategory[idx] += 1
                quarantinedTotal += 1
            }
            if (row.pinned) {
                pinnedByCategory[idx] += 1
                pinnedTotal += 1
            }

            when (
                val decision = SecurityContextPolicy.evaluateEligibility(
                    id = row.id,
                    provenanceRaw = row.provenance,
                    isQuarantined = row.isQuarantined,
                    legacyCoreAllowlist = legacyCoreAllowlist,
                )
            ) {
                is EligibilityDecision.IncludeAsFact -> {
                    if (decision.allowlistOverride) {
                        eligibleByLegacyAllowlist += 1
                    } else {
                        eligibleByCurrentPolicy += 1
                    }
                }
                EligibilityDecision.IncludeAsLabeledTranscript -> {
                    eligibleByCurrentPolicy += 1
                }
                is EligibilityDecision.Exclude -> {
                    excludedTotal += 1
                    if (row.pinned) {
                        pinnedButExcluded += 1
                    }
                }
            }
        }

        val categoryCounts = MemoryAuditCategory.entries.map { cat ->
            val idx = cat.ordinal
            MemoryAuditCategoryCount(
                category = cat,
                total = totals[idx],
                quarantined = quarantinedByCategory[idx],
                pinned = pinnedByCategory[idx],
            )
        }

        return MemoryAuditReport(
            auditedAtEpochMs = nowEpochMs,
            categories = categoryCounts,
            totalRows = rows.size,
            quarantinedTotal = quarantinedTotal,
            pinnedTotal = pinnedTotal,
            eligibleByCurrentPolicy = eligibleByCurrentPolicy,
            eligibleByLegacyAllowlist = eligibleByLegacyAllowlist,
            excludedTotal = excludedTotal,
            pinnedButExcluded = pinnedButExcluded,
            legacyAllowlistSize = legacyCoreAllowlist.size,
        )
    }

    /**
     * Executes a read-only audit snapshot and maps any error to a safe unavailable reason.
     * Never substitutes zero for a failed query.
     */
    suspend fun run(
        readRows: suspend () -> List<MemoryAuditProjection>,
        legacyCoreAllowlist: Set<String> = SecurityContextPolicy.LEGACY_CORE_ALLOWLIST,
        clock: () -> Long = { System.currentTimeMillis() },
    ): MemoryAuditState {
        return try {
            val rows = readRows()
            MemoryAuditState.Ready(
                compute(
                    rows = rows,
                    legacyCoreAllowlist = legacyCoreAllowlist,
                    nowEpochMs = clock(),
                )
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: SecurityException) {
            MemoryAuditState.Unavailable(
                safeReason = "access_denied",
                attemptedAtEpochMs = clock(),
            )
        } catch (e: IllegalStateException) {
            MemoryAuditState.Unavailable(
                safeReason = "database_unavailable",
                attemptedAtEpochMs = clock(),
            )
        } catch (_: Exception) {
            MemoryAuditState.Unavailable(
                safeReason = "database_read_failed",
                attemptedAtEpochMs = clock(),
            )
        }
    }

    fun formatTimestampUtc(epochMs: Long): String =
        UTC_FORMATTER.format(Instant.ofEpochMilli(epochMs))
}
