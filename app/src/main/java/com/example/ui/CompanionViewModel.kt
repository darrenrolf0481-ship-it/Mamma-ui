package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.example.ai.NotebookStreamEvent
import com.example.ai.NotebookStudioMode
import com.example.data.RestorePreview
import com.example.data.attempt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flatMapLatest
import com.example.data.CompanionRepository
import com.example.data.DocumentStorageManager
import com.example.data.PreparedMediaPayload
import com.example.data.backup.PdfArchiveExporter
import com.example.data.backup.PdfExportOptions
import com.example.data.backup.SafBackupManager
import com.example.data.backup.SafTransferSummary
import com.example.data.local.AppDatabase
import com.example.data.local.ChatMessageEntity
import com.example.data.local.DiagnosticLogEntity
import com.example.data.local.DocumentEntity
import com.example.data.local.JournalEntryEntity
import com.example.data.local.BulkReviewPreview
import com.example.data.local.MemoryAuditState
import com.example.data.local.MemoryEntity
import com.example.data.local.MemoryReviewAction
import com.example.data.local.MemoryReviewHistoryEntity
import com.example.data.local.SecurityContextPolicy
import com.example.data.local.NotebookEntity
import com.example.data.local.NotebookNoteEntity
import com.example.data.local.NotebookSourceEntity
import com.example.data.network.PiperVoiceOption
import com.example.avatar.AvatarReactionAnalyzer
import com.example.avatar.AvatarReactionEvent
import com.example.avatar.AvatarReactionType
import com.example.avatar.AvatarState
import com.example.avatar.TaskCompletionKind
import com.example.bio.BioBackgroundService
import com.example.bio.BioRuntimeStateHolder
import com.example.bio.BioRuntimeStatus
import com.example.bio.BrainState
import com.example.bio.CompanionNotificationManager
import com.example.bio.HormonalProfile
import com.example.bio.MammaBrain
import com.example.bio.MammaBrainHost
import com.example.bio.OperatingMode
import com.example.bio.RawStimulus
import com.example.tools.NotebookLmMcpClient
import com.example.tools.RemoteNotebookLmAnswer
import com.example.tools.RemoteNotebookLmDetails
import com.example.tools.RemoteNotebookLmItem
import com.example.bio.StimulusType
import com.example.discord.DiscordBridgeService
import com.example.discord.DiscordBridgeStateHolder
import com.example.discord.DiscordConnectionState
import com.example.security.AppSettings
import com.example.security.EncryptedSettingsManager
import com.example.sensors.CameraSnapshotResult
import com.example.sensors.CoarseLocationSnapshot
import com.example.sensors.DeviceStatusSnapshot
import com.example.sensors.PhoneSensorsManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class CompanionTab {
    CHAT,
    VAULT,
    JOURNAL,
    SETTINGS,
}

data class VaultCounts(
    val totalMemories: Int = 0,
    val pinnedMemories: Int = 0,
    val totalJournals: Int = 0,
    val totalDocuments: Int = 0,
    val totalNotebooks: Int = 0,
)

sealed interface NotebookStreamUiState {
    data object Idle : NotebookStreamUiState
    data object Loading : NotebookStreamUiState
    data class Streaming(val text: String) : NotebookStreamUiState
    data class Completed(val text: String) : NotebookStreamUiState
    data class Error(val message: String) : NotebookStreamUiState
}

enum class NotebookSourceMode {
    NOTEBOOK_LM,
    LOCAL,
}

data class NotebookWorkspaceUiState(
    val sourceMode: NotebookSourceMode = NotebookSourceMode.NOTEBOOK_LM,
    val selectedNotebookId: String? = null,
    val streamState: NotebookStreamUiState = NotebookStreamUiState.Idle,
    val generatingStudioMode: NotebookStudioMode? = null,
    val remoteNotebooks: List<RemoteNotebookLmItem> = emptyList(),
    val selectedRemoteNotebookId: String? = null,
    val selectedRemoteDetails: RemoteNotebookLmDetails? = null,
    val isLoadingRemoteList: Boolean = false,
    val isLoadingRemoteDetails: Boolean = false,
    val isQueryingRemote: Boolean = false,
    val remoteError: String? = null,
    val remoteAnswer: RemoteNotebookLmAnswer? = null,
)

data class BannerNotice(
    val title: String,
    val message: String,
    val isError: Boolean = false,
)

/**
 * Strictly in-memory transient sensor state — never written to Room, SharedPreferences, or disk.
 */
data class SensorRuntimeState(
    val busySensor: String? = null,
    val lastStatus: DeviceStatusSnapshot? = null,
    val lastCoarseLocation: CoarseLocationSnapshot? = null,
    val pendingLocation: CoarseLocationSnapshot? = null,
    val pendingCameraSnapshot: CameraSnapshotResult? = null,
) {
    fun attachmentsForSend(fromComposer: Boolean): Pair<CameraSnapshotResult?, CoarseLocationSnapshot?> =
        if (fromComposer) pendingCameraSnapshot to pendingLocation else null to null
}

const val CHAT_FAILURE = "Message not sent"

class CompanionViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = CompanionRepository(
        database = AppDatabase.getInstance(application),
        settingsManager = EncryptedSettingsManager.create(application),
        safBackupManager = SafBackupManager(application),
        sensorsManager = PhoneSensorsManager(application),
        documentStorageManager = DocumentStorageManager(application),
        pdfArchiveExporter = PdfArchiveExporter(application),
        appContext = application.applicationContext,
    )

    private val _selectedTab = MutableStateFlow(CompanionTab.CHAT)
    val selectedTab: StateFlow<CompanionTab> = _selectedTab.asStateFlow()

    val settings: StateFlow<AppSettings> = repository.settings

    private val _draft = MutableStateFlow("")
    val draft = _draft.asStateFlow()
    private val _restorePreview = MutableStateFlow<RestorePreview?>(null)
    val restorePreview = _restorePreview.asStateFlow()
    private val historyLimit = MutableStateFlow(60)
    fun loadEarlier() { historyLimit.value += 60 }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val chatMessages: StateFlow<List<ChatMessageEntity>> = historyLimit.flatMapLatest(repository::chatMessages)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val canLoadEarlier = combine(repository.chatMessageCount(), historyLimit) { count, limit -> count > limit }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val memories: StateFlow<List<MemoryEntity>> = repository.memories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val journalEntries: StateFlow<List<JournalEntryEntity>> = repository.journalEntries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val documents: StateFlow<List<DocumentEntity>> = repository.documents
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val notebooks: StateFlow<List<NotebookEntity>> = repository.notebooks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val notebookSources: StateFlow<List<NotebookSourceEntity>> = repository.notebookSources
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val notebookNotes: StateFlow<List<NotebookNoteEntity>> = repository.notebookNotes
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val diagnosticLogs: StateFlow<List<DiagnosticLogEntity>> = repository.diagnosticLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val auditMeta: StateFlow<com.example.data.local.AuditMetaEntity?> = repository.auditMeta
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val vaultCounts: StateFlow<VaultCounts> = combine(
        repository.totalMemoryCount,
        repository.pinnedMemoryCount,
        repository.totalJournalCount,
        repository.totalDocumentCount,
        repository.totalNotebookCount,
    ) { totalM, pinnedM, totalJ, totalD, totalN ->
        VaultCounts(
            totalMemories = totalM,
            pinnedMemories = pinnedM,
            totalJournals = totalJ,
            totalDocuments = totalD,
            totalNotebooks = totalN,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VaultCounts())

    private val _notebookUiState = MutableStateFlow(NotebookWorkspaceUiState())
    val notebookUiState: StateFlow<NotebookWorkspaceUiState> = _notebookUiState.asStateFlow()
    private var notebookAskJob: Job? = null

    private val _isSendingChat = MutableStateFlow(false)
    val isSendingChat: StateFlow<Boolean> = _isSendingChat.asStateFlow()

    private val _isTransferringSaf = MutableStateFlow(false)
    val isTransferringSaf: StateFlow<Boolean> = _isTransferringSaf.asStateFlow()

    private val _sensorState = MutableStateFlow(SensorRuntimeState())
    val sensorState: StateFlow<SensorRuntimeState> = _sensorState.asStateFlow()

    private val _piperVoices = MutableStateFlow<List<PiperVoiceOption>>(emptyList())
    val piperVoices: StateFlow<List<PiperVoiceOption>> = _piperVoices.asStateFlow()

    private val _piperStatus = MutableStateFlow<String?>(null)
    val piperStatus: StateFlow<String?> = _piperStatus.asStateFlow()

    private val _isTestingPiper = MutableStateFlow(false)
    val isTestingPiper: StateFlow<Boolean> = _isTestingPiper.asStateFlow()

    private val _pendingAttachments = MutableStateFlow<List<PreparedMediaPayload>>(emptyList())
    val pendingAttachments: StateFlow<List<PreparedMediaPayload>> = _pendingAttachments.asStateFlow()

    val discordConnectionState: StateFlow<DiscordConnectionState> = DiscordBridgeStateHolder.state

    val bioRuntimeStatus: StateFlow<BioRuntimeStatus> = BioRuntimeStateHolder.status

    private val brain: MammaBrain = MammaBrainHost.getOrCreate(application)
    val lastHormones: StateFlow<HormonalProfile> = brain.lastHormones
    val operatingMode: StateFlow<OperatingMode> = brain.operatingMode

    private val _notice = MutableStateFlow<BannerNotice?>(null)
    val notice: StateFlow<BannerNotice?> = _notice.asStateFlow()

    private val _lastSafSummary = MutableStateFlow<SafTransferSummary?>(null)
    val lastSafSummary: StateFlow<SafTransferSummary?> = _lastSafSummary.asStateFlow()

    private val _avatarReaction = MutableStateFlow(AvatarReactionEvent())
    val avatarReaction: StateFlow<AvatarReactionEvent> = _avatarReaction.asStateFlow()

    private var reactionSequence: Long = 0L
    private var reactionResetJob: Job? = null
    private var isUserDrafting: Boolean = false

    init {
        CompanionNotificationManager.ensureChannels(application)
        // Ensure Mama's verbatim `ADHD prompt .pdf` is persisted in her local Vault on first launch
        viewModelScope.launch {
            repository.ensureBundledIdentityPromptInVault()
        }
        // 1s idle endocrine tick loop so hormone bars evolve smoothly even with no messages
        viewModelScope.launch {
            brain.runTicks()
        }
        if (settings.value.alwaysOnBackgroundEnabled && !BioRuntimeStateHolder.status.value.isRunning) {
            runCatching { BioBackgroundService.start(application) }
        }
    }

    fun ensureAdhdPromptPdfInVault() {
        viewModelScope.launch {
            repository.ensureBundledIdentityPromptInVault(force = true).fold(
                onSuccess = { added ->
                    showNotice(
                        title = "Vault Identity Reference",
                        message = if (added) {
                            "ADHD prompt .pdf saved to Mama's local Vault."
                        } else {
                            "ADHD prompt .pdf is already present in Mama's local Vault."
                        },
                    )
                },
                onFailure = { err ->
                    showNotice(
                        title = "Vault Save Failed",
                        message = err.message ?: "Could not save ADHD prompt .pdf to Vault.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun selectTab(tab: CompanionTab) {
        _selectedTab.value = tab
    }

    fun dismissNotice() {
        _notice.value = null
    }

    fun showNotice(title: String, message: String, isError: Boolean = false) {
        _notice.value = BannerNotice(title = title, message = message, isError = isError)
    }

    fun onChatDraftChanged(draft: String) {
        _draft.value = draft
        val hasText = draft.isNotBlank()
        isUserDrafting = hasText
        if (_isSendingChat.value || _avatarReaction.value.isActiveBurst) return
        if (hasText && _avatarReaction.value.type != AvatarReactionType.LISTENING) {
            _avatarReaction.value = AvatarReactionEvent(
                type = AvatarReactionType.LISTENING,
                triggerId = ++reactionSequence,
                badgeText = AvatarReactionType.LISTENING.label,
            )
        } else if (!hasText && _avatarReaction.value.type == AvatarReactionType.LISTENING) {
            _avatarReaction.value = AvatarReactionEvent(type = AvatarReactionType.IDLE, triggerId = ++reactionSequence)
        }
    }

    fun triggerAvatarReaction(
        type: AvatarReactionType,
        badgeText: String? = null,
    ) {
        reactionResetJob?.cancel()
        val seq = ++reactionSequence
        _avatarReaction.value = AvatarReactionEvent(
            type = type,
            triggerId = seq,
            badgeText = badgeText ?: type.label,
        )
        if (type.durationMs > 0L) {
            reactionResetJob = viewModelScope.launch {
                delay(type.durationMs + 80L)
                if (_avatarReaction.value.triggerId == seq) {
                    val restType = if (isUserDrafting && !_isSendingChat.value) {
                        AvatarReactionType.LISTENING
                    } else {
                        AvatarReactionType.IDLE
                    }
                    _avatarReaction.value = AvatarReactionEvent(
                        type = restType,
                        triggerId = ++reactionSequence,
                        badgeText = if (restType == AvatarReactionType.LISTENING) restType.label else null,
                    )
                }
            }
        }
    }

    private fun triggerTaskCompletionReaction(success: Boolean, kind: TaskCompletionKind) {
        val event = AvatarReactionAnalyzer.reactToTaskCompletion(success = success, kind = kind)
        triggerAvatarReaction(type = event.type, badgeText = event.badgeText)
    }

    private var activeChatJob: kotlinx.coroutines.Job? = null

    fun sendChatMessage() = submitMessage(_draft.value, fromComposer = true)

    fun cancelActiveChatTurn() {
        activeChatJob?.cancel()
    }

    /** Submits a single-flight chat turn from the local agent gateway (never attaches sensors/camera). */
    suspend fun gatewayMessagesSnapshot(limit: Int = 50): List<ChatMessageEntity> =
        repository.recentChatMessagesSnapshot(limit)

    private val _memoryAuditState = MutableStateFlow<MemoryAuditState>(MemoryAuditState.Idle)
    val memoryAuditState: StateFlow<MemoryAuditState> = _memoryAuditState.asStateFlow()

    val memoryReviewHistory: StateFlow<List<MemoryReviewHistoryEntity>> =
        repository.memoryReviewHistory.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    private val _reviewStatusMessage = MutableStateFlow<String?>(null)
    val reviewStatusMessage: StateFlow<String?> = _reviewStatusMessage.asStateFlow()

    fun dismissReviewStatus() {
        _reviewStatusMessage.value = null
    }

    private fun persistLegacyAllowlist(ids: Set<String>) {
        val csv = ids.sorted().joinToString(", ")
        repository.setLegacyCoreAllowlist(csv)
    }

    fun applySingleMemoryReview(memory: MemoryEntity, action: MemoryReviewAction) {
        viewModelScope.launch {
            val result = repository.applySingleMemoryReview(memory, action, ::persistLegacyAllowlist)
            _reviewStatusMessage.value = result.reason
            refreshMemoryAudit()
        }
    }

    fun applyBulkMemoryReview(preview: BulkReviewPreview) {
        viewModelScope.launch {
            val result = repository.applyBulkMemoryReview(preview, ::persistLegacyAllowlist)
            _reviewStatusMessage.value =
                "Applied ${result.appliedCount} • Skipped stale: ${result.skippedStaleCount} • Skipped quarantined: ${result.skippedQuarantinedCount} • Skipped UNKNOWN: ${result.skippedUnknownCount}."
            refreshMemoryAudit()
        }
    }

    fun undoReviewBatch(batchId: String) {
        viewModelScope.launch {
            val count = repository.undoReviewBatch(batchId, ::persistLegacyAllowlist)
            _reviewStatusMessage.value = "Undid batch ($count records restored)."
            refreshMemoryAudit()
        }
    }

    fun undoSingleReviewEntry(entry: MemoryReviewHistoryEntity) {
        viewModelScope.launch {
            val ok = repository.undoSingleReviewEntry(entry, ::persistLegacyAllowlist)
            _reviewStatusMessage.value = if (ok) "Decision undone." else "Entry could not be undone."
            refreshMemoryAudit()
        }
    }

    fun refreshMemoryAudit() {
        if (_memoryAuditState.value is MemoryAuditState.Loading) return
        _memoryAuditState.value = MemoryAuditState.Loading
        viewModelScope.launch {
            _memoryAuditState.value = repository.runMemoryAudit()
        }
    }

    suspend fun gatewayMemoryAudit(): MemoryAuditState =
        repository.runMemoryAudit()

    suspend fun gatewayMemoriesSnapshot(): List<MemoryEntity> =
        repository.memoriesSnapshot()

    suspend fun gatewayJournalsSnapshot(): List<JournalEntryEntity> =
        repository.journalsSnapshot()

    suspend fun sendGatewayChat(rawPrompt: String): Result<String> {
        val text = rawPrompt.trim()
        if (text.isEmpty()) return Result.failure(IllegalArgumentException("Prompt cannot be empty."))
        if (_isSendingChat.value) return Result.failure(IllegalStateException("Mama is already replying."))
        if (!settings.value.isLlmReady) {
            return Result.failure(IllegalStateException("Configure the model and API key in Settings first."))
        }
        val previousId = repository.recentChatMessagesSnapshot(10).lastOrNull { it.role == "assistant" }?.id
        _isSendingChat.value = true
        return try {
            val result = repository.sendUserMessage(
                userText = text,
                attachedCameraJpeg = null,
                location = null,
                allowSensors = false,
                attachments = emptyList(),
            )
            result.map {
                val fresh = repository.recentChatMessagesSnapshot(10).lastOrNull { it.role == "assistant" }
                if (fresh != null && fresh.id != previousId) {
                    fresh.content
                } else {
                    fresh?.content ?: "Done."
                }
            }
        } finally {
            _isSendingChat.value = false
        }
    }

    private fun submitMessage(text: String, fromComposer: Boolean) {
        if (_isSendingChat.value) return
        val (attachedSnapshot, location) = _sensorState.value.attachmentsForSend(fromComposer)
        val mediaAttachments = if (fromComposer) _pendingAttachments.value else emptyList()
        if (text.isBlank() && attachedSnapshot == null && location == null && mediaAttachments.isEmpty()) return
        if (!settings.value.isLlmReady) {
            showNotice("Setup needed", "Configure the model and API key in Settings. Your draft is safe.", true)
            return
        }
        if (_notice.value?.title == CHAT_FAILURE) dismissNotice()
        _isSendingChat.value = true
        brain.onChatMessage(
            text = text,
            hasMedia = attachedSnapshot != null || mediaAttachments.isNotEmpty(),
            source = "chat_user",
        )
        val promptReaction = AvatarReactionAnalyzer.reactToUserPrompt(text)
        if (promptReaction != AvatarReactionType.IDLE) {
            triggerAvatarReaction(promptReaction)
        }
        activeChatJob = viewModelScope.launch {
            val result = attempt {
                repository.sendUserMessage(
                    userText = text,
                    attachedCameraJpeg = attachedSnapshot?.jpegBytes,
                    location = location,
                    allowSensors = fromComposer,
                    attachments = mediaAttachments,
                ).getOrThrow()
            }
            _isSendingChat.value = false
            if (fromComposer && result.isSuccess) {
                if (_draft.value == text) onChatDraftChanged("")
                val current = _sensorState.value
                _sensorState.value = current.copy(
                    pendingCameraSnapshot = current.pendingCameraSnapshot.takeUnless { it === attachedSnapshot },
                    pendingLocation = current.pendingLocation.takeUnless { it === location },
                )
                if (mediaAttachments.isNotEmpty()) {
                    _pendingAttachments.value = _pendingAttachments.value.filterNot { candidate ->
                        mediaAttachments.any { sent -> sent === candidate }
                    }
                }
            }
            result.fold(
                onSuccess = {
                    brain.tryPerceive(
                        RawStimulus(
                            type = StimulusType.COGNITIVE,
                            magnitude = 0.72,
                            source = "chat_reply",
                        )
                    )
                    triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.CHAT_REPLY)
                },
                onFailure = { err ->
                    brain.tryPerceive(
                        RawStimulus(
                            type = StimulusType.NOCICEPTIVE,
                            magnitude = 0.75,
                            source = "chat_error",
                        )
                    )
                    triggerTaskCompletionReaction(success = false, kind = TaskCompletionKind.CHAT_REPLY)
                    _notice.value = BannerNotice(
                        title = if (fromComposer) CHAT_FAILURE else "Avatar styling failed",
                        message = err.message ?: "Unable to complete request.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun clearChat() {
        viewModelScope.launch {
            repository.clearChatHistory()
            _notice.value = BannerNotice(
                title = "Chat Cleared",
                message = "Conversation cleared. Saved memories and journal entries were kept intact.",
            )
        }
    }

    fun saveMemory(
        existing: MemoryEntity?,
        title: String,
        body: String,
        tags: String,
        pinned: Boolean,
    ) {
        if (title.isBlank() && body.isBlank()) return
        viewModelScope.launch {
            repository.saveMemory(
                existingId = existing?.id,
                title = title.ifBlank { body.take(48) },
                body = body,
                tags = tags,
                pinned = pinned,
                existingCreatedAt = existing?.createdAt,
            )
            triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.MEMORY_SAVED)
        }
    }

    fun togglePin(memory: MemoryEntity) {
        viewModelScope.launch {
            repository.toggleMemoryPin(memory)
            triggerAvatarReaction(AvatarReactionType.NOD_ACKNOWLEDGE, if (memory.pinned) "Unpinned" else "Pinned")
        }
    }

    fun deleteMemory(id: String) {
        viewModelScope.launch {
            repository.deleteMemory(id)
        }
    }

    fun uploadDocument(uri: Uri) {
        if (_isTransferringSaf.value) return
        viewModelScope.launch {
            _isTransferringSaf.value = true
            val result = repository.importDocumentFromSaf(uri)
            _isTransferringSaf.value = false
            result.fold(
                onSuccess = { doc ->
                    triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.MEMORY_SAVED)
                    _notice.value = BannerNotice(
                        title = "Document Saved",
                        message = "${doc.fileName} (${doc.category}, ${DocumentStorageManager.formatByteSize(doc.byteSize)}) saved locally. Included automatically in SAF backups.",
                    )
                },
                onFailure = { err ->
                    _notice.value = BannerNotice(
                        title = "Upload Failed",
                        message = err.message ?: "Could not save selected document.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun updateDocumentMetadata(document: DocumentEntity, notes: String, tags: String) {
        viewModelScope.launch {
            repository.updateDocumentMetadata(document, notes, tags)
            triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.MEMORY_SAVED)
        }
    }

    fun deleteDocument(document: DocumentEntity) {
        viewModelScope.launch {
            repository.deleteDocument(document)
            _notice.value = BannerNotice(
                title = "Document Removed",
                message = "Removed ${document.fileName} from local storage.",
            )
        }
    }

    fun selectNotebook(notebookId: String?) {
        if (_notebookUiState.value.selectedNotebookId != notebookId) {
            notebookAskJob?.cancel()
            notebookAskJob = null
            _notebookUiState.value = _notebookUiState.value.copy(
                selectedNotebookId = notebookId,
                streamState = NotebookStreamUiState.Idle,
            )
        }
    }

    fun saveNotebook(
        existing: NotebookEntity?,
        title: String,
        description: String,
        pinned: Boolean,
        openAfterSave: Boolean = true,
    ) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val saved = repository.saveNotebook(
                existing = existing,
                title = title,
                description = description,
                pinned = pinned,
            )
            triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.MEMORY_SAVED)
            if (openAfterSave) {
                _notebookUiState.value = _notebookUiState.value.copy(
                    selectedNotebookId = saved.id,
                    streamState = NotebookStreamUiState.Idle,
                )
            }
            showNotice("Notebook Saved", "${saved.title} is ready in Vault.")
        }
    }

    fun toggleNotebookPin(notebook: NotebookEntity) {
        viewModelScope.launch {
            repository.toggleNotebookPin(notebook)
            triggerAvatarReaction(
                AvatarReactionType.NOD_ACKNOWLEDGE,
                if (notebook.pinned) "Unpinned" else "Pinned",
            )
        }
    }

    fun deleteNotebook(notebookId: String) {
        viewModelScope.launch {
            if (_notebookUiState.value.selectedNotebookId == notebookId) {
                notebookAskJob?.cancel()
                notebookAskJob = null
                _notebookUiState.value = _notebookUiState.value.copy(
                    selectedNotebookId = null,
                    streamState = NotebookStreamUiState.Idle,
                )
            }
            repository.deleteNotebook(notebookId)
            showNotice("Notebook Deleted", "Notebook and its local notes were removed.")
        }
    }

    fun addDocumentSourceToNotebook(notebookId: String, document: DocumentEntity) {
        viewModelScope.launch {
            val added = repository.addDocumentSourceToNotebook(notebookId, document)
            if (added == null) {
                showNotice("Source Blocked", "${document.fileName} is excluded by provenance or quarantine policy.")
                return@launch
            }
            triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.MEMORY_SAVED)
            showNotice("Source Added", "${document.fileName} added to notebook.")
        }
    }

    fun addMemorySourceToNotebook(notebookId: String, memory: MemoryEntity) {
        viewModelScope.launch {
            val added = repository.addMemorySourceToNotebook(notebookId, memory)
            if (added == null) {
                showNotice("Source Blocked", "${memory.title} is excluded by provenance or quarantine policy.")
                return@launch
            }
            triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.MEMORY_SAVED)
            showNotice("Source Added", "${memory.title} added to notebook.")
        }
    }

    fun addJournalSourceToNotebook(notebookId: String, journal: JournalEntryEntity) {
        viewModelScope.launch {
            val added = repository.addJournalSourceToNotebook(notebookId, journal)
            if (added == null) {
                showNotice("Source Blocked", "Journal ${journal.date} is excluded by provenance or quarantine policy.")
                return@launch
            }
            triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.MEMORY_SAVED)
            showNotice("Source Added", "Journal ${journal.date} added to notebook.")
        }
    }

    fun addNoteSourceToNotebook(notebookId: String, title: String, content: String) {
        if (title.isBlank() && content.isBlank()) return
        viewModelScope.launch {
            val saved = repository.addNoteSourceToNotebook(notebookId, title, content)
            triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.MEMORY_SAVED)
            showNotice("Source Added", "${saved.title} added to notebook.")
        }
    }

    fun removeNotebookSource(sourceId: String) {
        viewModelScope.launch {
            repository.removeNotebookSource(sourceId)
        }
    }

    fun setNotebookSourceMode(mode: NotebookSourceMode) {
        _notebookUiState.value = _notebookUiState.value.copy(
            sourceMode = mode,
            remoteError = null,
        )
        if (mode == NotebookSourceMode.NOTEBOOK_LM &&
            settings.value.mcpEnabled &&
            settings.value.mcpServerUrl.isNotBlank() &&
            _notebookUiState.value.remoteNotebooks.isEmpty()
        ) {
            refreshRemoteNotebookLmList()
        }
    }

    fun connectLocalNotebookLm(serverUrl: String, bearerToken: String) {
        val cleanUrl = serverUrl.trim().ifEmpty { NotebookLmMcpClient.DEFAULT_LOCAL_NOTEBOOKLM_URL }
        viewModelScope.launch {
            val updated = settings.value.copy(
                mcpEnabled = true,
                mcpServerUrl = cleanUrl,
                mcpBearerToken = bearerToken.trim().ifEmpty { settings.value.mcpBearerToken },
            )
            repository.saveSettings(updated).fold(
                onSuccess = {
                    _notebookUiState.value = _notebookUiState.value.copy(
                        sourceMode = NotebookSourceMode.NOTEBOOK_LM,
                        remoteError = null,
                    )
                    refreshRemoteNotebookLmList()
                },
                onFailure = { err ->
                    _notebookUiState.value = _notebookUiState.value.copy(
                        remoteError = err.message ?: "Could not save MCP NotebookLM settings.",
                    )
                },
            )
        }
    }

    fun refreshRemoteNotebookLmList() {
        viewModelScope.launch {
            _notebookUiState.value = _notebookUiState.value.copy(
                isLoadingRemoteList = true,
                remoteError = null,
            )
            repository.listRemoteNotebookLm().fold(
                onSuccess = { items ->
                    _notebookUiState.value = _notebookUiState.value.copy(
                        remoteNotebooks = items,
                        isLoadingRemoteList = false,
                        remoteError = null,
                    )
                },
                onFailure = { err ->
                    _notebookUiState.value = _notebookUiState.value.copy(
                        isLoadingRemoteList = false,
                        remoteError = err.message ?: "Could not reach NotebookLM MCP server.",
                    )
                },
            )
        }
    }

    fun selectRemoteNotebookLm(item: RemoteNotebookLmItem?) {
        if (item == null) {
            _notebookUiState.value = _notebookUiState.value.copy(
                selectedRemoteNotebookId = null,
                selectedRemoteDetails = null,
                remoteAnswer = null,
                remoteError = null,
                isLoadingRemoteDetails = false,
            )
            return
        }
        _notebookUiState.value = _notebookUiState.value.copy(
            selectedRemoteNotebookId = item.id,
            selectedRemoteDetails = null,
            remoteAnswer = null,
            remoteError = null,
            isLoadingRemoteDetails = true,
        )
        viewModelScope.launch {
            repository.getRemoteNotebookLmDetails(
                notebookId = item.id,
                fallbackTitle = item.title,
            ).fold(
                onSuccess = { details ->
                    _notebookUiState.value = _notebookUiState.value.copy(
                        selectedRemoteDetails = details,
                        isLoadingRemoteDetails = false,
                    )
                },
                onFailure = { err ->
                    _notebookUiState.value = _notebookUiState.value.copy(
                        isLoadingRemoteDetails = false,
                        remoteError = err.message ?: "Could not load NotebookLM sources.",
                    )
                },
            )
        }
    }

    fun askRemoteNotebookLm(notebookId: String, question: String) {
        val trimmed = question.trim()
        if (trimmed.isEmpty()) return
        val existingConvId = _notebookUiState.value.remoteAnswer?.conversationId
        _notebookUiState.value = _notebookUiState.value.copy(
            isQueryingRemote = true,
            remoteError = null,
        )
        brain.onChatMessage(trimmed, hasMedia = false, source = "notebooklm_query")
        viewModelScope.launch {
            repository.queryRemoteNotebookLm(
                notebookId = notebookId,
                query = trimmed,
                conversationId = existingConvId,
            ).fold(
                onSuccess = { answer ->
                    _notebookUiState.value = _notebookUiState.value.copy(
                        isQueryingRemote = false,
                        remoteAnswer = answer,
                        remoteError = null,
                    )
                    triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.MEMORY_SAVED)
                },
                onFailure = { err ->
                    _notebookUiState.value = _notebookUiState.value.copy(
                        isQueryingRemote = false,
                        remoteError = err.message ?: "NotebookLM query failed.",
                    )
                },
            )
        }
    }

    fun saveRemoteNotebookLmNote(notebookId: String, title: String, content: String) {
        viewModelScope.launch {
            repository.createRemoteNotebookLmNote(notebookId, title, content).fold(
                onSuccess = {
                    showNotice("NotebookLM Note Saved", "Saved research note to your NotebookLM notebook.")
                },
                onFailure = { err ->
                    showNotice("Note Save Failed", err.message ?: "Could not save note to NotebookLM.", isError = true)
                },
            )
        }
    }

    fun saveRemoteAnswerToMemory(title: String, body: String) {
        saveMemory(
            existing = null,
            title = title,
            body = body,
            tags = "notebooklm, research",
            pinned = false,
        )
    }

    fun askGeminiNotebook(notebookId: String, question: String) {
        val trimmed = question.trim()
        if (trimmed.isEmpty()) {
            _notebookUiState.value = _notebookUiState.value.copy(
                streamState = NotebookStreamUiState.Error("Enter a question for Gemini to answer from this notebook."),
            )
            return
        }
        notebookAskJob?.cancel()
        notebookAskJob = viewModelScope.launch {
            _notebookUiState.value = _notebookUiState.value.copy(
                streamState = NotebookStreamUiState.Loading,
            )
            brain.tryPerceive(
                RawStimulus(
                    type = StimulusType.COGNITIVE,
                    magnitude = 0.58,
                    source = "gemini_notebook_ask",
                )
            )
            try {
                repository.askGeminiNotebookStream(
                    notebookId = notebookId,
                    question = trimmed,
                    saveNoteOnSuccess = true,
                ).collect { event ->
                    when (event) {
                        NotebookStreamEvent.Loading -> {
                            _notebookUiState.value = _notebookUiState.value.copy(
                                streamState = NotebookStreamUiState.Loading,
                            )
                        }
                        is NotebookStreamEvent.Streaming -> {
                            _notebookUiState.value = _notebookUiState.value.copy(
                                streamState = NotebookStreamUiState.Streaming(event.text),
                            )
                        }
                        is NotebookStreamEvent.Success -> {
                            _notebookUiState.value = _notebookUiState.value.copy(
                                streamState = NotebookStreamUiState.Completed(event.text),
                            )
                            triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.CHAT_REPLY)
                        }
                        is NotebookStreamEvent.Error -> {
                            _notebookUiState.value = _notebookUiState.value.copy(
                                streamState = NotebookStreamUiState.Error(event.message),
                            )
                            triggerTaskCompletionReaction(success = false, kind = TaskCompletionKind.CHAT_REPLY)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _notebookUiState.value = _notebookUiState.value.copy(
                    streamState = NotebookStreamUiState.Error(e.localizedMessage ?: "Gemini Notebook query failed."),
                )
                triggerTaskCompletionReaction(success = false, kind = TaskCompletionKind.CHAT_REPLY)
            }
        }
    }

    fun clearNotebookStreamState() {
        notebookAskJob?.cancel()
        notebookAskJob = null
        _notebookUiState.value = _notebookUiState.value.copy(
            streamState = NotebookStreamUiState.Idle,
        )
    }

    fun generateNotebookStudio(notebookId: String, mode: NotebookStudioMode) {
        if (_notebookUiState.value.generatingStudioMode != null) return
        viewModelScope.launch {
            _notebookUiState.value = _notebookUiState.value.copy(generatingStudioMode = mode)
            brain.tryPerceive(
                RawStimulus(
                    type = StimulusType.COGNITIVE,
                    magnitude = 0.65,
                    source = "gemini_notebook_studio_${mode.wireName}",
                )
            )
            val result = attempt {
                repository.generateNotebookStudioNote(notebookId, mode).getOrThrow()
            }
            _notebookUiState.value = _notebookUiState.value.copy(generatingStudioMode = null)
            result.fold(
                onSuccess = { note ->
                    triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.MEMORY_SAVED)
                    showNotice("${mode.label} Ready", "Saved \"${note.title}\" to notebook notes.")
                },
                onFailure = { err ->
                    triggerTaskCompletionReaction(success = false, kind = TaskCompletionKind.CHAT_REPLY)
                    showNotice(
                        title = "${mode.label} Failed",
                        message = err.localizedMessage ?: "Could not generate ${mode.label}.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun saveManualNotebookNote(notebookId: String, title: String, content: String) {
        if (title.isBlank() && content.isBlank()) return
        viewModelScope.launch {
            val saved = repository.saveNotebookNote(
                notebookId = notebookId,
                kind = "NOTE",
                prompt = "",
                title = title,
                content = content,
            )
            triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.MEMORY_SAVED)
            showNotice("Note Saved", "Saved \"${saved.title}\" inside notebook.")
        }
    }

    fun deleteNotebookNote(noteId: String) {
        viewModelScope.launch {
            repository.deleteNotebookNote(noteId)
        }
    }

    fun saveNotebookNoteToMemory(note: NotebookNoteEntity) {
        viewModelScope.launch {
            repository.saveMemory(
                existingId = null,
                title = note.title,
                body = note.content,
                tags = "notebook, ${note.kind.lowercase()}",
                pinned = false,
                existingCreatedAt = null,
            )
            triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.MEMORY_SAVED)
            showNotice("Saved to Vault", "\"${note.title}\" added to Memories.")
        }
    }

    fun sendNotebookTextToChat(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        onChatDraftChanged(clean)
        selectTab(CompanionTab.CHAT)
    }

    fun attachMediaUriToChat(uri: Uri) {
        viewModelScope.launch {
            if (_pendingAttachments.value.size >= MAX_PENDING_ATTACHMENTS) {
                showNotice(
                    "Attachment Limit",
                    "You can attach up to $MAX_PENDING_ATTACHMENTS files per message.",
                    isError = true,
                )
                return@launch
            }
            repository.prepareMediaFromSafUri(uri).fold(
                onSuccess = { payload ->
                    _pendingAttachments.value = (_pendingAttachments.value + payload).take(MAX_PENDING_ATTACHMENTS)
                    showNotice("Attachment Ready", "${payload.displayName} (${payload.summaryLabel}) ready to send.")
                },
                onFailure = { err ->
                    showNotice("Attachment Failed", err.message ?: "Could not process selected file.", isError = true)
                },
            )
        }
    }

    fun removePendingAttachment(index: Int) {
        val current = _pendingAttachments.value
        if (index in current.indices) {
            _pendingAttachments.value = current.filterIndexed { i, _ -> i != index }
        }
    }

    fun clearPendingAttachments() {
        _pendingAttachments.value = emptyList()
    }

    fun attachDocumentToChat(document: DocumentEntity) {
        viewModelScope.launch {
            if (_pendingAttachments.value.size >= MAX_PENDING_ATTACHMENTS) {
                showNotice(
                    "Attachment Limit",
                    "Chat composer already has $MAX_PENDING_ATTACHMENTS attached files.",
                    isError = true,
                )
                return@launch
            }
            repository.prepareDocumentForChat(document).fold(
                onSuccess = { payload ->
                    _pendingAttachments.value = (_pendingAttachments.value + payload).take(MAX_PENDING_ATTACHMENTS)
                    showNotice("Attachment Ready", "${payload.displayName} (${payload.summaryLabel}) attached to Chat.")
                    selectTab(CompanionTab.CHAT)
                },
                onFailure = { err ->
                    showNotice("Attachment Failed", err.message ?: "Could not prepare document.", isError = true)
                },
            )
        }
    }

    fun saveJournalEntry(original: JournalEntryEntity?, date: String, title: String, body: String,
                         onResult: (String?) -> Unit) {
        viewModelScope.launch {
            attempt {
                repository.saveJournalEntry(original, date, title.ifBlank { "Entry $date" }, body)
            }.fold(
                onSuccess = {
                    triggerTaskCompletionReaction(true, TaskCompletionKind.JOURNAL_SAVED)
                    onResult(null)
                },
                onFailure = { onResult(it.message ?: "Could not save this entry.") },
            )
        }
    }

    fun deleteJournalEntry(date: String) {
        viewModelScope.launch {
            repository.deleteJournalEntry(date)
        }
    }

    fun exportBackupToFolder(treeUri: Uri) {
        if (_isTransferringSaf.value) return
        viewModelScope.launch {
            _isTransferringSaf.value = true
            val result = attempt { repository.exportToSafFolder(treeUri).getOrThrow() }
            _isTransferringSaf.value = false
            result.fold(
                onSuccess = { summary ->
                    _lastSafSummary.value = summary
                    val partial = summary.failedMirrors > 0 || summary.failedDocuments > 0
                    triggerTaskCompletionReaction(!partial, TaskCompletionKind.BACKUP_TRANSFERRED)
                    _notice.value = BannerNotice(
                        title = if (partial) "Export incomplete" else "Export complete",
                        message = "Saved ${summary.fileName}. " + if (partial) {
                            buildString {
                                if (summary.failedMirrors > 0) {
                                    append("${summary.failedMirrors} external mirror files could not be written. ")
                                }
                                if (summary.failedDocuments > 0) {
                                    append("${summary.failedDocuments} documents had no readable file data and were exported without their contents. ")
                                }
                            }.trim()
                        } else "${summary.bundleMemories} memories, ${summary.bundleJournals} journal days, and ${summary.bundleDocuments} documents.",
                        isError = partial,
                    )
                },
                onFailure = { err ->
                    triggerTaskCompletionReaction(success = false, kind = TaskCompletionKind.BACKUP_TRANSFERRED)
                    _notice.value = BannerNotice(
                        title = "Export Failed",
                        message = err.message ?: "Could not write backup file.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun exportArchiveToPdf(targetUri: Uri, options: PdfExportOptions) {
        if (_isTransferringSaf.value) return
        viewModelScope.launch {
            _isTransferringSaf.value = true
            val result = attempt { repository.exportArchiveToPdf(targetUri, options).getOrThrow() }
            _isTransferringSaf.value = false
            result.fold(
                onSuccess = { summary ->
                    triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.BACKUP_TRANSFERRED)
                    val parts = buildList {
                        if (options.includeJournals) add("${summary.exportedJournals} journal day(s)")
                        if (options.includeMemories) add("${summary.exportedMemories} memories")
                    }.joinToString(" & ")
                    _notice.value = BannerNotice(
                        title = "PDF Exported",
                        message = "Saved ${summary.fileName} (${summary.pageCount} page${if (summary.pageCount == 1) "" else "s"}: $parts).",
                    )
                },
                onFailure = { err ->
                    triggerTaskCompletionReaction(success = false, kind = TaskCompletionKind.BACKUP_TRANSFERRED)
                    _notice.value = BannerNotice(
                        title = "PDF Export Failed",
                        message = err.message ?: "Could not write PDF archive.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun importBackupFromDocument(documentUri: Uri) {
        if (_isTransferringSaf.value) return
        viewModelScope.launch {
            _isTransferringSaf.value = true
            attempt { repository.previewImport(documentUri) }
                .onSuccess { _restorePreview.value = it }
                .onFailure { showNotice("Import failed", it.message ?: "Invalid backup.", true) }
            _isTransferringSaf.value = false
        }
    }

    fun dismissRestore() { _restorePreview.value = null }

    fun confirmRestore() {
        val preview = _restorePreview.value ?: return
        dismissRestore()
        viewModelScope.launch {
            _isTransferringSaf.value = true
            val result = attempt { repository.restore(preview) }
            _isTransferringSaf.value = false
            result.fold(
                onSuccess = { summary ->
                    _lastSafSummary.value = summary
                    val partial = summary.failedDocuments > 0
                    triggerTaskCompletionReaction(!partial, TaskCompletionKind.BACKUP_TRANSFERRED)
                    _notice.value = BannerNotice(
                        title = if (partial) "Import incomplete" else "Import Complete",
                        message = "Restored ${summary.fileName} — Memories: ${summary.memoriesBefore} → ${summary.memoriesAfter}, Journal days: ${summary.journalsBefore} → ${summary.journalsAfter}, Documents: ${summary.documentsBefore} → ${summary.documentsAfter}." +
                            if (partial) {
                                " ${summary.failedDocuments} document(s) could not be restored because their file data could not be written; existing local copies were kept."
                            } else {
                                ""
                            },
                        isError = partial,
                    )
                },
                onFailure = { err ->
                    triggerTaskCompletionReaction(success = false, kind = TaskCompletionKind.BACKUP_TRANSFERRED)
                    _notice.value = BannerNotice(
                        title = "Import Failed",
                        message = err.message ?: "Could not import backup file.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun saveSettings(updated: AppSettings) {
        viewModelScope.launch {
            val result = repository.saveSettings(updated)
            result.fold(
                onSuccess = {
                    // Clear transient sensor readings when their corresponding switch is turned OFF
                    val current = _sensorState.value
                    _sensorState.value = current.copy(
                        lastStatus = if (updated.sensorStatusEnabled) current.lastStatus else null,
                        lastCoarseLocation = if (updated.sensorLocationEnabled) current.lastCoarseLocation else null,
                        pendingLocation = current.pendingLocation.takeIf { updated.sensorLocationEnabled },
                        pendingCameraSnapshot = if (updated.sensorCameraEnabled) current.pendingCameraSnapshot else null,
                    )
                    triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.SETTINGS_SAVED)
                    _notice.value = BannerNotice(
                        title = "Settings Saved",
                        message = "Preferences and secrets encrypted in Android Keystore.",
                    )
                },
                onFailure = { err ->
                    triggerTaskCompletionReaction(success = false, kind = TaskCompletionKind.SETTINGS_SAVED)
                    _notice.value = BannerNotice(
                        title = "Invalid Configuration",
                        message = err.message ?: "Settings could not be saved.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun updateSensorToggle(transform: (AppSettings) -> AppSettings) {
        val next = transform(settings.value)
        viewModelScope.launch {
            val result = repository.saveSettings(next)
            result.fold(
                onSuccess = {
                    val current = _sensorState.value
                    _sensorState.value = current.copy(
                        lastStatus = if (next.sensorStatusEnabled) current.lastStatus else null,
                        lastCoarseLocation = if (next.sensorLocationEnabled) current.lastCoarseLocation else null,
                        pendingLocation = current.pendingLocation.takeIf { next.sensorLocationEnabled },
                        pendingCameraSnapshot = if (next.sensorCameraEnabled) current.pendingCameraSnapshot else null,
                    )
                },
                onFailure = { err ->
                    triggerTaskCompletionReaction(success = false, kind = TaskCompletionKind.SETTINGS_SAVED)
                    _notice.value = BannerNotice(
                        title = "Sensor Setting Not Saved",
                        message = err.message ?: "Sensor setting could not be saved.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun clearStoredSecrets() {
        viewModelScope.launch {
            if (DiscordBridgeStateHolder.state.value.isActive) {
                DiscordBridgeService.stop(getApplication())
            }
            repository.clearStoredSecrets()
            _notice.value = BannerNotice(
                title = "Secrets Cleared",
                message = "All stored API keys (LLM, Perplexity, Supermemory), PATs, Bearer tokens, and Discord Bot Token were erased from Android Keystore.",
            )
        }
    }

    fun startDiscordBridge(updated: AppSettings) {
        viewModelScope.launch {
            if (!updated.discordEnabled) {
                _notice.value = BannerNotice(
                    title = "Discord Bridge Disabled",
                    message = "Turn ON the Discord Bridge switch first.",
                    isError = true,
                )
                return@launch
            }
            if (!updated.isLlmReady) {
                _notice.value = BannerNotice(
                    title = "LLM Not Configured",
                    message = "Configure your LLM endpoint, Model ID, and API Key before starting the Discord Bridge.",
                    isError = true,
                )
                return@launch
            }
            if (updated.discordBotToken.isBlank() || updated.discordOwnerUserId.isBlank()) {
                _notice.value = BannerNotice(
                    title = "Discord Config Incomplete",
                    message = "Enter a Discord Bot Token and Allowed Owner User ID first.",
                    isError = true,
                )
                return@launch
            }
            val saved = repository.saveSettings(updated)
            saved.fold(
                onSuccess = {
                    DiscordBridgeService.start(getApplication())
                    triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.DISCORD_EVENT)
                    _notice.value = BannerNotice(
                        title = "Discord Bridge Starting",
                        message = "Foreground service started. Tap Stop in Settings or the notification at any time.",
                    )
                },
                onFailure = { err ->
                    triggerTaskCompletionReaction(success = false, kind = TaskCompletionKind.DISCORD_EVENT)
                    _notice.value = BannerNotice(
                        title = "Invalid Discord Settings",
                        message = err.message ?: "Discord settings could not be saved.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun stopDiscordBridge() {
        DiscordBridgeService.stop(getApplication())
        _notice.value = BannerNotice(
            title = "Discord Bridge Stopped",
            message = "Disconnected from Discord Gateway and stopped foreground service.",
        )
    }

    fun setAlwaysOnBackground(enabled: Boolean) {
        viewModelScope.launch {
            val next = settings.value.copy(alwaysOnBackgroundEnabled = enabled)
            val saved = repository.saveSettings(next)
            saved.fold(
                onSuccess = {
                    val app = getApplication<Application>()
                    if (enabled) {
                        BioBackgroundService.start(app)
                        _notice.value = BannerNotice(
                            title = "Always-On Active",
                            message = "Mamma's background presence is now running. Tap Stop in Settings or the notification at any time.",
                        )
                    } else {
                        BioBackgroundService.stop(app)
                        _notice.value = BannerNotice(
                            title = "Always-On Stopped",
                            message = "Background presence service stopped.",
                        )
                    }
                },
                onFailure = { err ->
                    _notice.value = BannerNotice(
                        title = "Setting Not Saved",
                        message = err.message ?: "Could not update Always-On setting.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun setPushNotifications(enabled: Boolean) {
        viewModelScope.launch {
            val next = settings.value.copy(pushNotificationsEnabled = enabled)
            val saved = repository.saveSettings(next)
            saved.fold(
                onSuccess = {
                    if (enabled) {
                        CompanionNotificationManager.ensureChannels(getApplication())
                    }
                    _notice.value = BannerNotice(
                        title = if (enabled) "Push Notifications Enabled" else "Push Notifications Off",
                        message = if (enabled) {
                            "Mamma can now deliver local push alerts for check-ins and background updates."
                        } else {
                            "Local push alert notifications are muted."
                        },
                    )
                },
                onFailure = { err ->
                    _notice.value = BannerNotice(
                        title = "Setting Not Saved",
                        message = err.message ?: "Could not update notification setting.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun toggleBioSleep() {
        if (BioRuntimeStateHolder.status.value.isRunning) {
            BioBackgroundService.toggleSleep(getApplication())
        } else {
            if (brain.brainState == BrainState.SLEEPING) {
                brain.forceWake()
            } else {
                brain.forceSleep()
            }
        }
    }

    fun triggerBioPulse() {
        if (BioRuntimeStateHolder.status.value.isRunning) {
            BioBackgroundService.pulseCheckIn(getApplication())
        } else {
            viewModelScope.launch {
                brain.perceive(
                    RawStimulus(
                        type = StimulusType.COGNITIVE,
                        magnitude = 0.65,
                        source = "user_pulse",
                    )
                )
            }
        }
    }

    fun sendTestPushNotification() {
        val posted = CompanionNotificationManager.sendTestNotification(getApplication())
        _notice.value = if (posted) {
            BannerNotice(
                title = "Test Notification Sent",
                message = "Check your Android notification shade to confirm delivery.",
            )
        } else {
            BannerNotice(
                title = "Permission Required",
                message = "Allow notifications in Android settings to receive push alerts.",
                isError = true,
            )
        }
    }

    fun updateAvatar(avatar: AvatarState) {
        viewModelScope.launch {
            repository.updateAvatar(avatar)
            triggerAvatarReaction(AvatarReactionType.CELEBRATE_TASK, "Style Saved!")
            _notice.value = BannerNotice(
                title = "Avatar Updated",
                message = if (avatar.aiControlEnabled) {
                    "${avatar.form.label} (${avatar.mood.label}) saved — AI control is ON."
                } else {
                    "${avatar.form.label} (${avatar.mood.label}) locked manually."
                },
            )
        }
    }

    fun askAiToCustomizeAvatar() {
        val current = settings.value
        if (!current.isLlmReady || _isSendingChat.value) return
        viewModelScope.launch {
            if (!current.avatar.aiControlEnabled) {
                repository.updateAvatar(current.avatar.copy(aiControlEnabled = true))
            }
            _selectedTab.value = CompanionTab.CHAT
            submitMessage(
                "Customize your ADHD avatar right now: pick a human body style, hair style, hair color, eye color, attire, color palette, and default mood expression that fits our vibe, and apply it with an [[avatar: ...]] tag.",
                fromComposer = false,
            )
        }
    }

    fun attachDeviceStatus() {
        triggerDeviceStatus { summary ->
            val text = _draft.value
            onChatDraftChanged(if (text.isBlank()) summary else "$text\n$summary")
        }
    }

    fun triggerDeviceStatus(onResultText: ((String) -> Unit)? = null) {
        if (_sensorState.value.busySensor != null) return
        viewModelScope.launch {
            _sensorState.value = _sensorState.value.copy(busySensor = "status")
            val result = repository.readDeviceStatus()
            _sensorState.value = _sensorState.value.copy(busySensor = null)
            result.fold(
                onSuccess = { snap ->
                    _sensorState.value = _sensorState.value.copy(lastStatus = snap)
                    onResultText?.invoke(snap.toDisplaySummary())
                    triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.SENSOR_COMPLETED)
                },
                onFailure = { err ->
                    triggerTaskCompletionReaction(success = false, kind = TaskCompletionKind.SENSOR_COMPLETED)
                    _notice.value = BannerNotice(
                        title = "Device Status",
                        message = err.message ?: "Unable to read device status.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun discardLocation() { _sensorState.value = _sensorState.value.copy(pendingLocation = null) }

    fun triggerCoarseLocation(attach: Boolean = false) {
        if (_sensorState.value.busySensor != null) return
        viewModelScope.launch {
            _sensorState.value = _sensorState.value.copy(busySensor = "location")
            val result = repository.readCoarseLocation()
            _sensorState.value = _sensorState.value.copy(busySensor = null)
            result.fold(
                onSuccess = { snap ->
                    if (!settings.value.sensorLocationEnabled) return@launch
                    _sensorState.value = _sensorState.value.copy(
                        lastCoarseLocation = snap,
                        pendingLocation = if (attach) snap else _sensorState.value.pendingLocation,
                    )
                    triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.SENSOR_COMPLETED)
                },
                onFailure = { err ->
                    triggerTaskCompletionReaction(success = false, kind = TaskCompletionKind.SENSOR_COMPLETED)
                    _notice.value = BannerNotice(
                        title = "Coarse Location",
                        message = err.message ?: "Unable to obtain coarse location fix.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun testPiperConnection(endpointUrl: String) {
        if (_isTestingPiper.value) return
        viewModelScope.launch {
            _isTestingPiper.value = true
            _piperStatus.value = "Checking Piper TTS server..."
            val health = repository.checkPiperHealth(endpointUrl)
            health.fold(
                onSuccess = { status ->
                    val voices = repository.listPiperVoices(endpointUrl).getOrDefault(emptyList())
                    _piperVoices.value = voices
                    val activeLabel = status.activeVoice.ifBlank { "default" }
                    _piperStatus.value =
                        "Connected (${status.engine}) · ${status.installedVoices} voice(s) · active: $activeLabel"
                },
                onFailure = { err ->
                    _piperVoices.value = emptyList()
                    _piperStatus.value = err.message ?: "Could not reach Piper TTS server."
                },
            )
            _isTestingPiper.value = false
        }
    }

    fun triggerSpeak(text: String) {
        if (_sensorState.value.busySensor != null) return
        viewModelScope.launch {
            _sensorState.value = _sensorState.value.copy(busySensor = "speech")
            val result = repository.speakText(text)
            _sensorState.value = _sensorState.value.copy(busySensor = null)
            result.fold(
                onSuccess = {
                    triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.SENSOR_COMPLETED)
                    _notice.value = BannerNotice(
                        title = "Speech Complete",
                        message = "Text-to-Speech finished and released engine.",
                    )
                },
                onFailure = { err ->
                    triggerTaskCompletionReaction(success = false, kind = TaskCompletionKind.SENSOR_COMPLETED)
                    _notice.value = BannerNotice(
                        title = "Speech (TTS)",
                        message = err.message ?: "Text-to-Speech failed.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun triggerCameraSnapshot(
        lifecycleOwner: LifecycleOwner,
        useFrontCamera: Boolean = false,
    ) {
        if (_sensorState.value.busySensor != null) return
        viewModelScope.launch {
            _sensorState.value = _sensorState.value.copy(busySensor = "camera")
            val result = repository.captureCameraSnapshot(
                lifecycleOwner = lifecycleOwner,
                useFrontCamera = useFrontCamera,
            )
            _sensorState.value = _sensorState.value.copy(busySensor = null)
            result.fold(
                onSuccess = { snap ->
                    if (!settings.value.sensorCameraEnabled) return@launch
                    _sensorState.value = _sensorState.value.copy(pendingCameraSnapshot = snap)
                    triggerTaskCompletionReaction(success = true, kind = TaskCompletionKind.SENSOR_COMPLETED)
                    _notice.value = BannerNotice(
                        title = "Snapshot Ready (In Memory)",
                        message = "${snap.lensLabel}: ${snap.width}x${snap.height} px kept in RAM only.",
                    )
                },
                onFailure = { err ->
                    triggerTaskCompletionReaction(success = false, kind = TaskCompletionKind.SENSOR_COMPLETED)
                    _notice.value = BannerNotice(
                        title = "Camera Snapshot",
                        message = err.message ?: "Camera snapshot failed.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun discardCameraSnapshot() {
        _sensorState.value = _sensorState.value.copy(pendingCameraSnapshot = null)
    }

    companion object {
        const val MAX_PENDING_ATTACHMENTS = 4
    }
}
