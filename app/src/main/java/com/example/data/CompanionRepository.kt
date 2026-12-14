package com.example.data

import androidx.room.withTransaction
import com.example.data.backup.ParsedBackup
import com.example.data.backup.RestorePlan
import com.example.data.backup.planRestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.net.Uri
import com.example.data.backup.BackupDocumentPayload
import com.example.data.backup.BackupSerializer
import com.example.data.backup.ExternalDocumentFile
import com.example.data.backup.SafBackupManager
import com.example.data.backup.SafTransferSummary
import com.example.data.local.AppDatabase
import com.example.data.local.ChatMessageEntity
import com.example.data.local.DiagnosticLogEntity
import com.example.data.local.DocumentEntity
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity
import com.example.data.network.LlmAttachment
import com.example.data.network.LlmClient
import com.example.data.network.OpenAiChatMessage
import com.example.data.network.PiperHealthStatus
import com.example.data.network.PiperTtsClient
import com.example.data.network.PiperVoiceOption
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
import com.example.tools.GitHubReadClient
import com.example.tools.McpDiscoveredTool
import com.example.tools.McpHttpClient
import com.example.tools.PerplexityClient
import com.example.tools.SupermemoryClient
import com.example.tools.ToolCallingOrchestrator
import com.example.tools.ToolExecutionEnvironment
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

data class RestorePreview(val fileName: String, val bundle: ParsedBackup, val plan: RestorePlan)

internal suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

