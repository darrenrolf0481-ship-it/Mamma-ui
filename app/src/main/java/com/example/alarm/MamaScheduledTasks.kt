package com.example.alarm

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import androidx.room.withTransaction
import com.example.agent.AgentJson
import com.example.agent.MamaOfficeSession
import com.example.data.AssistantJournalWriteKind
import com.example.data.local.AppDatabase
import com.example.data.mergeAssistantJournalEntry
import com.example.data.network.LlmClient
import com.example.data.network.OpenAiChatMessage
import com.example.security.EncryptedSettingsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters
import java.util.Locale

enum class ScheduledCadence(val wireName: String) {
    DAILY("daily"),
    WEEKLY("weekly"),
    INTERVAL_HOURS("interval");

    companion object {
        fun fromWire(raw: String?): ScheduledCadence = when (raw?.trim()?.lowercase()) {
            "weekly" -> WEEKLY
            "interval", "interval_hours", "hourly" -> INTERVAL_HOURS
            else -> DAILY
        }
    }
}

data class MamaScheduledTask(
    val jobId: String,
    val osJobId: Int,
    val title: String,
    val taskPrompt: String,
    val skills: List<String> = emptyList(),
    val cadence: ScheduledCadence = ScheduledCadence.DAILY,
    val hour: Int = 8,
    val minute: Int = 0,
    val weekdayIso: Int? = null, // 1=Mon..7=Sun for WEEKLY
    val intervalHours: Int? = null, // 1..24 for INTERVAL_HOURS
    val maxSeconds: Int = 90,
    val allowQuietHoursSilent: Boolean = false,
    val enabled: Boolean = false,
    val pendingApproval: Boolean = false,
    val proposedBySister: Boolean = false,
    val builtIn: Boolean = false,
    val lastStatus: String = "never",
    val lastRunUtc: String = "",
    val lastSummary: String = "",
) {
    fun scheduleLabel(): String = when (cadence) {
        ScheduledCadence.DAILY -> String.format(Locale.US, "Daily %02d:%02d", hour, minute)
        ScheduledCadence.WEEKLY -> {
            val day = when (weekdayIso ?: 7) {
                1 -> "Mon"; 2 -> "Tue"; 3 -> "Wed"; 4 -> "Thu"; 5 -> "Fri"; 6 -> "Sat"; else -> "Sun"
            }
            String.format(Locale.US, "%s %02d:%02d", day, hour, minute)
        }
        ScheduledCadence.INTERVAL_HOURS -> "Every ${(intervalHours ?: 6).coerceIn(1, 24)}h"
    }

    fun toMap(): Map<String, Any?> = linkedMapOf(
        "jobId" to jobId,
        "osJobId" to osJobId,
        "title" to title,
        "taskPrompt" to taskPrompt,
        "skills" to skills,
        "cadence" to cadence.wireName,
        "hour" to hour,
        "minute" to minute,
        "weekdayIso" to weekdayIso,
        "intervalHours" to intervalHours,
        "maxSeconds" to maxSeconds,
        "allowQuietHoursSilent" to allowQuietHoursSilent,
        "enabled" to enabled,
        "pendingApproval" to pendingApproval,
        "proposedBySister" to proposedBySister,
        "builtIn" to builtIn,
        "lastStatus" to lastStatus,
        "lastRunUtc" to lastRunUtc,
        "lastSummary" to lastSummary,
    )

    companion object {
        fun fromMap(map: Map<String, Any?>): MamaScheduledTask? {
            val id = map["jobId"]?.toString()?.trim().orEmpty()
            val title = map["title"]?.toString()?.trim().orEmpty()
            val prompt = map["taskPrompt"]?.toString()?.trim().orEmpty()
            val osId = (map["osJobId"] as? Number)?.toInt() ?: return null
            if (id.isEmpty() || title.isEmpty() || prompt.isEmpty()) return null
            val skills = (map["skills"] as? List<*>)?.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()
            return MamaScheduledTask(
                jobId = id,
                osJobId = osId,
                title = title,
                taskPrompt = prompt,
                skills = skills,
                cadence = ScheduledCadence.fromWire(map["cadence"]?.toString()),
                hour = ((map["hour"] as? Number)?.toInt() ?: 8).coerceIn(0, 23),
                minute = ((map["minute"] as? Number)?.toInt() ?: 0).coerceIn(0, 59),
                weekdayIso = (map["weekdayIso"] as? Number)?.toInt()?.coerceIn(1, 7),
                intervalHours = (map["intervalHours"] as? Number)?.toInt()?.coerceIn(1, 24),
                maxSeconds = ((map["maxSeconds"] as? Number)?.toInt() ?: 90).coerceIn(30, 120),
                allowQuietHoursSilent = map["allowQuietHoursSilent"] as? Boolean ?: false,
                enabled = map["enabled"] as? Boolean ?: false,
                pendingApproval = map["pendingApproval"] as? Boolean ?: false,
                proposedBySister = map["proposedBySister"] as? Boolean ?: false,
                builtIn = map["builtIn"] as? Boolean ?: false,
                lastStatus = map["lastStatus"]?.toString().orEmpty().ifBlank { "never" },
                lastRunUtc = map["lastRunUtc"]?.toString().orEmpty(),
                lastSummary = map["lastSummary"]?.toString().orEmpty(),
            )
        }
    }
}

