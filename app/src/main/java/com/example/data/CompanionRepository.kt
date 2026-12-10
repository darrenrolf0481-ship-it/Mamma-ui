package com.example.data

import android.net.Uri
import com.example.data.backup.BackupSerializer
import com.example.data.backup.SafBackupManager
import com.example.data.backup.SafTransferSummary
import com.example.data.local.AppDatabase
import com.example.data.local.ChatMessageEntity
import com.example.data.local.DiagnosticLogEntity
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity
import com.example.data.network.LlmClient
import com.example.data.network.OpenAiChatMessage
import androidx.lifecycle.LifecycleOwner
import com.example.avatar.AvatarDirectiveParser
import com.example.avatar.AvatarState
import com.example.security.AppSettings
import com.example.security.DiagnosticAction
import com.example.security.DiagnosticRedactor
import com.example.security.EncryptedSettingsManager
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.example.sensors.CameraSnapshotResult
import com.example.sensors.CoarseLocationSnapshot
import com.example.sensors.DeviceStatusSnapshot
import com.example.sensors.PhoneSensorsManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

class CompanionRepository(
    private val database: AppDatabase,
    private val settingsManager: EncryptedSettingsManager,
    private val safBackupManager: SafBackupManager,
    private val sensorsManager: PhoneSensorsManager,
    private val llmClient: LlmClient = LlmClient(),
) {
    val chatMessages: Flow<List<ChatMessageEntity>> = database.chatMessageDao().observeAll()
    val memories: Flow<List<MemoryEntity>> = database.memoryDao().observeAll()
    val journalEntries: Flow<List<JournalEntryEntity>> = database.journalDao().observeAll()
    val diagnosticLogs: Flow<List<DiagnosticLogEntity>> = database.diagnosticLogDao().observeLatest100()
    val totalMemoryCount: Flow<Int> = database.memoryDao().observeTotalCount()
    val pinnedMemoryCount: Flow<Int> = database.memoryDao().observePinnedCount()
    val totalJournalCount: Flow<Int> = database.journalDao().observeTotalCount()
    val settings: StateFlow<AppSettings> = settingsManager.settings
    val isHardwareKeystoreBacked: Boolean = settingsManager.isHardwareKeystoreBacked

    suspend fun recordDiagnostic(action: DiagnosticAction, ok: Boolean) {
        val safe = DiagnosticRedactor.createSafeRecord(action = action, ok = ok)
        database.diagnosticLogDao().insert(
            DiagnosticLogEntity(
                timestamp = safe.timestampMs,
                action = safe.action.code,
                ok = safe.ok,
            )
        )
        database.diagnosticLogDao().trimToLatest100()
    }

    suspend fun sendUserMessage(
        userText: String,
        attachedCameraJpeg: ByteArray? = null,
    ): Result<Unit> {
        val trimmed = userText.trim()
        if (trimmed.isEmpty() && attachedCameraJpeg == null) return Result.success(Unit)
        val promptText = trimmed.ifEmpty { "Please describe this snapshot." }

        val currentSettings = settingsManager.current()
        val endpointCheck = EndpointValidator.validateLlmEndpoint(currentSettings.llmEndpointUrl)
        if (endpointCheck !is UrlValidationResult.Valid) {
            recordDiagnostic(DiagnosticAction.URL_REJECTED, ok = false)
            return Result.failure(IllegalArgumentException((endpointCheck as UrlValidationResult.Invalid).reason))
        }
        if (currentSettings.llmModelId.isBlank() || currentSettings.llmApiKey.isBlank()) {
            recordDiagnostic(DiagnosticAction.CHAT_SEND, ok = false)
            return Result.failure(
                IllegalStateException("Configure your Model ID and API Key in Settings before sending.")
            )
        }

        // Persist user prompt text locally (never persists raw camera snapshot bytes)
        val localDisplayText = if (attachedCameraJpeg != null) {
            "$promptText\n[In-memory camera snapshot attached]"
        } else {
            promptText
        }
        database.chatMessageDao().insert(
            ChatMessageEntity(
                role = "user",
                content = localDisplayText,
                createdAt = System.currentTimeMillis(),
            )
        )

        val relevantContext = buildLocalContextPrompt(promptText, currentSettings)
        val recentHistory = database.chatMessageDao().getAllOnce().takeLast(20)
        val outgoingMessages = buildList {
            add(OpenAiChatMessage(role = "system", content = relevantContext))
            recentHistory
                .filter { it.role == "user" || it.role == "assistant" }
                .forEach { msg ->
                    add(OpenAiChatMessage(role = msg.role, content = msg.content))
                }
        }

        val response = llmClient.sendChatCompletion(
            endpointUrl = currentSettings.llmEndpointUrl,
            modelId = currentSettings.llmModelId,
            apiKey = currentSettings.llmApiKey,
            messages = outgoingMessages,
            attachedImageJpeg = attachedCameraJpeg,
        )

        return response.fold(
            onSuccess = { rawReply ->
                val parsed = AvatarDirectiveParser.parseAndStrip(
                    rawReply = rawReply,
                    current = settingsManager.current().avatar,
                )
                if (parsed.avatarChanged) {
                    settingsManager.update { it.copy(avatar = parsed.updatedAvatar) }
                    recordDiagnostic(DiagnosticAction.AVATAR_UPDATE, ok = true)
                }
                database.chatMessageDao().insert(
                    ChatMessageEntity(
                        role = "assistant",
                        content = parsed.cleanReply,
                        createdAt = System.currentTimeMillis(),
                    )
                )
                recordDiagnostic(DiagnosticAction.CHAT_SEND, ok = true)
                Result.success(Unit)
            },
            onFailure = { err ->
                database.chatMessageDao().insert(
                    ChatMessageEntity(
                        role = "system",
                        content = err.message ?: "Request failed.",
                        createdAt = System.currentTimeMillis(),
                    )
                )
                recordDiagnostic(DiagnosticAction.CHAT_SEND, ok = false)
                Result.failure(err)
            },
        )
    }

    suspend fun clearChatHistory() {
        database.chatMessageDao().clearAll()
        recordDiagnostic(DiagnosticAction.CHAT_CLEAR, ok = true)
    }

    suspend fun saveMemory(
        existingId: String?,
        title: String,
        body: String,
        tags: String,
        pinned: Boolean,
        existingCreatedAt: Long?,
    ) {
        val now = System.currentTimeMillis()
        val normalizedTags = tags
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(", ")

        val entity = MemoryEntity(
            id = existingId ?: UUID.randomUUID().toString(),
            title = title.trim(),
            body = body.trim(),
            tags = normalizedTags,
            pinned = pinned,
            createdAt = existingCreatedAt ?: now,
            updatedAt = now,
        )
        database.memoryDao().upsert(entity)
        recordDiagnostic(
            action = if (existingId == null) DiagnosticAction.MEMORY_CREATE else DiagnosticAction.MEMORY_UPDATE,
            ok = true,
        )
    }

    suspend fun toggleMemoryPin(memory: MemoryEntity) {
        database.memoryDao().upsert(
            memory.copy(pinned = !memory.pinned, updatedAt = System.currentTimeMillis())
        )
        recordDiagnostic(DiagnosticAction.MEMORY_UPDATE, ok = true)
    }

    suspend fun deleteMemory(id: String) {
        database.memoryDao().deleteById(id)
        recordDiagnostic(DiagnosticAction.MEMORY_DELETE, ok = true)
    }

    suspend fun saveJournalEntry(date: String, title: String, body: String) {
        val entity = JournalEntryEntity(
            date = date.trim(),
            title = title.trim(),
            body = body.trim(),
            updatedAt = System.currentTimeMillis(),
        )
        database.journalDao().upsert(entity)
        recordDiagnostic(DiagnosticAction.JOURNAL_SAVE, ok = true)
    }

    suspend fun deleteJournalEntry(date: String) {
        database.journalDao().deleteByDate(date)
        recordDiagnostic(DiagnosticAction.JOURNAL_DELETE, ok = true)
    }

    suspend fun exportToSafFolder(treeUri: Uri): Result<SafTransferSummary> {
        val memoriesSnapshot = database.memoryDao().getAllOnce()
        val journalsSnapshot = database.journalDao().getAllOnce()
        val json = BackupSerializer.exportToJson(memoriesSnapshot, journalsSnapshot)

        return safBackupManager.writeBundleToFolder(treeUri, json).fold(
            onSuccess = { fileName ->
                recordDiagnostic(DiagnosticAction.SAF_EXPORT, ok = true)
                Result.success(
                    SafTransferSummary(
                        fileName = fileName,
                        memoriesBefore = memoriesSnapshot.size,
                        memoriesAfter = memoriesSnapshot.size,
                        journalsBefore = journalsSnapshot.size,
                        journalsAfter = journalsSnapshot.size,
                        bundleMemories = memoriesSnapshot.size,
                        bundleJournals = journalsSnapshot.size,
                    )
                )
            },
            onFailure = { err ->
                recordDiagnostic(DiagnosticAction.SAF_EXPORT, ok = false)
                Result.failure(err)
            },
        )
    }

    suspend fun importFromSafDocument(documentUri: Uri): Result<SafTransferSummary> {
        val memoriesBefore = database.memoryDao().getAllOnce().size
        val journalsBefore = database.journalDao().getAllOnce().size

        val readResult = safBackupManager.readBundleFromDocument(documentUri)
        if (readResult.isFailure) {
            recordDiagnostic(DiagnosticAction.SAF_IMPORT, ok = false)
            return Result.failure(readResult.exceptionOrNull() ?: IllegalStateException("Import failed."))
        }

        val (fileName, rawJson) = readResult.getOrThrow()
        val parsedResult = BackupSerializer.importFromJson(rawJson)
        if (parsedResult.isFailure) {
            recordDiagnostic(DiagnosticAction.SAF_IMPORT, ok = false)
            return Result.failure(parsedResult.exceptionOrNull() ?: IllegalArgumentException("Invalid backup."))
        }

        val parsed = parsedResult.getOrThrow()
        database.memoryDao().upsertAll(parsed.memories)
        database.journalDao().upsertAll(parsed.journalEntries)

        val memoriesAfter = database.memoryDao().getAllOnce().size
        val journalsAfter = database.journalDao().getAllOnce().size

        recordDiagnostic(DiagnosticAction.SAF_IMPORT, ok = true)
        return Result.success(
            SafTransferSummary(
                fileName = fileName,
                memoriesBefore = memoriesBefore,
                memoriesAfter = memoriesAfter,
                journalsBefore = journalsBefore,
                journalsAfter = journalsAfter,
                bundleMemories = parsed.memories.size,
                bundleJournals = parsed.journalEntries.size,
            )
        )
    }

    suspend fun saveSettings(updated: AppSettings): Result<Unit> {
        val llmValidation = EndpointValidator.validateLlmEndpoint(updated.llmEndpointUrl)
        if (llmValidation !is UrlValidationResult.Valid) {
            recordDiagnostic(DiagnosticAction.URL_REJECTED, ok = false)
            return Result.failure(IllegalArgumentException((llmValidation as UrlValidationResult.Invalid).reason))
        }
        settingsManager.save(updated)
        recordDiagnostic(DiagnosticAction.SETTINGS_SAVE, ok = true)
        return Result.success(Unit)
    }

    suspend fun clearStoredSecrets() {
        settingsManager.clearSecrets()
        recordDiagnostic(DiagnosticAction.SETTINGS_SAVE, ok = true)
    }

    suspend fun resetSettingsToDefaults() {
        settingsManager.resetToDefaults()
        recordDiagnostic(DiagnosticAction.SETTINGS_SAVE, ok = true)
    }

    suspend fun updateAvatar(avatar: AvatarState) {
        settingsManager.update { it.copy(avatar = avatar.clamped()) }
        recordDiagnostic(DiagnosticAction.AVATAR_UPDATE, ok = true)
    }

    suspend fun readDeviceStatus(): Result<DeviceStatusSnapshot> {
        val result = sensorsManager.readDeviceStatus(settingsManager.current().sensorStatusEnabled)
        recordDiagnostic(DiagnosticAction.SENSOR_STATUS, ok = result.isSuccess)
        return result
    }

    suspend fun readCoarseLocation(): Result<CoarseLocationSnapshot> {
        val result = sensorsManager.readCoarseLocation(settingsManager.current().sensorLocationEnabled)
        // Strictly metadata-only log; never logs or persists coordinates.
        recordDiagnostic(DiagnosticAction.SENSOR_LOCATION, ok = result.isSuccess)
        return result
    }

    suspend fun speakText(text: String): Result<Unit> {
        val result = sensorsManager.speakText(settingsManager.current().sensorSpeechEnabled, text)
        // Strictly metadata-only log; never logs speech text.
        recordDiagnostic(DiagnosticAction.SENSOR_SPEAK, ok = result.isSuccess)
        return result
    }

    suspend fun captureCameraSnapshot(
        lifecycleOwner: LifecycleOwner,
        useFrontCamera: Boolean = false,
    ): Result<CameraSnapshotResult> {
        val result = sensorsManager.captureInMemorySnapshot(
            enabled = settingsManager.current().sensorCameraEnabled,
            lifecycleOwner = lifecycleOwner,
            useFrontCamera = useFrontCamera,
        )
        // Strictly metadata-only log; never logs image data.
        recordDiagnostic(DiagnosticAction.SENSOR_CAMERA, ok = result.isSuccess)
        return result
    }

    private suspend fun buildLocalContextPrompt(
        userPrompt: String,
        currentSettings: AppSettings,
    ): String {
        val allMemories = if (currentSettings.includeMemoryContext) {
            database.memoryDao().getAllOnce()
        } else {
            emptyList()
        }
        val allJournals = if (currentSettings.includeJournalContext) {
            database.journalDao().getAllOnce()
        } else {
            emptyList()
        }

        val tokens = userPrompt.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 }
            .toSet()

        val maxMemories = currentSettings.maxContextMemories.coerceIn(
            AppSettings.MIN_CONTEXT_MEMORIES,
            AppSettings.MAX_CONTEXT_MEMORIES,
        )
        val pinned = allMemories.filter { it.pinned }.take(maxMemories)
        val remainingSlots = (maxMemories - pinned.size).coerceAtLeast(0)
        val matched = if (remainingSlots > 0) {
            allMemories
                .filter { !it.pinned }
                .map { memory ->
                    val haystack = "${memory.title} ${memory.body} ${memory.tags}".lowercase()
                    val score = tokens.count { token -> haystack.contains(token) }
                    memory to score
                }
                .filter { it.second > 0 }
                .sortedByDescending { it.second }
                .map { it.first }
                .take(remainingSlots)
        } else {
            emptyList()
        }

        val recentJournals = allJournals.take(3)

        return buildString {
            appendLine("You are ADHD, a private, helpful personal assistant.")
            if (currentSettings.avatar.aiControlEnabled) {
                appendLine()
                appendLine(AvatarDirectiveParser.buildSystemPromptInstructions(currentSettings.avatar))
            }
            if (pinned.isNotEmpty() || matched.isNotEmpty()) {
                appendLine()
                appendLine("Relevant local memories:")
                (pinned + matched).forEach { m ->
                    val tagSuffix = if (m.tags.isNotBlank()) " [tags: ${m.tags}]" else ""
                    appendLine("- ${m.title}$tagSuffix: ${m.body}")
                }
            }
            if (recentJournals.isNotEmpty()) {
                appendLine()
                appendLine("Recent journal entries:")
                recentJournals.forEach { j ->
                    val snippet = if (j.body.length > 280) "${j.body.take(280)}…" else j.body
                    appendLine("- ${j.date} (${j.title}): $snippet")
                }
            }
        }.trim()
    }
}