class CompanionRepository(
    private val database: AppDatabase,
    private val settingsManager: EncryptedSettingsManager,
    private val safBackupManager: SafBackupManager,
    private val sensorsManager: PhoneSensorsManager,
    private val llmClient: LlmClient = LlmClient(),
    private val perplexityClient: PerplexityClient = PerplexityClient(),
    private val githubReadClient: GitHubReadClient = GitHubReadClient(),
    private val mcpHttpClient: McpHttpClient = McpHttpClient(),
    private val supermemoryClient: SupermemoryClient = SupermemoryClient(),
    private val piperTtsClient: PiperTtsClient = PiperTtsClient(),
    private val documentStorageManager: DocumentStorageManager? = null,
) {
    fun chatMessages(limit: Int) = database.chatMessageDao().observeRecent(limit)
    val memories: Flow<List<MemoryEntity>> = database.memoryDao().observeAll()
    val journalEntries: Flow<List<JournalEntryEntity>> = database.journalDao().observeAll()
    val documents: Flow<List<DocumentEntity>> = database.documentDao().observeAll()
    val diagnosticLogs: Flow<List<DiagnosticLogEntity>> = database.diagnosticLogDao().observeLatest100()
    val totalMemoryCount: Flow<Int> = database.memoryDao().observeTotalCount()
    val pinnedMemoryCount: Flow<Int> = database.memoryDao().observePinnedCount()
    val totalJournalCount: Flow<Int> = database.journalDao().observeTotalCount()
    val totalDocumentCount: Flow<Int> = database.documentDao().observeTotalCount()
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
        location: CoarseLocationSnapshot? = null,
        allowSensors: Boolean = true,
        attachments: List<PreparedMediaPayload> = emptyList(),
    ): Result<Unit> {
        val transient = TransientLocation()
        val trimmed = userText.trim()
        if (trimmed.isEmpty() && attachedCameraJpeg == null && location == null && attachments.isEmpty()) {
            return Result.success(Unit)
        }
        val promptText = trimmed.ifEmpty {
            when {
                attachedCameraJpeg != null && attachments.isEmpty() -> "Please describe this snapshot."
                attachments.isNotEmpty() -> "Please analyze the attached file(s)."
                else -> "Here is my coarse location."
            }
        }

        val saved = settingsManager.current()
        val currentSettings = if (allowSensors) saved else saved.copy(
            sensorCameraEnabled = false, sensorLocationEnabled = false,
            sensorStatusEnabled = false, sensorSpeechEnabled = false,
        )
        if (attachedCameraJpeg != null && !currentSettings.sensorCameraEnabled ||
            location != null && !currentSettings.sensorLocationEnabled) {
            return Result.failure(IllegalStateException("Sensor disabled. Check the attachments before sending."))
        }
        val endpointCheck = EndpointValidator.validateLlmEndpoint(currentSettings.llmEndpointUrl)
        if (endpointCheck !is UrlValidationResult.Valid) {
            recordDiagnostic(DiagnosticAction.URL_REJECTED, ok = false)
            recordDiagnostic(DiagnosticAction.CHAT_SEND, ok = false)
            return Result.failure(IllegalArgumentException((endpointCheck as UrlValidationResult.Invalid).reason))
        }
        if (currentSettings.llmModelId.isBlank() || currentSettings.llmApiKey.isBlank()) {
            recordDiagnostic(DiagnosticAction.CHAT_SEND, ok = false)
            return Result.failure(
                IllegalStateException("Configure your Model ID and API Key in Settings before sending.")
            )
        }

        // Persist user prompt text locally (never persists raw camera snapshot or raw media bytes)
        val attachmentSummary = attachments.joinToString(", ") {
            "${it.displayName} (${it.summaryLabel})"
        }
        val localDisplayText = buildString {
            append(promptText)
            if (attachedCameraJpeg != null) {
                append("\n[In-memory camera snapshot attached]")
            }
            if (attachments.isNotEmpty()) {
                append("\n[Attached: $attachmentSummary]")
            }
        }
        val pending = ChatMessageEntity(role = "user", content = localDisplayText)

        val contextBlocks = attachments.mapNotNull { it.textContext.takeIf { ctx -> ctx.isNotBlank() } }
        val llmAttachments = attachments.flatMap { it.llmAttachments }
        val llmUserText = buildString {
            append(promptText)
            if (location != null) {
                append("\n")
                append(transient.attach(location))
            }
            if (contextBlocks.isNotEmpty()) {
                append("\n\n")
                append(contextBlocks.joinToString("\n\n"))
            }
        }.trim()

        val relevantContext = buildLocalContextPrompt(promptText, currentSettings)
        val recentHistory = database.chatMessageDao().recentConversation(19).asReversed() + pending
        val outgoingMessages = buildList {
            add(OpenAiChatMessage(role = "system", content = relevantContext))
            recentHistory.forEachIndexed { index, msg ->
                if (index == recentHistory.lastIndex) {
                    add(
                        OpenAiChatMessage(
                            role = msg.role,
                            content = llmUserText,
                            attachments = llmAttachments,
                        )
                    )
                } else {
                    add(OpenAiChatMessage(role = msg.role, content = msg.content))
                }
            }
        }

        val orchestrator = ToolCallingOrchestrator(
            gateway = llmClient,
            env = createToolExecutionEnvironment(transient),
        )
        val response = orchestrator.runConversation(
            settings = currentSettings,
            initialMessages = outgoingMessages,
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
                database.withTransaction {
                    database.chatMessageDao().insert(pending)
                    database.chatMessageDao().insert(
                        ChatMessageEntity(role = "assistant", content = transient.redact(parsed.cleanReply))
                    )
                }
                recordDiagnostic(DiagnosticAction.CHAT_SEND, ok = true)
                Result.success(Unit)
            },
            onFailure = { err ->
                recordDiagnostic(DiagnosticAction.CHAT_SEND, ok = false)
                Result.failure(err)
            },
        )
    }

    suspend fun clearChatHistory() {
        database.chatMessageDao().clearAll()
        recordDiagnostic(DiagnosticAction.CHAT_CLEAR, ok = true)
    }

    /**
     * Routes an allowlisted Discord bridge message through local Room memories/journal and
     * enabled v4 tools without logging Discord message text, usernames, or tokens.
     */
    suspend fun generateReplyForDiscordBridge(
        incomingText: String,
        attachments: List<LlmAttachment> = emptyList(),
    ): Result<String> {
        val trimmed = incomingText.trim()
        if (trimmed.isEmpty() && attachments.isEmpty()) return Result.success("")
        val prompt = trimmed.ifEmpty { "Please analyze the attached file(s)." }

        val currentSettings = settingsManager.current()
        val endpointCheck = EndpointValidator.validateLlmEndpoint(currentSettings.llmEndpointUrl)
        if (endpointCheck !is UrlValidationResult.Valid) {
            recordDiagnostic(DiagnosticAction.URL_REJECTED, ok = false)
            return Result.failure(IllegalArgumentException((endpointCheck as UrlValidationResult.Invalid).reason))
        }
        if (currentSettings.llmModelId.isBlank() || currentSettings.llmApiKey.isBlank()) {
            return Result.failure(IllegalStateException("LLM Model ID and API Key must be configured."))
        }

        val relevantContext = buildLocalContextPrompt(prompt, currentSettings)
        val outgoingMessages = listOf(
            OpenAiChatMessage(role = "system", content = relevantContext),
            OpenAiChatMessage(role = "user", content = prompt, attachments = attachments),
        )

        val orchestrator = ToolCallingOrchestrator(
            gateway = llmClient,
            env = createToolExecutionEnvironment(),
        )
        return orchestrator.runConversation(
            settings = currentSettings,
            initialMessages = outgoingMessages,
        ).map { rawReply ->
            val parsed = AvatarDirectiveParser.parseAndStrip(
                rawReply = rawReply,
                current = settingsManager.current().avatar,
            )
            if (parsed.avatarChanged) {
                settingsManager.update { it.copy(avatar = parsed.updatedAvatar) }
                recordDiagnostic(DiagnosticAction.AVATAR_UPDATE, ok = true)
            }
            parsed.cleanReply
        }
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

    suspend fun saveJournalEntry(original: JournalEntryEntity?, date: String, title: String, body: String) =
        database.withTransaction {
            val dao = database.journalDao()
            val target = java.time.LocalDate.parse(date.trim()).toString()
            validateJournalChange(original, original?.let { dao.find(it.date) }, target, dao.find(target))
            dao.upsert(JournalEntryEntity(target, title.trim(), body.trim(), System.currentTimeMillis()))
            if (original != null && original.date != target) dao.deleteByDate(original.date)
            recordDiagnostic(DiagnosticAction.JOURNAL_SAVE, ok = true)
        }

    suspend fun deleteJournalEntry(date: String) {
        database.journalDao().deleteByDate(date)
        recordDiagnostic(DiagnosticAction.JOURNAL_DELETE, ok = true)
    }

    suspend fun importDocumentFromSaf(
        uri: Uri,
        notes: String = "",
        tags: String = "",
    ): Result<DocumentEntity> {
        val storage = documentStorageManager
            ?: return Result.failure(IllegalStateException("Document storage is unavailable."))
        return storage.importFromSafUri(uri = uri, notes = notes, tags = tags).fold(
            onSuccess = { entity ->
                database.documentDao().upsert(entity)
                recordDiagnostic(DiagnosticAction.DOCUMENT_SAVE, ok = true)
                Result.success(entity)
            },
            onFailure = { err ->
                recordDiagnostic(DiagnosticAction.DOCUMENT_SAVE, ok = false)
                Result.failure(err)
            },
        )
    }

    suspend fun updateDocumentMetadata(
        document: DocumentEntity,
        notes: String,
        tags: String,
    ) {
        val normalizedTags = tags
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(", ")
        database.documentDao().upsert(
            document.copy(
                notes = notes.trim(),
                tags = normalizedTags,
                updatedAt = System.currentTimeMillis(),
            )
        )
        recordDiagnostic(DiagnosticAction.DOCUMENT_SAVE, ok = true)
    }

    suspend fun deleteDocument(document: DocumentEntity) {
        database.documentDao().deleteById(document.id)
        documentStorageManager?.deleteFile(document.storageFileName)
        recordDiagnostic(DiagnosticAction.DOCUMENT_DELETE, ok = true)
    }

    suspend fun decodeDocumentImageForChat(document: DocumentEntity): Result<CameraSnapshotResult> {
        val storage = documentStorageManager
            ?: return Result.failure(IllegalStateException("Document storage is unavailable."))
        return storage.decodeImageForChat(document)
    }

    suspend fun prepareMediaFromSafUri(uri: Uri): Result<PreparedMediaPayload> {
        val storage = documentStorageManager
            ?: return Result.failure(IllegalStateException("Document storage is unavailable."))
        return storage.prepareFromSafUri(uri)
    }

    suspend fun prepareDocumentForChat(document: DocumentEntity): Result<PreparedMediaPayload> {
        val storage = documentStorageManager
            ?: return Result.failure(IllegalStateException("Document storage is unavailable."))
        return storage.prepareDocumentForLlm(document)
    }

    suspend fun prepareMediaBytesForLlm(
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
    ): Result<PreparedMediaPayload> {
        val storage = documentStorageManager
            ?: return Result.failure(IllegalStateException("Document storage is unavailable."))
        return storage.prepareForLlm(bytes = bytes, fileName = fileName, mimeType = mimeType)
    }

    suspend fun exportToSafFolder(treeUri: Uri): Result<SafTransferSummary> {
        val (memoriesSnapshot, journalsSnapshot, documentsSnapshot) = database.withTransaction {
            Triple(
                database.memoryDao().getAllOnce(),
                database.journalDao().getAllOnce(),
                database.documentDao().getAllOnce(),
            )
        }
        val docPayloads = documentsSnapshot.map { doc ->
            BackupDocumentPayload(
                entity = doc,
                bytes = documentStorageManager?.readBytes(doc.storageFileName),
            )
        }
        val parts = withContext(Dispatchers.Default) {
            BackupSerializer.exportParts(
                memories = memoriesSnapshot,
                journals = journalsSnapshot,
                documents = docPayloads,
            )
        }
        val obsidianFiles = withContext(Dispatchers.Default) {
            BackupSerializer.buildObsidianMarkdownFiles(
                memories = memoriesSnapshot,
                journalEntries = journalsSnapshot,
                documents = documentsSnapshot,
            )
        }
        val externalDocs = docPayloads.mapNotNull { payload ->
            val rawBytes = payload.bytes ?: return@mapNotNull null
            ExternalDocumentFile(
                fileName = BackupSerializer.externalDocumentFileName(payload.entity),
                mimeType = payload.entity.mimeType,
                bytes = rawBytes,
            )
        }

        return safBackupManager.writeBundleToFolder(treeUri, parts, obsidianFiles, externalDocs).fold(
            onSuccess = { report ->
                recordDiagnostic(DiagnosticAction.SAF_EXPORT, ok = report.failedMirrors == 0)
                Result.success(
                    SafTransferSummary(
                        fileName = report.fileName,
                        failedMirrors = report.failedMirrors,
                        memoriesBefore = memoriesSnapshot.size,
                        memoriesAfter = memoriesSnapshot.size,
                        journalsBefore = journalsSnapshot.size,
                        journalsAfter = journalsSnapshot.size,
                        bundleMemories = memoriesSnapshot.size,
                        bundleJournals = journalsSnapshot.size,
                        documentsBefore = documentsSnapshot.size,
                        documentsAfter = documentsSnapshot.size,
                        bundleDocuments = documentsSnapshot.size,
                    )
                )
            },
            onFailure = { err ->
                recordDiagnostic(DiagnosticAction.SAF_EXPORT, ok = false)
                Result.failure(err)
            },
        )
    }

    suspend fun previewImport(documentUri: Uri): RestorePreview {
        val (name, json) = safBackupManager.readBundleFromDocument(documentUri).getOrThrow()
        val bundle = withContext(Dispatchers.Default) { BackupSerializer.importFromJson(json).getOrThrow() }
        return database.withTransaction {
            RestorePreview(
                name,
                bundle,
                bundle.planRestore(
                    database.memoryDao().getAllOnce(),
                    database.journalDao().getAllOnce(),
                    database.documentDao().getAllOnce(),
                ),
            )
        }
    }

    suspend fun restore(preview: RestorePreview): SafTransferSummary {
        val summary = database.withTransaction {
            val memories = database.memoryDao().getAllOnce()
            val journals = database.journalDao().getAllOnce()
            val docs = database.documentDao().getAllOnce()
            val plan = preview.bundle.planRestore(memories, journals, docs)
            check(plan == preview.plan) { "Local data changed. Review the backup again." }
            database.memoryDao().upsertAll(plan.memories)
            database.journalDao().upsertAll(plan.journals)
            if (plan.documents.isNotEmpty()) {
                database.documentDao().upsertAll(plan.documents.map { it.entity })
            }
            recordDiagnostic(DiagnosticAction.SAF_IMPORT, ok = true)
            SafTransferSummary(
                fileName = preview.fileName,
                memoriesBefore = memories.size,
                memoriesAfter = database.memoryDao().getAllOnce().size,
                journalsBefore = journals.size,
                journalsAfter = database.journalDao().getAllOnce().size,
                bundleMemories = plan.memories.size,
                bundleJournals = plan.journals.size,
                documentsBefore = docs.size,
                documentsAfter = database.documentDao().getAllOnce().size,
                bundleDocuments = plan.documents.size,
            )
        }
        // Write restored document binary payloads back to app-private filesDir/documents/
        for (docPayload in preview.plan.documents) {
            val bytes = docPayload.bytes ?: continue
            documentStorageManager?.writeBytes(docPayload.entity.storageFileName, bytes)
        }
        return summary
    }

    suspend fun saveSettings(updated: AppSettings): Result<Unit> {
        val llmValidation = EndpointValidator.validateLlmEndpoint(updated.llmEndpointUrl)
        if (llmValidation !is UrlValidationResult.Valid) {
            recordDiagnostic(DiagnosticAction.URL_REJECTED, ok = false)
            return Result.failure(IllegalArgumentException((llmValidation as UrlValidationResult.Invalid).reason))
        }
        if (updated.githubDefaultRepo.isNotBlank()) {
            val repoCheck = EndpointValidator.validateGitHubRepo(updated.githubDefaultRepo)
            if (repoCheck !is UrlValidationResult.Valid) {
                recordDiagnostic(DiagnosticAction.URL_REJECTED, ok = false)
                return Result.failure(IllegalArgumentException((repoCheck as UrlValidationResult.Invalid).reason))
            }
        }
        if (updated.mcpEnabled || updated.mcpServerUrl.isNotBlank()) {
            if (updated.mcpServerUrl.isNotBlank()) {
                val mcpCheck = EndpointValidator.validateMcpEndpoint(updated.mcpServerUrl)
                if (mcpCheck !is UrlValidationResult.Valid) {
                    recordDiagnostic(DiagnosticAction.URL_REJECTED, ok = false)
                    return Result.failure(IllegalArgumentException((mcpCheck as UrlValidationResult.Invalid).reason))
                }
            } else if (updated.mcpEnabled) {
                recordDiagnostic(DiagnosticAction.URL_REJECTED, ok = false)
                return Result.failure(IllegalArgumentException("Enter an HTTPS or 127.0.0.1 MCP server URL before enabling MCP."))
            }
        }
        if (updated.supermemoryContainerTag.isNotBlank()) {
            val tagCheck = EndpointValidator.validateSupermemoryTag(updated.supermemoryContainerTag)
            if (tagCheck !is UrlValidationResult.Valid) {
                recordDiagnostic(DiagnosticAction.URL_REJECTED, ok = false)
                return Result.failure(IllegalArgumentException((tagCheck as UrlValidationResult.Invalid).reason))
            }
        }
        if (updated.discordOwnerUserId.isNotBlank() &&
            !EndpointValidator.isValidDiscordSnowflake(updated.discordOwnerUserId)
        ) {
            recordDiagnostic(DiagnosticAction.URL_REJECTED, ok = false)
            return Result.failure(IllegalArgumentException("Discord Owner User ID must be a numeric snowflake (15–22 digits)."))
        }
        if (updated.discordChannelId.isNotBlank() &&
            !EndpointValidator.isValidDiscordSnowflake(updated.discordChannelId)
        ) {
            recordDiagnostic(DiagnosticAction.URL_REJECTED, ok = false)
            return Result.failure(IllegalArgumentException("Discord Allowed Channel ID must be a numeric snowflake (15–22 digits)."))
        }
        if (updated.discordFamilyBotIds.isNotBlank()) {
            val invalidIds = updated.discordFamilyBotIds
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() && !EndpointValidator.isValidDiscordSnowflake(it) }
            if (invalidIds.isNotEmpty()) {
                recordDiagnostic(DiagnosticAction.URL_REJECTED, ok = false)
                return Result.failure(IllegalArgumentException("Allowed Family Bot IDs must be comma-separated numeric snowflakes."))
            }
        }
        if (updated.piperTtsEnabled || updated.piperTtsEndpointUrl.isNotBlank()) {
            val candidatePiper = updated.piperTtsEndpointUrl.trim().ifEmpty { AppSettings.DEFAULT_PIPER_TTS_ENDPOINT }
            val piperCheck = PiperTtsClient.validateAndNormalizeBaseUrl(candidatePiper)
            if (piperCheck.isFailure) {
                recordDiagnostic(DiagnosticAction.URL_REJECTED, ok = false)
                return Result.failure(
                    IllegalArgumentException(piperCheck.exceptionOrNull()?.message ?: "Invalid Piper TTS endpoint URL.")
                )
            }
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
        val current = settingsManager.current()
        val result = sensorsManager.speakText(
            enabled = current.sensorSpeechEnabled,
            rawText = text,
            piperEnabled = current.piperTtsEnabled,
            piperEndpointUrl = current.piperTtsEndpointUrl,
            piperVoiceKey = current.piperTtsVoice,
            piperLengthScale = current.piperTtsLengthScalePct / 100f,
            piperFallbackToDevice = current.piperTtsFallbackToDevice,
            piperClient = piperTtsClient,
        )
        // Strictly metadata-only log; never logs speech text.
        recordDiagnostic(DiagnosticAction.SENSOR_SPEAK, ok = result.isSuccess)
        return result
    }

    suspend fun checkPiperHealth(endpointUrl: String): Result<PiperHealthStatus> =
        piperTtsClient.checkHealth(endpointUrl)

    suspend fun listPiperVoices(endpointUrl: String): Result<List<PiperVoiceOption>> =
        piperTtsClient.listVoices(endpointUrl)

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

    private fun createToolExecutionEnvironment(
        transient: TransientLocation = TransientLocation(),
    ): ToolExecutionEnvironment = object : ToolExecutionEnvironment {
        override suspend fun recordDiagnostic(action: DiagnosticAction, ok: Boolean) {
            this@CompanionRepository.recordDiagnostic(action, ok)
        }

        override suspend fun memorySearch(query: String, limit: Int): String {
            val all = database.memoryDao().getAllOnce()
            if (all.isEmpty()) return "No memories stored yet."
            val tokens = query.lowercase()
                .split(Regex("[^a-z0-9]+"))
                .filter { it.length >= 2 }
                .toSet()
            val matches = if (tokens.isEmpty()) {
                all.take(limit)
            } else {
                all.map { memory ->
                    val haystack = "${memory.title} ${memory.body} ${memory.tags}".lowercase()
                    val score = tokens.count { haystack.contains(it) } + if (memory.pinned) 1 else 0
                    memory to score
                }
                    .filter { it.second > 0 }
                    .sortedByDescending { it.second }
                    .map { it.first }
                    .take(limit)
            }
            if (matches.isEmpty()) return "No matching memories found."
            return matches.joinToString("\n") { m ->
                val pinFlag = if (m.pinned) "[PINNED] " else ""
                val tagSuffix = if (m.tags.isNotBlank()) " [tags: ${m.tags}]" else ""
                "- $pinFlag${m.title}$tagSuffix: ${m.body.take(400)}"
            }
        }

        override suspend fun memorySave(title: String, body: String, tags: String, pinned: Boolean): String {
            saveMemory(
                existingId = null,
                title = transient.redact(title),
                body = transient.redact(body),
                tags = transient.redact(tags),
                pinned = pinned,
                existingCreatedAt = null,
            )
            return "Saved local memory '$title'."
        }

        override suspend fun documentList(query: String, limit: Int): String {
            val all = database.documentDao().getAllOnce()
            if (all.isEmpty()) return "No uploaded documents stored yet."
            val q = query.trim().lowercase()
            val matches = if (q.isEmpty()) {
                all.take(limit)
            } else {
                all.filter { doc ->
                    doc.fileName.lowercase().contains(q) ||
                        doc.category.lowercase().contains(q) ||
                        doc.mimeType.lowercase().contains(q) ||
                        doc.notes.lowercase().contains(q) ||
                        doc.tags.lowercase().contains(q)
                }.take(limit)
            }
            if (matches.isEmpty()) return "No uploaded documents matched '$query'."
            return matches.joinToString("\n") { doc ->
                val sizeLabel = DocumentStorageManager.formatByteSize(doc.byteSize)
                val notePart = if (doc.notes.isNotBlank()) " — ${doc.notes.take(120)}" else ""
                "- [${doc.category}] ${doc.fileName} (id=${doc.id.take(8)}, $sizeLabel, ${doc.mimeType})$notePart"
            }
        }

        override suspend fun documentRead(idOrName: String): String {
            val needle = idOrName.trim().lowercase()
            val all = database.documentDao().getAllOnce()
            val match = all.firstOrNull {
                it.id.equals(needle, ignoreCase = true) ||
                    it.id.lowercase().startsWith(needle) ||
                    it.fileName.equals(needle, ignoreCase = true) ||
                    it.fileName.lowercase().contains(needle)
            } ?: return "No uploaded document found matching '$idOrName'."
            val sizeLabel = DocumentStorageManager.formatByteSize(match.byteSize)
            return buildString {
                appendLine("Document: ${match.fileName}")
                appendLine("Category: ${match.category} | MIME: ${match.mimeType} | Size: $sizeLabel")
                if (match.tags.isNotBlank()) appendLine("Tags: ${match.tags}")
                if (match.notes.isNotBlank()) appendLine("Notes: ${match.notes}")
                if (match.extractedText.isNotBlank()) {
                    appendLine()
                    appendLine(match.extractedText.take(6000))
                }
            }.trim()
        }

        override suspend fun journalRead(date: String?, limit: Int): String {
            val all = database.journalDao().getAllOnce()
            if (all.isEmpty()) return "No journal entries stored yet."
            val entries = if (!date.isNullOrBlank()) {
                all.filter { it.date == date }
            } else {
                all.take(limit)
            }
            if (entries.isEmpty()) return "No journal entries found for the requested date."
            return entries.joinToString("\n\n") { j ->
                "${j.date} — ${j.title}\n${j.body.take(800)}"
            }
        }

        override suspend fun journalWrite(date: String, title: String, body: String): String {
            try {
                saveJournalEntry(null, date, transient.redact(title), transient.redact(body))
            } catch (_: IllegalStateException) {
                return "Journal entry could not be created. Existing days must be edited in Journal."
            }
            return "Saved local journal entry for $date."
        }

        override suspend fun readDeviceStatus(): Result<String> =
            this@CompanionRepository.readDeviceStatus().map { it.toDisplaySummary() }

        override suspend fun readCoarseLocation(): Result<String> =
            this@CompanionRepository.readCoarseLocation().map { transient.attach(it) }

        override suspend fun speakText(text: String): Result<Unit> =
            this@CompanionRepository.speakText(text)

        override suspend fun perplexitySearch(query: String, apiKey: String, model: String): Result<String> =
            perplexityClient.search(query = query, apiKey = apiKey, model = model)

        override suspend fun webSearch(query: String, settings: AppSettings): Result<String> =
            perplexityClient.search(
                query = query,
                provider = settings.webSearchProvider,
                apiKey = settings.resolveWebSearchApiKey(),
                model = settings.perplexityModel,
            )

        override suspend fun githubListFiles(
            ownerRepo: String,
            path: String,
            ref: String?,
            pat: String,
        ): Result<String> = githubReadClient.listFiles(
            ownerRepo = ownerRepo,
            path = path,
            ref = ref,
            pat = pat,
        )

        override suspend fun githubGetFile(
            ownerRepo: String,
            path: String,
            ref: String?,
            pat: String,
        ): Result<String> = githubReadClient.getFile(
            ownerRepo = ownerRepo,
            path = path,
            ref = ref,
            pat = pat,
        )

        override suspend fun mcpListTools(serverUrl: String, bearerToken: String): Result<List<McpDiscoveredTool>> =
            mcpHttpClient.listTools(serverUrl = serverUrl, bearerToken = bearerToken)

        override suspend fun mcpCallTool(
            serverUrl: String,
            bearerToken: String,
            toolName: String,
            arguments: Map<String, Any?>,
        ): Result<String> = mcpHttpClient.callTool(
            serverUrl = serverUrl,
            bearerToken = bearerToken,
            toolName = toolName,
            arguments = arguments,
        )

        override suspend fun supermemorySearch(
            query: String,
            apiKey: String,
            containerTag: String,
            limit: Int,
        ): Result<String> = supermemoryClient.searchMemories(
            query = query,
            apiKey = apiKey,
            containerTag = containerTag,
            limit = limit,
        )

        override suspend fun supermemoryAdd(
            content: String,
            apiKey: String,
            containerTag: String,
        ): Result<String> = supermemoryClient.addMemory(
            content = content,
            apiKey = apiKey,
            containerTag = containerTag,
        )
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
        val uploadedDocuments = if (currentSettings.includeMemoryContext) {
            database.documentDao().getAllOnce().take(10)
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

        val effectiveSupermemoryTag = currentSettings.supermemoryContainerTag
            .trim()
            .ifEmpty { AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG }
        val supermemoryHits = if (
            currentSettings.supermemoryEnabled &&
            currentSettings.includeMemoryContext &&
            currentSettings.supermemoryApiKey.isNotBlank() &&
            EndpointValidator.validateSupermemoryTag(effectiveSupermemoryTag) is UrlValidationResult.Valid
        ) {
            val recallResult = supermemoryClient.searchForContext(
                query = userPrompt,
                apiKey = currentSettings.supermemoryApiKey,
                containerTag = effectiveSupermemoryTag,
                limit = 5,
            )
            recordDiagnostic(DiagnosticAction.SUPERMEMORY_CALL, ok = recallResult.isSuccess)
            recallResult.getOrDefault(emptyList())
        } else {
            emptyList()
        }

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
            if (uploadedDocuments.isNotEmpty()) {
                appendLine()
                appendLine("Uploaded documents in local Vault (readable with document_read):")
                uploadedDocuments.forEach { doc ->
                    val sizeLabel = DocumentStorageManager.formatByteSize(doc.byteSize)
                    val noteSuffix = if (doc.notes.isNotBlank()) " — ${doc.notes.take(100)}" else ""
                    appendLine("- [${doc.category}] ${doc.fileName} (id=${doc.id.take(8)}, $sizeLabel)$noteSuffix")
                }
            }
            if (supermemoryHits.isNotEmpty()) {
                appendLine()
                appendLine("Recalled Supermemory cloud memories (namespace: $effectiveSupermemoryTag):")
                supermemoryHits.forEach { hit ->
                    appendLine("- ${hit.content.take(500)}")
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