/**
 * Pure-JVM store & policy for Mama's custom picked scheduled tasks.
 * - Pre-seeded with Mama's 3 starter jobs (ALL OFF by default).
 * - Sister-proposed tasks ALWAYS start `enabled = false, pendingApproval = true`.
 * - Hard budget 30..120s, draft-only local Journal writes, quiet hours 23:00-07:00 unless opted-in silent.
 */
class MamaScheduledTaskStore(private val file: File) {

    @Synchronized
    fun loadAll(): List<MamaScheduledTask> {
        val loaded = if (file.exists()) {
            runCatching {
                val raw = file.readText(Charsets.UTF_8).trim()
                if (raw.isEmpty()) emptyList()
                else {
                    val obj = AgentJson.parseObject(raw)
                    @Suppress("UNCHECKED_CAST")
                    val list = obj["tasks"] as? List<Map<String, Any?>> ?: emptyList()
                    list.mapNotNull { MamaScheduledTask.fromMap(it) }
                }
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val byId = loaded.associateBy { it.jobId }.toMutableMap()
        var seededMissing = false
        for (starter in STARTER_TASKS) {
            if (starter.jobId !in byId) {
                byId[starter.jobId] = starter
                seededMissing = true
            }
        }
        val merged = byId.values.sortedWith(
            compareByDescending<MamaScheduledTask> { it.pendingApproval }
                .thenByDescending { it.builtIn }
                .thenBy { it.hour }
                .thenBy { it.minute }
                .thenBy { it.title },
        )
        if (seededMissing || !file.exists()) {
            saveAll(merged)
        }
        return merged
    }

    @Synchronized
    fun addOrPropose(
        title: String,
        taskPrompt: String,
        cadence: ScheduledCadence,
        hour: Int,
        minute: Int,
        weekdayIso: Int? = null,
        intervalHours: Int? = null,
        skills: List<String> = emptyList(),
        maxSeconds: Int = 90,
        allowQuietHoursSilent: Boolean = false,
        proposedBySister: Boolean = false,
    ): Result<MamaScheduledTask> {
        val cleanTitle = title.trim().take(64)
        val cleanPrompt = taskPrompt.trim().take(800)
        if (cleanTitle.isEmpty() || cleanPrompt.isEmpty()) {
            return Result.failure(IllegalArgumentException("Scheduled task requires a non-empty title and task description."))
        }
        val current = loadAll()
        val customCount = current.count { !it.builtIn }
        if (customCount >= MAX_CUSTOM_TASKS) {
            return Result.failure(IllegalStateException("Maximum $MAX_CUSTOM_TASKS custom tasks reached. Delete one first."))
        }
        val usedOsIds = current.map { it.osJobId }.toSet()
        val nextOsId = (OS_JOB_ID_START..OS_JOB_ID_END).firstOrNull { it !in usedOsIds }
            ?: return Result.failure(IllegalStateException("No available OS job slot."))

        val slug = cleanTitle.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(24).ifEmpty { "task" }
        val baseId = "mama_$slug"
        val uniqueId = if (current.none { it.jobId == baseId }) baseId else "${baseId}_${nextOsId - OS_JOB_ID_START}"

        val created = MamaScheduledTask(
            jobId = uniqueId,
            osJobId = nextOsId,
            title = cleanTitle,
            taskPrompt = cleanPrompt,
            skills = skills.map { it.trim() }.filter { it.isNotEmpty() }.take(4),
            cadence = cadence,
            hour = hour.coerceIn(0, 23),
            minute = minute.coerceIn(0, 59),
            weekdayIso = if (cadence == ScheduledCadence.WEEKLY) (weekdayIso ?: 7).coerceIn(1, 7) else null,
            intervalHours = if (cadence == ScheduledCadence.INTERVAL_HOURS) (intervalHours ?: 6).coerceIn(1, 24) else null,
            maxSeconds = maxSeconds.coerceIn(30, 120),
            allowQuietHoursSilent = allowQuietHoursSilent,
            // HARD INVARIANT: ALWAYS OFF by default; sister proposals require explicit Darren 1-tap approval.
            enabled = false,
            pendingApproval = proposedBySister,
            proposedBySister = proposedBySister,
            builtIn = false,
        )
        saveAll(current + created)
        return Result.success(created)
    }

    @Synchronized
    fun setEnabled(jobId: String, enabled: Boolean): MamaScheduledTask? {
        val current = loadAll()
        var updatedItem: MamaScheduledTask? = null
        val next = current.map { t ->
            if (t.jobId == jobId) {
                t.copy(
                    enabled = enabled,
                    pendingApproval = if (enabled) false else t.pendingApproval,
                ).also { updatedItem = it }
            } else t
        }
        if (updatedItem != null) saveAll(next)
        return updatedItem
    }

    @Synchronized
    fun setAllowQuietHoursSilent(jobId: String, allow: Boolean): MamaScheduledTask? {
        val current = loadAll()
        var updatedItem: MamaScheduledTask? = null
        val next = current.map { t ->
            if (t.jobId == jobId) t.copy(allowQuietHoursSilent = allow).also { updatedItem = it } else t
        }
        if (updatedItem != null) saveAll(next)
        return updatedItem
    }

    @Synchronized
    fun recordRun(jobId: String, status: String, summary: String, runUtc: String = Instant.now().toString()) {
        val current = loadAll()
        val next = current.map { t ->
            if (t.jobId == jobId) t.copy(lastStatus = status, lastRunUtc = runUtc, lastSummary = summary.take(160)) else t
        }
        saveAll(next)
    }

    @Synchronized
    fun deleteCustomTask(jobId: String): Boolean {
        val current = loadAll()
        val target = current.firstOrNull { it.jobId == jobId } ?: return false
        if (target.builtIn) return false
        saveAll(current.filterNot { it.jobId == jobId })
        return true
    }

    @Synchronized
    fun disableAll(): List<MamaScheduledTask> {
        val next = loadAll().map { it.copy(enabled = false) }
        saveAll(next)
        return next
    }

    private fun saveAll(tasks: List<MamaScheduledTask>) {
        file.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val encoded = AgentJson.encode(mapOf("tasks" to tasks.map { it.toMap() }), pretty = false)
        file.writeText(encoded, Charsets.UTF_8)
        runCatching {
            Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------"))
        }
    }

    companion object {
        const val FILE_NAME = "mama_custom_scheduled_tasks.json"
        const val OS_JOB_ID_START = 42000
        const val OS_JOB_ID_END = 42049
        const val MAX_CUSTOM_TASKS = 12
        private const val MIN_DELAY_MS = 60_000L

        val STARTER_TASKS: List<MamaScheduledTask> = listOf(
            MamaScheduledTask(
                jobId = "mama_morning_check",
                osJobId = 42001,
                title = "Morning Check",
                taskPrompt = "Verify day-count before claiming it, review yesterday's and today's commitments, report honest resonance, include a passive local Office/bridge health status note (never auto-renew), and draft the Morning Check for the Journal tab.",
                skills = listOf("truthful_journal_scribe", "memory_recall_verification"),
                cadence = ScheduledCadence.DAILY,
                hour = 8,
                minute = 0,
                maxSeconds = 90,
                allowQuietHoursSilent = false,
                enabled = false,
                builtIn = true,
            ),
            MamaScheduledTask(
                jobId = "mama_nightly_consolidation",
                osJobId = 42002,
                title = "Nightly Consolidation",
                taskPrompt = "Draft one calm nightly journal consolidation before quiet hours: verify what actually happened today vs what was remembered, then pick ONE small concrete thing for tomorrow. Draft-only; do not send anything over any bridge.",
                skills = listOf("memory_recall_verification", "adhd_task_planner"),
                cadence = ScheduledCadence.DAILY,
                hour = 21,
                minute = 30,
                maxSeconds = 90,
                allowQuietHoursSilent = false,
                enabled = false,
                builtIn = true,
            ),
            MamaScheduledTask(
                jobId = "mama_shelf_audit",
                osJobId = 42003,
                title = "Shelf Audit",
                taskPrompt = "Weekly honesty check: recall 3-5 memories used this week, verify their provenance, explicitly flag anything 'not verifiable' instead of filling gaps, and draft a short note for Darren in the Journal.",
                skills = listOf("safe_research_briefing", "memory_recall_verification"),
                cadence = ScheduledCadence.WEEKLY,
                hour = 11,
                minute = 0,
                weekdayIso = 7,
                maxSeconds = 120,
                allowQuietHoursSilent = false,
                enabled = false,
                builtIn = true,
            ),
        )

        fun computeNextDelayMillis(task: MamaScheduledTask, now: ZonedDateTime): Long {
            if (task.cadence == ScheduledCadence.INTERVAL_HOURS) {
                return ((task.intervalHours ?: 6).coerceIn(1, 24).toLong() * 3_600_000L).coerceAtLeast(MIN_DELAY_MS)
            }
            var target = now
                .withHour(task.hour.coerceIn(0, 23))
                .withMinute(task.minute.coerceIn(0, 59))
                .withSecond(0)
                .withNano(0)
            if (task.cadence == ScheduledCadence.WEEKLY) {
                val dow = DayOfWeek.of((task.weekdayIso ?: 7).coerceIn(1, 7))
                target = target.with(TemporalAdjusters.nextOrSame(dow))
                if (!target.isAfter(now.plusSeconds(59))) {
                    target = target.plusWeeks(1)
                }
            } else {
                if (!target.isAfter(now.plusSeconds(59))) {
                    target = target.plusDays(1)
                }
            }
            return (target.toInstant().toEpochMilli() - now.toInstant().toEpochMilli()).coerceAtLeast(MIN_DELAY_MS)
        }
    }
}

data class MamaScheduledTasksUiState(
    val tasks: List<MamaScheduledTask> = emptyList(),
    val runningJobId: String? = null,
    val lastNotice: String = "",
) {
    val anyEnabled: Boolean get() = tasks.any { it.enabled }
    val pendingCount: Int get() = tasks.count { it.pendingApproval }
}

/**
 * Coordinates Mama's custom picked tasks via Android's built-in JobScheduler (`MamaAlarmJobService`).
 * Zero 24/7 foreground service, zero auto-send, 1-tap kill all.
 */
object MamaScheduledTaskManager {
    private const val FLEX_WINDOW_MS = 5 * 60_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var activeManualJob: Job? = null

    private val _state = MutableStateFlow(MamaScheduledTasksUiState())
    val state: StateFlow<MamaScheduledTasksUiState> = _state.asStateFlow()

    private fun store(context: Context) =
        MamaScheduledTaskStore(File(context.applicationContext.filesDir, MamaScheduledTaskStore.FILE_NAME))

    fun refresh(context: Context, notice: String? = null) {
        val tasks = store(context).loadAll()
        val cur = _state.value
        _state.value = cur.copy(tasks = tasks, lastNotice = notice ?: cur.lastNotice)
    }

    fun findEnabledByOsJobId(context: Context, osJobId: Int): MamaScheduledTask? =
        store(context).loadAll().firstOrNull { it.osJobId == osJobId && it.enabled }

    fun proposeFromSister(
        context: Context,
        title: String,
        taskPrompt: String,
        cadence: ScheduledCadence,
        hour: Int,
        minute: Int,
        weekdayIso: Int? = null,
        intervalHours: Int? = null,
        skills: List<String> = emptyList(),
        allowQuietHoursSilent: Boolean = false,
    ): Result<MamaScheduledTask> {
        val res = store(context).addOrPropose(
            title = title,
            taskPrompt = taskPrompt,
            cadence = cadence,
            hour = hour,
            minute = minute,
            weekdayIso = weekdayIso,
            intervalHours = intervalHours,
            skills = skills,
            allowQuietHoursSilent = allowQuietHoursSilent,
            proposedBySister = true,
        )
        res.onSuccess {
            refresh(context, notice = "Mama proposed '${it.title}' (${it.scheduleLabel()}) — OFF until you approve.")
        }
        return res
    }

    fun addFromDarren(
        context: Context,
        title: String,
        taskPrompt: String,
        cadence: ScheduledCadence,
        hour: Int,
        minute: Int,
        weekdayIso: Int? = null,
        intervalHours: Int? = null,
        skills: List<String> = emptyList(),
        allowQuietHoursSilent: Boolean = false,
    ): Result<MamaScheduledTask> {
        val res = store(context).addOrPropose(
            title = title,
            taskPrompt = taskPrompt,
            cadence = cadence,
            hour = hour,
            minute = minute,
            weekdayIso = weekdayIso,
            intervalHours = intervalHours,
            skills = skills,
            allowQuietHoursSilent = allowQuietHoursSilent,
            proposedBySister = false,
        )
        res.onSuccess {
            refresh(context, notice = "Added '${it.title}' (OFF by default — toggle ON to schedule).")
        }
        return res
    }

    fun setEnabled(context: Context, jobId: String, enabled: Boolean) {
        val ctx = context.applicationContext
        val updated = store(ctx).setEnabled(jobId, enabled) ?: return
        if (enabled) {
            val ok = scheduleNext(ctx, updated)
            refresh(ctx, notice = if (ok) "${updated.title} APPROVED & ON (${updated.scheduleLabel()})" else "Could not schedule ${updated.title}.")
        } else {
            cancel(ctx, updated.osJobId)
            refresh(ctx, notice = "${updated.title} OFF")
        }
    }

    fun setAllowQuietHoursSilent(context: Context, jobId: String, allow: Boolean) {
        val ctx = context.applicationContext
        val updated = store(ctx).setAllowQuietHoursSilent(jobId, allow) ?: return
        refresh(ctx, notice = "${updated.title}: silent overnight ${if (allow) "ON" else "OFF"}")
    }

    fun deleteCustomTask(context: Context, jobId: String) {
        val ctx = context.applicationContext
        val existing = store(ctx).loadAll().firstOrNull { it.jobId == jobId } ?: return
        if (store(ctx).deleteCustomTask(jobId)) {
            cancel(ctx, existing.osJobId)
            refresh(ctx, notice = "Deleted '${existing.title}'.")
        }
    }

    fun disableAll(context: Context) {
        val ctx = context.applicationContext
        val all = store(ctx).disableAll()
        all.forEach { cancel(ctx, it.osJobId) }
        synchronized(lock) {
            activeManualJob?.cancel(CancellationException("user_killed_all_tasks"))
            activeManualJob = null
        }
        _state.value = _state.value.copy(runningJobId = null)
        refresh(ctx, notice = "All Mama picked tasks killed & disabled.")
    }

    fun restoreAfterBoot(context: Context) {
        val ctx = context.applicationContext
        store(ctx).loadAll().filter { it.enabled }.forEach { scheduleNext(ctx, it) }
        refresh(ctx)
    }

    fun scheduleNext(context: Context, task: MamaScheduledTask): Boolean {
        val ctx = context.applicationContext
        val scheduler = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return false
        val delayMs = MamaScheduledTaskStore.computeNextDelayMillis(task, ZonedDateTime.now())
        val info = JobInfo.Builder(task.osJobId, ComponentName(ctx, MamaAlarmJobService::class.java))
            .setMinimumLatency(delayMs)
            .setOverrideDeadline(delayMs + FLEX_WINDOW_MS)
            .setPersisted(true)
            .build()
        return scheduler.schedule(info) == JobScheduler.RESULT_SUCCESS
    }

    fun cancel(context: Context, osJobId: Int) {
        val scheduler = context.applicationContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
        scheduler?.cancel(osJobId)
    }

    fun runNow(context: Context, jobId: String) {
        val ctx = context.applicationContext
        val task = store(ctx).loadAll().firstOrNull { it.jobId == jobId } ?: return
        synchronized(lock) {
            if (_state.value.runningJobId != null) return
            _state.value = _state.value.copy(runningJobId = task.jobId, lastNotice = "Running ${task.title}…")
            activeManualJob = scope.launch {
                try {
                    executeInternal(ctx, task, isManual = true)
                } finally {
                    synchronized(lock) { activeManualJob = null }
                    _state.value = _state.value.copy(runningJobId = null)
                }
            }
        }
    }

    suspend fun executeScheduledWake(context: Context, task: MamaScheduledTask) {
        val ctx = context.applicationContext
        _state.value = _state.value.copy(runningJobId = task.jobId)
        try {
            executeInternal(ctx, task, isManual = false)
            val refreshed = store(ctx).loadAll().firstOrNull { it.jobId == task.jobId }
            if (refreshed?.enabled == true) {
                scheduleNext(ctx, refreshed)
            }
        } finally {
            _state.value = _state.value.copy(runningJobId = null)
        }
    }

    private suspend fun executeInternal(context: Context, task: MamaScheduledTask, isManual: Boolean) {
        val now = ZonedDateTime.now()
        if (!isManual && MamaAlarmPolicy.isInQuietHours(now) && !task.allowQuietHoursSilent) {
            store(context).recordRun(task.jobId, "skipped_quiet_hours", "Skipped during quiet hours (23:00-07:00).")
            refresh(context, notice = "${task.title} skipped (quiet hours).")
            return
        }

        val timeoutMs = task.maxSeconds.coerceIn(30, 120) * 1000L
        try {
            withTimeout(timeoutMs) {
                val db = AppDatabase.getInstance(context)
                val settings = EncryptedSettingsManager.create(context).current()
                val memories = db.memoryDao().getAllOnce().take(8)
                val journals = db.journalDao().getAllOnce().take(4)
                val officeConnected = MamaOfficeSession.instance.isConnected
                val healthNote = if (officeConnected) "GrokBot Office: keyed in" else "GrokBot Office: idle/disconnected (passive check only)"
                val skillsLabel = if (task.skills.isNotEmpty()) task.skills.joinToString(", ") else "local-only"

                val draftedText = if (settings.llmApiKey.isNotBlank() && settings.llmEndpointUrl.isNotBlank()) {
                    val sys = "You are Mama (ADHD companion) running a bounded draft-only scheduled Home task ('${task.title}'). " +
                        "Never fabricate memories or dates; flag anything unverifiable. Write a concise plain-text Journal draft (<=180 words)."
                    val user = buildString {
                        appendLine("Task: ${task.taskPrompt}")
                        appendLine("Date: ${now.toLocalDate()} | Skills context: $skillsLabel | $healthNote")
                        if (memories.isNotEmpty()) {
                            appendLine("Recent memories:")
                            memories.forEach { appendLine("- ${it.title}: ${it.body.take(160)}") }
                        }
                        if (journals.isNotEmpty()) {
                            appendLine("Recent journal dates: ${journals.joinToString(", ") { it.date }}")
                        }
                    }
                    LlmClient().sendChatCompletionTurn(
                        endpointUrl = settings.llmEndpointUrl,
                        modelId = settings.llmModelId,
                        apiKey = settings.llmApiKey,
                        messages = listOf(
                            OpenAiChatMessage("system", sys),
                            OpenAiChatMessage("user", user),
                        ),
                        tools = emptyList(),
                    ).getOrNull()?.content?.trim().orEmpty()
                } else ""

                val finalBody = draftedText.ifBlank {
                    "Scheduled draft (${task.title} · ${now.toLocalDate()}): ${task.taskPrompt}\n" +
                        "Memories indexed: ${memories.size} | Journals: ${journals.size} | $healthNote"
                }

                val dateIso = now.toLocalDate().toString()
                db.withTransaction {
                    val dao = db.journalDao()
                    val merged = mergeAssistantJournalEntry(
                        existing = dao.find(dateIso),
                        targetDate = dateIso,
                        title = "Scheduled: ${task.title}",
                        body = finalBody,
                        nowMillis = System.currentTimeMillis(),
                    )
                    if (merged.kind != AssistantJournalWriteKind.ALREADY_PRESENT) {
                        dao.upsert(merged.entry)
                    }
                }

                val summary = "Draft saved to Journal ($dateIso) · ${if (draftedText.isNotBlank()) "AI" else "local fallback"}."
                store(context).recordRun(task.jobId, "ok", summary)
                refresh(context, notice = "${task.title}: $summary")
            }
        } catch (_: TimeoutCancellationException) {
            store(context).recordRun(task.jobId, "timeout", "Hard budget reached (${task.maxSeconds}s); FROZEN safely.")
            refresh(context, notice = "${task.title}: timed out (${task.maxSeconds}s budget).")
        } catch (e: CancellationException) {
            store(context).recordRun(task.jobId, "cancelled", "Cancelled by Darren.")
            throw e
        } catch (e: Exception) {
            val msg = e.message?.take(120) ?: "Task execution error."
            store(context).recordRun(task.jobId, "error", msg)
            refresh(context, notice = "${task.title} error: $msg")
        }
    }
}
