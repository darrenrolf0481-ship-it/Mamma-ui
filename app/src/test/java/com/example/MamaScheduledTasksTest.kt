package com.example

import com.example.alarm.MamaScheduledTaskStore
import com.example.alarm.ScheduledCadence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

class MamaScheduledTasksTest {

    @Test
    fun starterJobsSeedOffByDefaultAndMatchGirlsBlueprint() {
        val file = File.createTempFile("mama_tasks_test_", ".json").apply {
            deleteOnExit()
            delete()
        }
        val store = MamaScheduledTaskStore(file)
        val tasks = store.loadAll()

        assertEquals(3, tasks.size)
        assertTrue("All starter jobs must default OFF", tasks.none { it.enabled })
        assertTrue(tasks.any { it.jobId == "mama_morning_check" && it.hour == 8 && it.minute == 0 })
        assertTrue(tasks.any { it.jobId == "mama_nightly_consolidation" && it.hour == 21 && it.minute == 30 })
        assertTrue(tasks.any { it.jobId == "mama_shelf_audit" && it.cadence == ScheduledCadence.WEEKLY && it.weekdayIso == 7 && it.hour == 11 })
    }

    @Test
    fun sisterProposalStartsOffPendingApprovalAndKillAllDisablesEveryTask() {
        val file = File.createTempFile("mama_tasks_prop_", ".json").apply {
            deleteOnExit()
            delete()
        }
        val store = MamaScheduledTaskStore(file)

        val proposed = store.addOrPropose(
            title = "Midday Grounding",
            taskPrompt = "Draft a 2-line grounding check for Darren.",
            cadence = ScheduledCadence.DAILY,
            hour = 13,
            minute = 15,
            skills = listOf("adhd_task_planner"),
            proposedBySister = true,
        ).getOrThrow()

        assertFalse("Sister-proposed task must NEVER auto-enable", proposed.enabled)
        assertTrue("Sister-proposed task must be pending Darren approval", proposed.pendingApproval)
        assertTrue(proposed.proposedBySister)

        // Darren approves & enables
        val approved = store.setEnabled(proposed.jobId, true)!!
        assertTrue(approved.enabled)
        assertFalse(approved.pendingApproval)

        // Cannot delete built-in starter jobs, CAN delete custom job
        assertFalse(store.deleteCustomTask("mama_morning_check"))

        // 1-tap Kill All disables everything
        val afterKill = store.disableAll()
        assertTrue(afterKill.none { it.enabled })
        assertTrue(store.deleteCustomTask(proposed.jobId))
    }

    @Test
    fun computeNextDelayHandlesDailyWeeklyAndInterval() {
        val now = ZonedDateTime.of(2026, 12, 18, 10, 0, 0, 0, ZoneId.of("UTC"))
        val file = File.createTempFile("mama_tasks_delay_", ".json").apply {
            deleteOnExit()
            delete()
        }
        val tasks = MamaScheduledTaskStore(file).loadAll()
        val morning = tasks.first { it.jobId == "mama_morning_check" }
        val nightly = tasks.first { it.jobId == "mama_nightly_consolidation" }
        val shelf = tasks.first { it.jobId == "mama_shelf_audit" }

        // Morning 08:00 already passed at 10:00 -> 22h away
        assertEquals(22L * 3_600_000L, MamaScheduledTaskStore.computeNextDelayMillis(morning, now))
        // Nightly 21:30 -> 11.5h away
        assertEquals((11L * 60 + 30L) * 60_000L, MamaScheduledTaskStore.computeNextDelayMillis(nightly, now))
        // Shelf Audit Sun 11:00 (Dec 18 2026 is Friday -> Sunday Dec 20 is 49h away)
        assertEquals(49L * 3_600_000L, MamaScheduledTaskStore.computeNextDelayMillis(shelf, now))
    }
}
