package com.example

import com.example.data.local.FibonacciMemoryScheduler
import com.example.data.local.FibonacciMemoryState
import com.example.data.local.MemoryEntity
import com.example.data.local.Provenance
import com.example.data.local.ReviewTrigger
import com.example.data.local.SecurityContextPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FibonacciMemoryTest {

    @Test
    fun stageTableMatchesExactFibonacciDaysAndCapsAt55() {
        assertEquals(listOf(1, 2, 3, 5, 8, 13, 21, 34, 55), FibonacciMemoryScheduler.INTERVAL_DAYS)
        var s = FibonacciMemoryScheduler.initialState("m1", 0L)
        repeat(20) { i ->
            s = FibonacciMemoryScheduler.recordReview(s, ReviewTrigger.EXPLICIT_MEMORY_READ, (i + 1) * 1_000L)
        }
        assertEquals(8, s.stage)
        assertEquals(FibonacciMemoryState.LABEL_OUTER_SWEEP, s.label)
        assertEquals(55L * 86_400_000L, s.nextDueMs - s.lastReviewedMs)
    }

    @Test
    fun bulkAutoInjectDoesNotAdvanceStage() {
        val s0 = FibonacciMemoryScheduler.initialState("m1", 1000L)
        val after = FibonacciMemoryScheduler.recordReview(s0, ReviewTrigger.BULK_AUTO_INJECT, 2000L)
        assertEquals(s0, after)
    }

    @Test
    fun provenanceAndQuarantineGatesAreAbsoluteOver365DayChurn() {
        val now0 = 0L
        val verified = MemoryEntity("v1", "Anchor", "golden baseline project alpha", "core", pinned = true, createdAt = 0L, updatedAt = 0L, provenance = Provenance.VERIFIED.name)
        val unverified = MemoryEntity("u1", "Unverified", "golden baseline project alpha", "note", pinned = true, createdAt = 0L, updatedAt = 0L, provenance = Provenance.PRESENTED_UNVERIFIED.name)
        val lore = MemoryEntity("l1", "Lore", "golden baseline project alpha", "lore", pinned = true, createdAt = 0L, updatedAt = 0L, provenance = Provenance.LORE.name)
        val quarantined = MemoryEntity("q1", "Quar", "golden baseline project alpha", "core", pinned = true, createdAt = 0L, updatedAt = 0L, provenance = Provenance.VERIFIED.name, isQuarantined = true)
        val vault = listOf(verified, unverified, lore, quarantined)
        val states = vault.associate { it.id to FibonacciMemoryScheduler.initialState(it.id, now0) }.toMutableMap()

        for (day in 1..365) {
            val t = now0 + day * 86_400_000L
            val ranked = FibonacciMemoryScheduler.rankForQuery("golden baseline alpha", vault, states, t, useFibonacci = true)
            val includedIds = ranked.filter { it.eligible }.map { it.memory.id }.toSet()
            assertTrue("v1" in includedIds)
            assertFalse("u1" in includedIds)
            assertFalse("l1" in includedIds)
            assertFalse("q1" in includedIds)
            // Advance eligible item on simulated inclusion.
            states["v1"] = FibonacciMemoryScheduler.recordReview(
                states.getValue("v1"),
                ReviewTrigger.MANIFEST_INCLUSION,
                t,
                isPinnedVerifiedCore = true,
            )
        }
        // Row count invariant & pinned VERIFIED core exempt from outer_sweep demotion.
        assertEquals(4, vault.size)
        assertEquals(FibonacciMemoryState.LABEL_INNER_SPIRAL, states.getValue("v1").label)
        assertTrue(states.getValue("v1").stage <= FibonacciMemoryScheduler.INNER_SPIRAL_MAX_STAGE)
    }

    @Test
    fun preRegisteredRecallAt8ExperimentControlVsFibonacci() {
        val t0 = 0L
        val tEval = 10L * 86_400_000L
        // 12 verified memories sharing the same keyword; 4 are active inner-spiral + due, 8 are stale outer-sweep.
        val memories = (1..12).map { i ->
            MemoryEntity(
                id = "m$i",
                title = "Topic $i",
                body = "shared alpha protocol record",
                tags = "tag",
                pinned = false,
                createdAt = t0,
                updatedAt = t0,
                provenance = Provenance.VERIFIED.name,
            )
        }
        val relevant = setOf("m1", "m2", "m3", "m4")
        val states = memories.associate { m ->
            val st = if (m.id in relevant) {
                // Inner spiral stage 1, due at tEval
                FibonacciMemoryState(m.id, stage = 1, label = FibonacciMemoryState.LABEL_INNER_SPIRAL, lastReviewedMs = t0, nextDueMs = tEval - 1_000L, reviewCount = 2, updatedAtMs = t0)
            } else {
                // Outer sweep stage 8, not due
                FibonacciMemoryState(m.id, stage = 8, label = FibonacciMemoryState.LABEL_OUTER_SWEEP, lastReviewedMs = tEval, nextDueMs = tEval + 55L * 86_400_000L, reviewCount = 9, updatedAtMs = tEval)
            }
            m.id to st
        }
        // Reverse input list so control tie-break picks stale m12..m5 first.
        val reversed = memories.reversed()
        val controlTop8 = FibonacciMemoryScheduler
            .rankForQuery("shared alpha protocol", reversed, states, tEval, useFibonacci = false)
            .filter { it.eligible }
            .sortedByDescending { it.combinedScore }
            .take(8)
            .map { it.memory.id }
        val fibTop8 = FibonacciMemoryScheduler
            .rankForQuery("shared alpha protocol", reversed, states, tEval, useFibonacci = true)
            .filter { it.eligible }
            .sortedByDescending { it.combinedScore }
            .take(8)
            .map { it.memory.id }

        val controlRecall = controlTop8.count { it in relevant }.toDouble() / relevant.size
        val fibRecall = fibTop8.count { it in relevant }.toDouble() / relevant.size
        assertEquals(0.0, controlRecall, 0.001)
        assertEquals(1.0, fibRecall, 0.001)
        assertTrue((fibRecall - controlRecall) >= 0.10)
        assertEquals(12_000, SecurityContextPolicy.PROMPT_CHAR_BUDGET_CHARS)
        assertEquals(0.0, FibonacciMemoryScheduler.PASS_1_ENDOCRINE_WEIGHT, 0.0)
    }
}
