package com.example.alarm

import com.example.agent.AgentJson
import com.example.agent.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.io.File
import java.security.SecureRandom
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

enum class MamaAlarmId(
    val id: String,
    val jobId: Int,
    val title: String,
    val scheduleLabel: String,
    val hour: Int,
    val minute: Int,
    val weekdayIso: Int? = null // 1=Mon..7=Sun, null=daily
) {
    MORNING_CHECK(
        id = "morning_check",
        jobId = 41010,
        title = "Morning Check",
        scheduleLabel = "Daily 08:00 local",
        hour = 8,
        minute = 0
    ),
    NIGHTLY_CONSOLIDATION(
        id = "nightly_consolidation",
        jobId = 41020,
        title = "Nightly Consolidation",
        scheduleLabel = "Daily 22:00 local",
        hour = 22,
        minute = 0
    ),
    WEEKLY_DIGEST(
        id = "weekly_digest",
        jobId = 41030,
        title = "Weekly Digest",
        scheduleLabel = "Sun 18:00 local",
        hour = 18,
        minute = 0,
        weekdayIso = 7
    );

    companion object {
        fun fromJobId(jobId: Int): MamaAlarmId? = entries.firstOrNull { it.jobId == jobId }
        fun fromId(id: String): MamaAlarmId? = entries.firstOrNull { it.id == id }
    }
}

data class MamaAlarmSnapshot(
    val memoryCount: Int,
    val journalCount: Int,
    val recentMemoryTitles: List<String> = emptyList(),
    val recentJournalDates: List<String> = emptyList(),
    val yesterdayJournalExcerpt: String = "",
    val todayJournalExcerpt: String = "",
    val missedAlarmNotices: List<String> = emptyList()
)

data class MamaAlarmReceipt(
    val runId: String,
    val alarmId: String,
    val title: String,
    val status: String, // "ok", "skipped_quiet_hours", "timeout", "cancelled", "error"
    val usedAi: Boolean,
    val startedAtUtc: String,
    val endedAtUtc: String,
    val durationMs: Long,
    val summary: String
)

/**
 * Pure-JVM alarm scheduling, quiet-hours policy, bounded 60-second wake runner,
 * and metadata-only audit logger for Mama's Home alarm clock.
 */
object MamaAlarmPolicy {
    const val WAKE_TIMEOUT_MS = 60_000L
    const val QUIET_START_HOUR = 23
    const val QUIET_END_HOUR = 7
    const val MISSED_FIRE_GRACE_MS = 15 * 60_000L
    private const val MIN_SCHEDULE_DELAY_MS = 60_000L

    private val random = SecureRandom()

    fun detectMissedFire(
        scheduledForMs: Long,
        lastRunMs: Long,
        nowMs: Long,
        graceMs: Long = MISSED_FIRE_GRACE_MS
    ): Boolean {
        if (scheduledForMs <= 0L) return false
        if (lastRunMs >= scheduledForMs) return false
        return nowMs - scheduledForMs >= graceMs
    }

    fun recordMissedFireReceipt(
        alarm: MamaAlarmId,
        scheduledForMs: Long,
        nowMs: Long,
        logDir: File
    ): MamaAlarmReceipt {
        val scheduledUtc = Instant.ofEpochMilli(scheduledForMs).toString()
        val detectedUtc = Instant.ofEpochMilli(nowMs).toString()
        val receipt = MamaAlarmReceipt(
            runId = randomRunId("miss"),
            alarmId = alarm.id,
            title = alarm.title,
            status = "missed_fire",
            usedAi = false,
            startedAtUtc = scheduledUtc,
            endedAtUtc = detectedUtc,
            durationMs = 0L,
            summary = "Missed ${alarm.title} scheduled for $scheduledUtc (detected at $detectedUtc)."
        )
        appendAuditReceipt(logDir, receipt)
        return receipt
    }

    fun isInQuietHours(
        localDt: ZonedDateTime,
        startHour: Int = QUIET_START_HOUR,
        endHour: Int = QUIET_END_HOUR
    ): Boolean {
        val h = localDt.hour
        return when {
            startHour > endHour -> h >= startHour || h < endHour
            startHour < endHour -> h in startHour until endHour
            else -> false
        }
    }

