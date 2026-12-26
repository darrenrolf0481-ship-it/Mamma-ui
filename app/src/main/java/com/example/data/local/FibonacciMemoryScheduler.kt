package com.example.data.local

/**
 * Pass 1 non-destructive Fibonacci-spaced retention & ranking scheduler (Episode #176).
 *
 * Hard invariants:
 * - ZERO delete API: row counts are strictly invariant.
 * - `inner_spiral` (stages 0..4) and `outer_sweep` (stages 5..8) are labels only.
 * - Endocrine salience is DECOUPLED (weight = 0.0 in Pass 1).
 * - Legacy `SAGE_v7.3_HARDENED` constants (0.618 / 0.85 / 0.90 / 0.78) are NOT carried over.
 * - Provenance & quarantine gates from `MIGRATION_3_4_SECURITY` remain absolute.
 */
data class FibonacciMemoryState(
    val memoryId: String,
    val stage: Int = 0,
    val label: String = LABEL_INNER_SPIRAL,
    val lastReviewedMs: Long,
    val nextDueMs: Long,
    val reviewCount: Int = 0,
    val updatedAtMs: Long,
) {
    companion object {
        const val LABEL_INNER_SPIRAL = "inner_spiral"
        const val LABEL_OUTER_SWEEP = "outer_sweep"
    }
}

enum class ReviewTrigger {
    MANIFEST_INCLUSION,
    EXPLICIT_MEMORY_READ,
    EXPLICIT_PIN,
    BULK_AUTO_INJECT, // Explicitly ignored for stage advancement.
}

data class FibonacciRankResult(
    val memory: MemoryEntity,
    val eligible: Boolean,
    val excludeReason: String?,
    val allowlistOverride: Boolean,
    val fibStage: Int,
    val fibLabel: String,
    val fibWeight: Double,
    val isDue: Boolean,
    val keywordScore: Int,
    val combinedScore: Double,
)

object FibonacciMemoryScheduler {
    /** Fixed Fibonacci day intervals: stages 0..8, capped at 55 days. */
    val INTERVAL_DAYS: List<Int> = listOf(1, 2, 3, 5, 8, 13, 21, 34, 55)
    private const val MS_PER_DAY = 86_400_000L
    const val MAX_STAGE = 8
    const val INNER_SPIRAL_MAX_STAGE = 4

    /** Pass 1 strictly locks endocrine weight to 0.0. */
    const val PASS_1_ENDOCRINE_WEIGHT = 0.0

    fun labelForStage(stage: Int): String =
        if (stage.coerceIn(0, MAX_STAGE) <= INNER_SPIRAL_MAX_STAGE) {
            FibonacciMemoryState.LABEL_INNER_SPIRAL
        } else {
            FibonacciMemoryState.LABEL_OUTER_SWEEP
        }

    fun intervalMsForStage(stage: Int): Long =
        INTERVAL_DAYS[stage.coerceIn(0, MAX_STAGE)].toLong() * MS_PER_DAY

    fun initialState(memoryId: String, nowMs: Long): FibonacciMemoryState =
        FibonacciMemoryState(
            memoryId = memoryId,
            stage = 0,
            label = FibonacciMemoryState.LABEL_INNER_SPIRAL,
            lastReviewedMs = nowMs,
            nextDueMs = nowMs + intervalMsForStage(0),
            reviewCount = 0,
            updatedAtMs = nowMs,
        )

    /**
     * Advances a memory's Fibonacci stage ONLY on manifest-logged inclusion or explicit
     * `memory_read`/pin — never on bulk auto-inject dumps. Never deletes or modifies raw rows.
     */
    fun recordReview(
        state: FibonacciMemoryState,
        trigger: ReviewTrigger,
        nowMs: Long,
        isPinnedVerifiedCore: Boolean = false,
    ): FibonacciMemoryState {
        if (trigger == ReviewTrigger.BULK_AUTO_INJECT) return state
        val nextStage = if (isPinnedVerifiedCore) {
            (state.stage + 1).coerceAtMost(INNER_SPIRAL_MAX_STAGE)
        } else {
            (state.stage + 1).coerceAtMost(MAX_STAGE)
        }
        return state.copy(
            stage = nextStage,
            label = labelForStage(nextStage),
            lastReviewedMs = nowMs,
            nextDueMs = nowMs + intervalMsForStage(nextStage),
            reviewCount = state.reviewCount + 1,
            updatedAtMs = nowMs,
        )
    }

