package com.example.alarm

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.PowerManager
import androidx.room.withTransaction
import com.example.data.AssistantJournalWriteKind
import com.example.data.local.AppDatabase
import com.example.data.mergeAssistantJournalEntry
import com.example.data.network.LlmClient
import com.example.data.network.OpenAiChatMessage
import com.example.security.AppSettings
import com.example.security.EncryptedSettingsManager
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.example.tools.SupermemoryClient
import com.example.tools.ToolCallingOrchestrator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.time.ZonedDateTime

data class MamaAlarmItemState(
    val alarm: MamaAlarmId,
    val enabled: Boolean = false,
    val overrideQuietHours: Boolean = false,
    val lastStatus: String = "never",
    val lastRunUtc: String = ""
)

data class MamaAlarmUiState(
    val items: List<MamaAlarmItemState> = MamaAlarmId.entries.map { MamaAlarmItemState(it) },
    val useAiReflection: Boolean = true,
    val quietHoursActiveNow: Boolean = false,
    val isIgnoringBatteryOptimizations: Boolean = false,
    val missedFireNotices: List<String> = emptyList(),
    val runningAlarmId: String? = null,
    val recentReceipts: List<MamaAlarmReceipt> = emptyList(),
    val lastNotice: String = ""
) {
    val anyEnabled: Boolean get() = items.any { it.enabled }
}

/**
 * Coordinates Mama's tiny native Android alarm clock (Home):
 * - Persists per-alarm toggles in private SharedPreferences (ALL OFF by default, zero secrets).
 * - Schedules low-power OS wakeups via Android's built-in JobScheduler (zero 24/7 foreground service,
 *   zero new dependencies, zero new permissions, works even when GrokBot/Gravity is closed).
 * - Wakes for <=60s, writes 1 bounded check-in/reflection to Mama's local Journal, logs a metadata-only
 *   receipt, schedules the next alarm if still enabled, and goes right back to sleep.
 */
object MamaAlarmClock {
    private const val PREFS_NAME = "mama_home_alarms"
    private const val KEY_USE_AI = "use_ai_reflection"
    private const val FLEX_WINDOW_MS = 5 * 60_000L

    private val runnerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobLock = Any()
    private var activeManualJob: Job? = null

    private val _state = MutableStateFlow(MamaAlarmUiState())
    val state: StateFlow<MamaAlarmUiState> = _state.asStateFlow()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun enabledKey(alarm: MamaAlarmId) = "enabled_${alarm.id}"
    private fun quietOverrideKey(alarm: MamaAlarmId) = "quiet_override_${alarm.id}"
    private fun lastStatusKey(alarm: MamaAlarmId) = "last_status_${alarm.id}"
    private fun lastRunKey(alarm: MamaAlarmId) = "last_run_${alarm.id}"
    private fun lastRunMsKey(alarm: MamaAlarmId) = "last_run_ms_${alarm.id}"
    private fun scheduledForMsKey(alarm: MamaAlarmId) = "scheduled_for_ms_${alarm.id}"
    private fun missedNoticeKey(alarm: MamaAlarmId) = "missed_notice_${alarm.id}"