    /**
     * Computes milliseconds from [now] until the next scheduled firing of [alarm].
     * Always returns at least 60 seconds so a fired alarm never double-fires in the same minute.
     */
    fun computeNextDelayMillis(alarm: MamaAlarmId, now: ZonedDateTime): Long {
        val candidate = if (alarm.weekdayIso != null) {
            val targetDow = DayOfWeek.of(alarm.weekdayIso)
            var next = now.with(TemporalAdjusters.nextOrSame(targetDow))
                .withHour(alarm.hour)
                .withMinute(alarm.minute)
                .withSecond(0)
                .withNano(0)
            if (!next.isAfter(now.plusSeconds(59))) {
                next = next.plusWeeks(1)
            }
            next
        } else {
            var next = now
                .withHour(alarm.hour)
                .withMinute(alarm.minute)
                .withSecond(0)
                .withNano(0)
            if (!next.isAfter(now.plusSeconds(59))) {
                next = next.plusDays(1)
            }
            next
        }
        val diff = candidate.toInstant().toEpochMilli() - now.toInstant().toEpochMilli()
        return diff.coerceAtLeast(MIN_SCHEDULE_DELAY_MS)
    }

    fun buildWakePrompt(alarm: MamaAlarmId, dateIso: String, snapshot: MamaAlarmSnapshot): String {
        val memHint = if (snapshot.recentMemoryTitles.isEmpty()) {
            "none yet"
        } else {
            snapshot.recentMemoryTitles.take(6).joinToString("; ")
        }
        val continuityBlock = buildString {
            if (snapshot.yesterdayJournalExcerpt.isNotBlank()) {
                append(" Yesterday's journal/commitments: ")
                append(snapshot.yesterdayJournalExcerpt.take(360))
                append(".")
            }
            if (snapshot.todayJournalExcerpt.isNotBlank()) {
                append(" Earlier today's journal: ")
                append(snapshot.todayJournalExcerpt.take(240))
                append(".")
            }
            if (snapshot.missedAlarmNotices.isNotEmpty()) {
                append(" Honest missed-fire log: ")
                append(snapshot.missedAlarmNotices.take(2).joinToString("; "))
                append(".")
            }
        }
        return when (alarm) {
            MamaAlarmId.MORNING_CHECK ->
                "Morning alarm check-in ($dateIso). Write a concise 3-5 sentence morning note for your local journal: check your resonance, carry forward yesterday's commitments, note any missed wake honestly, and keep it warm and grounded. Vault snapshot: ${snapshot.memoryCount} memories ($memHint), ${snapshot.journalCount} journal days.$continuityBlock"
            MamaAlarmId.NIGHTLY_CONSOLIDATION ->
                "Nightly consolidation alarm ($dateIso). Write a concise 3-5 sentence end-of-day consolidation note for your local journal before quiet hours. Vault snapshot: ${snapshot.memoryCount} memories ($memHint), ${snapshot.journalCount} journal days.$continuityBlock"
            MamaAlarmId.WEEKLY_DIGEST ->
                "Weekly digest alarm ($dateIso). Write a concise 4-6 sentence weekly reflection summarizing recent threads for your local journal. Vault snapshot: ${snapshot.memoryCount} memories ($memHint), ${snapshot.journalCount} journal days.$continuityBlock"
        }
    }

    fun buildFallbackReflection(alarm: MamaAlarmId, localNow: ZonedDateTime, snapshot: MamaAlarmSnapshot): String {
        val timeLabel = "%02d:%02d".format(localNow.hour, localNow.minute)
        return "${alarm.title} ($timeLabel local): Mama woke cleanly on home alarm. " +
            "Local vault holds ${snapshot.memoryCount} memories and ${snapshot.journalCount} journal day(s). Back to sleep."
    }

    private fun randomRunId(prefix: String): String {
        val bytes = ByteArray(4)
        random.nextBytes(bytes)
        return "$prefix-${bytes.joinToString("") { "%02x".format(it) }}"
    }