    /**
     * Computes baseline retrieval weight for an already-eligible item.
     * Inner spiral items get a higher baseline; due items get a rehearsal boost when they match a query.
     * Note: a due item with keywordScore == 0 is NOT forced into prompt injection.
     */
    fun computeWeight(
        state: FibonacciMemoryState,
        nowMs: Long,
        isPinnedVerifiedCore: Boolean,
    ): Pair<Double, Boolean> {
        val isDue = nowMs >= state.nextDueMs
        val stageWeight = if (isPinnedVerifiedCore) {
            1.5
        } else {
            1.0 + (MAX_STAGE - state.stage.coerceIn(0, MAX_STAGE)) * 0.15
        }
        val dueBoost = if (isDue) 0.5 else 0.0
        return (stageWeight + dueBoost + PASS_1_ENDOCRINE_WEIGHT) to isDue
    }

    /**
     * Ranks memories for a query under absolute `MIGRATION_3_4_SECURITY` eligibility rules.
     * When [useFibonacci] is false, runs the control keyword-only ranking.
     */
    fun rankForQuery(
        query: String,
        memories: List<MemoryEntity>,
        states: Map<String, FibonacciMemoryState>,
        nowMs: Long,
        useFibonacci: Boolean,
        legacyCoreAllowlist: Set<String> = SecurityContextPolicy.LEGACY_CORE_ALLOWLIST,
    ): List<FibonacciRankResult> {
        val tokens = query.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 }
            .toSet()

        return memories.map { memory ->
            val decision = SecurityContextPolicy.evaluateEligibility(
                id = memory.id,
                provenanceRaw = memory.provenance,
                isQuarantined = memory.isQuarantined,
                legacyCoreAllowlist = legacyCoreAllowlist,
            )
            val state = states[memory.id] ?: initialState(memory.id, nowMs)
            val isPinnedCore = memory.pinned && memory.provenance == Provenance.VERIFIED.name
            when (decision) {
                is EligibilityDecision.Exclude -> FibonacciRankResult(
                    memory = memory,
                    eligible = false,
                    excludeReason = decision.reason,
                    allowlistOverride = false,
                    fibStage = state.stage,
                    fibLabel = state.label,
                    fibWeight = 0.0,
                    isDue = false,
                    keywordScore = 0,
                    combinedScore = Double.NEGATIVE_INFINITY,
                )
                is EligibilityDecision.IncludeAsFact -> {
                    val haystack = "${memory.title} ${memory.body} ${memory.tags}".lowercase()
                    val kw = tokens.count { haystack.contains(it) }
                    val (fibWeight, isDue) = if (useFibonacci) {
                        computeWeight(state, nowMs, isPinnedCore)
                    } else {
                        0.0 to false
                    }
                    // Due items never force injection when keywordScore == 0 (unless pinned core).
                    val combined = if (useFibonacci && (kw > 0 || isPinnedCore)) {
                        kw.toDouble() + fibWeight
                    } else {
                        kw.toDouble()
                    }
                    FibonacciRankResult(
                        memory = memory,
                        eligible = true,
                        excludeReason = null,
                        allowlistOverride = decision.allowlistOverride,
                        fibStage = state.stage,
                        fibLabel = state.label,
                        fibWeight = fibWeight,
                        isDue = isDue,
                        keywordScore = kw,
                        combinedScore = combined,
                    )
                }
                EligibilityDecision.IncludeAsLabeledTranscript -> {
                    val haystack = "${memory.title} ${memory.body} ${memory.tags}".lowercase()
                    val kw = tokens.count { haystack.contains(it) }
                    val (fibWeight, isDue) = if (useFibonacci) {
                        computeWeight(state, nowMs, isPinnedVerifiedCore = false)
                    } else {
                        0.0 to false
                    }
                    val combined = if (useFibonacci && kw > 0) kw.toDouble() + fibWeight else kw.toDouble()
                    FibonacciRankResult(
                        memory = memory,
                        eligible = true,
                        excludeReason = null,
                        allowlistOverride = false,
                        fibStage = state.stage,
                        fibLabel = state.label,
                        fibWeight = fibWeight,
                        isDue = isDue,
                        keywordScore = kw,
                        combinedScore = combined,
                    )
                }
            }
        }
    }
}