    fun logDir(context: Context): File = File(context.applicationContext.filesDir, "alarm_logs")

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(context.applicationContext.packageName) }.getOrDefault(false)
    }

    fun checkMissedAlarms(context: Context): List<String> {
        val ctx = context.applicationContext
        val p = prefs(ctx)
        val nowMs = System.currentTimeMillis()
        val notices = mutableListOf<String>()
        MamaAlarmId.entries.forEach { alarm ->
            if (!p.getBoolean(enabledKey(alarm), false)) {
                p.edit().remove(missedNoticeKey(alarm)).apply()
                return@forEach
            }
            val scheduledForMs = p.getLong(scheduledForMsKey(alarm), 0L)
            val lastRunMs = p.getLong(lastRunMsKey(alarm), 0L)
            if (MamaAlarmPolicy.detectMissedFire(scheduledForMs, lastRunMs, nowMs)) {
                val receipt = MamaAlarmPolicy.recordMissedFireReceipt(alarm, scheduledForMs, nowMs, logDir(ctx))
                p.edit()
                    .putString(lastStatusKey(alarm), "missed_fire")
                    .putString(lastRunKey(alarm), receipt.endedAtUtc)
                    .putString(missedNoticeKey(alarm), receipt.summary)
                    .apply()
                scheduleNext(ctx, alarm)
                val updatedReceipts = (listOf(receipt) + _state.value.recentReceipts).take(20)
                _state.value = _state.value.copy(recentReceipts = updatedReceipts)
            }
            val existingNotice = p.getString(missedNoticeKey(alarm), "")?.trim().orEmpty()
            if (existingNotice.isNotEmpty()) notices += existingNotice
        }
        return notices
    }

    fun clearMissedNotices(context: Context) {
        val ctx = context.applicationContext
        val ed = prefs(ctx).edit()
        MamaAlarmId.entries.forEach { ed.remove(missedNoticeKey(it)) }
        ed.apply()
        refresh(ctx, notice = "Cleared missed-fire notices")
    }

    fun restoreAfterBoot(context: Context) {
        val ctx = context.applicationContext
        checkMissedAlarms(ctx)
        MamaAlarmId.entries.forEach { alarm ->
            if (isEnabled(ctx, alarm)) {
                scheduleNext(ctx, alarm)
            }
        }
        refresh(ctx)
    }

    fun refresh(context: Context, notice: String? = null) {
        val ctx = context.applicationContext
        val missed = checkMissedAlarms(ctx)
        val p = prefs(ctx)
        val items = MamaAlarmId.entries.map { alarm ->
            MamaAlarmItemState(
                alarm = alarm,
                enabled = p.getBoolean(enabledKey(alarm), false),
                overrideQuietHours = p.getBoolean(quietOverrideKey(alarm), false),
                lastStatus = p.getString(lastStatusKey(alarm), "never") ?: "never",
                lastRunUtc = p.getString(lastRunKey(alarm), "") ?: ""
            )
        }
        val cur = _state.value
        _state.value = cur.copy(
            items = items,
            useAiReflection = p.getBoolean(KEY_USE_AI, true),
            quietHoursActiveNow = MamaAlarmPolicy.isInQuietHours(ZonedDateTime.now()),
            isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations(ctx),
            missedFireNotices = missed,
            lastNotice = notice ?: cur.lastNotice
        )
    }

    fun isEnabled(context: Context, alarm: MamaAlarmId): Boolean =
        prefs(context).getBoolean(enabledKey(alarm), false)

    fun setAlarmEnabled(context: Context, alarm: MamaAlarmId, enabled: Boolean) {
        val ctx = context.applicationContext
        prefs(ctx).edit().putBoolean(enabledKey(alarm), enabled).apply()
        if (enabled) {
            val scheduled = scheduleNext(ctx, alarm)
            val msg = if (scheduled) {
                "${alarm.title} ON (${alarm.scheduleLabel})"
            } else {
                "Could not schedule ${alarm.title} with Android JobScheduler."
            }
            refresh(ctx, notice = msg)
        } else {
            cancel(ctx, alarm)
            refresh(ctx, notice = "${alarm.title} OFF")
        }
    }

    fun setQuietHoursOverride(context: Context, alarm: MamaAlarmId, overrideQuiet: Boolean) {
        val ctx = context.applicationContext
        prefs(ctx).edit().putBoolean(quietOverrideKey(alarm), overrideQuiet).apply()
        refresh(
            ctx,
            notice = if (overrideQuiet) {
                "${alarm.title}: quiet-hours override ON"
            } else {
                "${alarm.title}: respects quiet hours (23:00-07:00)"
            }
        )
    }

    fun setUseAiReflection(context: Context, enabled: Boolean) {
        val ctx = context.applicationContext
        prefs(ctx).edit().putBoolean(KEY_USE_AI, enabled).apply()
        refresh(
            ctx,
            notice = if (enabled) "Alarms will write 1 bounded AI reflection when online"
            else "Alarms will write local-only check-ins"
        )
    }

    fun disableAll(context: Context) {
        val ctx = context.applicationContext
        val editor = prefs(ctx).edit()
        MamaAlarmId.entries.forEach { alarm ->
            editor.putBoolean(enabledKey(alarm), false)
            cancel(ctx, alarm)
        }
        editor.apply()
        synchronized(activeJobLock) {
            activeManualJob?.cancel(CancellationException("user_disabled_all_alarms"))
            activeManualJob = null
        }
        _state.value = _state.value.copy(runningAlarmId = null)
        refresh(ctx, notice = "All Mama alarms disabled & cancelled")
    }

    fun scheduleNext(context: Context, alarm: MamaAlarmId): Boolean {
        val ctx = context.applicationContext
        val scheduler = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return false
        val now = ZonedDateTime.now()
        val delayMs = MamaAlarmPolicy.computeNextDelayMillis(alarm, now)
        val scheduledForMs = now.toInstant().toEpochMilli() + delayMs
        val component = ComponentName(ctx, MamaAlarmJobService::class.java)
        val info = JobInfo.Builder(alarm.jobId, component)
            .setMinimumLatency(delayMs)
            .setOverrideDeadline(delayMs + FLEX_WINDOW_MS)
            .setPersisted(true)
            .build()
        val ok = scheduler.schedule(info) == JobScheduler.RESULT_SUCCESS
        if (ok) {
            prefs(ctx).edit().putLong(scheduledForMsKey(alarm), scheduledForMs).apply()
        }
        return ok
    }

    fun cancel(context: Context, alarm: MamaAlarmId) {
        val ctx = context.applicationContext
        val scheduler = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
        scheduler?.cancel(alarm.jobId)
        prefs(ctx).edit()
            .remove(scheduledForMsKey(alarm))
            .remove(missedNoticeKey(alarm))
            .apply()
    }

    fun runNow(context: Context, alarm: MamaAlarmId) {
        val ctx = context.applicationContext
        synchronized(activeJobLock) {
            if (_state.value.runningAlarmId != null) return
            _state.value = _state.value.copy(runningAlarmId = alarm.id, lastNotice = "Running ${alarm.title}…")
            activeManualJob = runnerScope.launch {
                try {
                    executeWakeInternal(ctx, alarm, trigger = "manual_ui")
                } finally {
                    synchronized(activeJobLock) {
                        activeManualJob = null
                    }
                    _state.value = _state.value.copy(runningAlarmId = null)
                }
            }
        }
    }

    suspend fun executeScheduledWake(context: Context, alarm: MamaAlarmId): MamaAlarmReceipt? {
        val ctx = context.applicationContext
        if (!isEnabled(ctx, alarm)) return null
        _state.value = _state.value.copy(runningAlarmId = alarm.id)
        return try {
            val receipt = executeWakeInternal(ctx, alarm, trigger = "scheduled_alarm")
            if (isEnabled(ctx, alarm)) {
                scheduleNext(ctx, alarm)
            }
            receipt
        } finally {
            _state.value = _state.value.copy(runningAlarmId = null)
        }
    }

    private suspend fun executeWakeInternal(
        context: Context,
        alarm: MamaAlarmId,
        trigger: String
    ): MamaAlarmReceipt {
        val p = prefs(context)
        val overrideQuiet = p.getBoolean(quietOverrideKey(alarm), false)
        val useAi = p.getBoolean(KEY_USE_AI, true)
        val db = AppDatabase.getInstance(context)
        val settingsManager = EncryptedSettingsManager.create(context)
        val llmClient = LlmClient()

        val receipt = MamaAlarmPolicy.executeWake(
            alarm = alarm,
            overrideQuietHours = overrideQuiet,
            useAiReflection = useAi,
            trigger = trigger,
            localNow = ZonedDateTime.now(),
            logDir = logDir(context),
            readSnapshot = {
                val memories = db.memoryDao().getAllOnce()
                val journals = db.journalDao().getAllOnce()
                val todayDate = ZonedDateTime.now().toLocalDate()
                val yesterdayIso = todayDate.minusDays(1).toString()
                val todayIso = todayDate.toString()
                val yesterdayEntry = db.journalDao().find(yesterdayIso)
                val todayEntry = db.journalDao().find(todayIso)
                val missedNotices = MamaAlarmId.entries.mapNotNull { id ->
                    p.getString(missedNoticeKey(id), "")?.trim()?.takeIf { it.isNotEmpty() }
                }
                MamaAlarmSnapshot(
                    memoryCount = memories.size,
                    journalCount = journals.size,
                    recentMemoryTitles = memories.take(6).map { it.title },
                    recentJournalDates = journals.take(5).map { it.date },
                    yesterdayJournalExcerpt = yesterdayEntry?.let { "${it.title}: ${it.body}" }.orEmpty(),
                    todayJournalExcerpt = todayEntry?.let { "${it.title}: ${it.body}" }.orEmpty(),
                    missedAlarmNotices = missedNotices
                )
            },
            writeJournal = { dateIso, title, body ->
                var wroteLocal = false
                db.withTransaction {
                    val dao = db.journalDao()
                    val merged = mergeAssistantJournalEntry(
                        existing = dao.find(dateIso),
                        targetDate = dateIso,
                        title = title,
                        body = body,
                        nowMillis = System.currentTimeMillis()
                    )
                    if (merged.kind != AssistantJournalWriteKind.ALREADY_PRESENT) {
                        dao.upsert(merged.entry)
                        wroteLocal = true
                    }
                }
                if (wroteLocal) {
                    val settings = settingsManager.current()
                    val effectiveTag = settings.supermemoryContainerTag
                        .trim()
                        .ifEmpty { AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG }
                    val supermemoryReady = settings.supermemoryEnabled &&
                        settings.supermemoryApiKey.isNotBlank() &&
                        EndpointValidator.validateSupermemoryTag(effectiveTag) is UrlValidationResult.Valid &&
                        !ToolCallingOrchestrator.isOtherCompanionTag(effectiveTag)
                    if (supermemoryReady) {
                        try {
                            SupermemoryClient().addMemory(
                                content = "[Journal $dateIso] $title: $body".trim(),
                                apiKey = settings.supermemoryApiKey,
                                containerTag = effectiveTag,
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Best-effort cloud sync: never fail a local home alarm write when offline.
                        }
                    }
                }
            },
            completeSingleTurnAi = { prompt ->
                val settings = settingsManager.current()
                val validEndpoint = EndpointValidator.validateLlmEndpoint(settings.llmEndpointUrl) is UrlValidationResult.Valid
                if (!validEndpoint || settings.llmModelId.isBlank() || settings.llmApiKey.isBlank()) {
                    null
                } else {
                    val messages = listOf(
                        OpenAiChatMessage(
                            role = "system",
                            content = "You are Mama (ADHD Sage), writing a brief, warm, grounded check-in entry into your own local journal after a 60-second home alarm wake. No tools, no code blocks."
                        ),
                        OpenAiChatMessage(role = "user", content = prompt)
                    )
                    llmClient.sendChatCompletionTurn(
                        endpointUrl = settings.llmEndpointUrl,
                        modelId = settings.llmModelId,
                        apiKey = settings.llmApiKey,
                        messages = messages,
                        tools = emptyList()
                    ).getOrNull()?.content
                }
            }
        )

        p.edit()
            .putString(lastStatusKey(alarm), receipt.status)
            .putString(lastRunKey(alarm), receipt.endedAtUtc)
            .putLong(lastRunMsKey(alarm), System.currentTimeMillis())
            .apply { if (receipt.status == "ok") remove(missedNoticeKey(alarm)) }
            .apply()
        val updatedReceipts = (listOf(receipt) + _state.value.recentReceipts).take(20)
        _state.value = _state.value.copy(recentReceipts = updatedReceipts)
        refresh(context, notice = receipt.summary)
        return receipt
    }
}