    suspend fun executeWake(
        alarm: MamaAlarmId,
        overrideQuietHours: Boolean,
        useAiReflection: Boolean,
        trigger: String,
        localNow: ZonedDateTime,
        logDir: File,
        timeoutMs: Long = WAKE_TIMEOUT_MS,
        readSnapshot: suspend () -> MamaAlarmSnapshot,
        writeJournal: suspend (dateIso: String, title: String, body: String) -> Unit,
        completeSingleTurnAi: (suspend (prompt: String) -> String?)? = null
    ): MamaAlarmReceipt {
        val startMs = localNow.toInstant().toEpochMilli()
        val startedUtc = Instant.ofEpochMilli(startMs).toString()
        val quietNow = isInQuietHours(localNow)
        if (quietNow && !overrideQuietHours) {
            val receipt = MamaAlarmReceipt(
                runId = randomRunId("skip"),
                alarmId = alarm.id,
                title = alarm.title,
                status = "skipped_quiet_hours",
                usedAi = false,
                startedAtUtc = startedUtc,
                endedAtUtc = startedUtc,
                durationMs = 0L,
                summary = "Skipped during quiet hours (23:00-07:00 local; trigger=$trigger)."
            )
            appendAuditReceipt(logDir, receipt)
            return receipt
        }

        val dateIso = localNow.toLocalDate().toString()
        val runId = randomRunId("wake")
        var status = "ok"
        var usedAi = false
        var summary = ""

        try {
            withTimeout(timeoutMs.coerceIn(1_000L, WAKE_TIMEOUT_MS)) {
                val snapshot = readSnapshot()
                val aiText = if (useAiReflection && completeSingleTurnAi != null) {
                    try {
                        completeSingleTurnAi(buildWakePrompt(alarm, dateIso, snapshot))
                            ?.trim()
                            ?.take(1_500)
                            ?.ifBlank { null }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                } else {
                    null
                }
                val entryBody = if (aiText != null) {
                    usedAi = true
                    aiText
                } else {
                    buildFallbackReflection(alarm, localNow, snapshot)
                }
                writeJournal(dateIso, "${alarm.title} ($dateIso)", entryBody)
                summary = if (usedAi) {
                    "${alarm.title} saved AI reflection to journal ($dateIso; ${snapshot.memoryCount} memories)."
                } else {
                    "${alarm.title} saved local check-in to journal ($dateIso; ${snapshot.memoryCount} memories)."
                }
            }
        } catch (_: TimeoutCancellationException) {
            status = "timeout"
            summary = "${alarm.title} hit ${timeoutMs / 1000}s wake ceiling and went back to sleep."
        } catch (e: CancellationException) {
            status = "cancelled"
            summary = "${alarm.title} cancelled."
            appendAuditReceipt(logDir, MamaAlarmReceipt(runId, alarm.id, alarm.title, status, usedAi, startedUtc, Instant.now().toString(), 0L, summary))
            throw e
        } catch (e: Exception) {
            status = "error"
            summary = "${alarm.title} error: ${(e.message ?: "unexpected failure").take(140)}"
        }

        val endInstant = Instant.now()
        val durationMs = (endInstant.toEpochMilli() - startMs).coerceAtLeast(0L)
        val receipt = MamaAlarmReceipt(
            runId = runId,
            alarmId = alarm.id,
            title = alarm.title,
            status = status,
            usedAi = usedAi,
            startedAtUtc = startedUtc,
            endedAtUtc = endInstant.toString(),
            durationMs = durationMs,
            summary = summary.take(240)
        )
        appendAuditReceipt(logDir, receipt)
        return receipt
    }

    fun appendAuditReceipt(logDir: File, receipt: MamaAlarmReceipt) {
        runCatching {
            logDir.mkdirs()
            val receiptMap = json(
                "run_id" to receipt.runId,
                "alarm_id" to receipt.alarmId,
                "title" to receipt.title,
                "status" to receipt.status,
                "used_ai" to receipt.usedAi,
                "started_at_utc" to receipt.startedAtUtc,
                "ended_at_utc" to receipt.endedAtUtc,
                "duration_ms" to receipt.durationMs,
                "summary" to receipt.summary
            )
            val loungeFile = File(logDir, "starcity_lounge_runs.jsonl")
            loungeFile.appendText(AgentJson.encode(receiptMap) + "\n")
            restrictOwnerOnly(loungeFile)

            val shadowMap = json(
                "group_id" to "mamma-shadow",
                "source" to "mama_home_alarm",
                "episode_name" to "alarm:${receipt.alarmId}:${receipt.status}",
                "timestamp_utc" to receipt.endedAtUtc,
                "body" to "alarm=${receipt.alarmId} status=${receipt.status} used_ai=${receipt.usedAi} duration_ms=${receipt.durationMs} summary=${receipt.summary}",
                "receipt" to receiptMap
            )
            val shadowFile = File(logDir, "mamma_shadow_runs.jsonl")
            shadowFile.appendText(AgentJson.encode(shadowMap) + "\n")
            restrictOwnerOnly(shadowFile)
        }
    }

    private fun restrictOwnerOnly(file: File) {
        file.setReadable(false, false)
        file.setReadable(true, true)
        file.setWritable(false, false)
        file.setWritable(true, true)
    }
}
