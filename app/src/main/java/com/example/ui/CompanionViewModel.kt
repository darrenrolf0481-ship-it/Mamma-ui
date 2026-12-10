package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.example.data.CompanionRepository
import com.example.data.backup.SafBackupManager
import com.example.data.backup.SafTransferSummary
import com.example.data.local.AppDatabase
import com.example.data.local.ChatMessageEntity
import com.example.data.local.DiagnosticLogEntity
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity
import com.example.avatar.AvatarState
import com.example.discord.DiscordBridgeService
import com.example.discord.DiscordBridgeStateHolder
import com.example.discord.DiscordConnectionState
import com.example.security.AppSettings
import com.example.security.EncryptedSettingsManager
import com.example.sensors.CameraSnapshotResult
import com.example.sensors.CoarseLocationSnapshot
import com.example.sensors.DeviceStatusSnapshot
import com.example.sensors.PhoneSensorsManager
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
    val pendingCameraSnapshot: CameraSnapshotResult? = null,
)

class CompanionViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = CompanionRepository(
        database = AppDatabase.getInstance(application),
        settingsManager = EncryptedSettingsManager.create(application),
        safBackupManager = SafBackupManager(application),
        sensorsManager = PhoneSensorsManager(application),
    )

    private val _selectedTab = MutableStateFlow(CompanionTab.CHAT)
    val selectedTab: StateFlow<CompanionTab> = _selectedTab.asStateFlow()

    val settings: StateFlow<AppSettings> = repository.settings

    val chatMessages: StateFlow<List<ChatMessageEntity>> = repository.chatMessages
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val memories: StateFlow<List<MemoryEntity>> = repository.memories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val journalEntries: StateFlow<List<JournalEntryEntity>> = repository.journalEntries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val diagnosticLogs: StateFlow<List<DiagnosticLogEntity>> = repository.diagnosticLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val vaultCounts: StateFlow<VaultCounts> = combine(
        repository.totalMemoryCount,
        repository.pinnedMemoryCount,
        repository.totalJournalCount,
    ) { totalM, pinnedM, totalJ ->
        VaultCounts(
            totalMemories = totalM,
            pinnedMemories = pinnedM,
            totalJournals = totalJ,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VaultCounts())

    private val _isSendingChat = MutableStateFlow(false)
    val isSendingChat: StateFlow<Boolean> = _isSendingChat.asStateFlow()

    private val _isTransferringSaf = MutableStateFlow(false)
    val isTransferringSaf: StateFlow<Boolean> = _isTransferringSaf.asStateFlow()

    private val _sensorState = MutableStateFlow(SensorRuntimeState())
    val sensorState: StateFlow<SensorRuntimeState> = _sensorState.asStateFlow()

    val discordConnectionState: StateFlow<DiscordConnectionState> = DiscordBridgeStateHolder.state

    private val _notice = MutableStateFlow<BannerNotice?>(null)
    val notice: StateFlow<BannerNotice?> = _notice.asStateFlow()

    private val _lastSafSummary = MutableStateFlow<SafTransferSummary?>(null)
    val lastSafSummary: StateFlow<SafTransferSummary?> = _lastSafSummary.asStateFlow()

    fun selectTab(tab: CompanionTab) {
        _selectedTab.value = tab
    }

    fun dismissNotice() {
        _notice.value = null
    }

    fun showNotice(title: String, message: String, isError: Boolean = false) {
        _notice.value = BannerNotice(title = title, message = message, isError = isError)
    }

    fun sendChatMessage(text: String) {
        val attachedSnapshot = _sensorState.value.pendingCameraSnapshot
        if (_isSendingChat.value || (text.isBlank() && attachedSnapshot == null)) return
        viewModelScope.launch {
            _isSendingChat.value = true
            val result = repository.sendUserMessage(
                userText = text,
                attachedCameraJpeg = attachedSnapshot?.jpegBytes,
            )
            // Always release transient in-memory snapshot after Send attempt
            if (attachedSnapshot != null) {
                _sensorState.value = _sensorState.value.copy(pendingCameraSnapshot = null)
            }
            _isSendingChat.value = false
            result.onFailure { err ->
                _notice.value = BannerNotice(
                    title = "Chat Request",
                    message = err.message ?: "Unable to complete request.",
                    isError = true,
                )
            }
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
        }
    }

    fun togglePin(memory: MemoryEntity) {
        viewModelScope.launch {
            repository.toggleMemoryPin(memory)
        }
    }

    fun deleteMemory(id: String) {
        viewModelScope.launch {
            repository.deleteMemory(id)
        }
    }

    fun saveJournalEntry(date: String, title: String, body: String) {
        if (date.isBlank() || (title.isBlank() && body.isBlank())) return
        viewModelScope.launch {
            repository.saveJournalEntry(
                date = date,
                title = title.ifBlank { "Entry $date" },
                body = body,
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
            val result = repository.exportToSafFolder(treeUri)
            _isTransferringSaf.value = false
            result.fold(
                onSuccess = { summary ->
                    _lastSafSummary.value = summary
                    _notice.value = BannerNotice(
                        title = "Export Complete",
                        message = "Saved ${summary.fileName} — Memories: ${summary.bundleMemories} (before: ${summary.memoriesBefore}, after: ${summary.memoriesAfter}), Journal days: ${summary.bundleJournals}.",
                    )
                },
                onFailure = { err ->
                    _notice.value = BannerNotice(
                        title = "Export Failed",
                        message = err.message ?: "Could not write backup file.",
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
            val result = repository.importFromSafDocument(documentUri)
            _isTransferringSaf.value = false
            result.fold(
                onSuccess = { summary ->
                    _lastSafSummary.value = summary
                    _notice.value = BannerNotice(
                        title = "Import Complete",
                        message = "Restored ${summary.fileName} — Memories: ${summary.memoriesBefore} → ${summary.memoriesAfter} (${summary.bundleMemories} in bundle), Journal days: ${summary.journalsBefore} → ${summary.journalsAfter} (${summary.bundleJournals} in bundle).",
                    )
                },
                onFailure = { err ->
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
                        pendingCameraSnapshot = if (updated.sensorCameraEnabled) current.pendingCameraSnapshot else null,
                    )
                    _notice.value = BannerNotice(
                        title = "Settings Saved",
                        message = "Preferences and secrets encrypted in Android Keystore.",
                    )
                },
                onFailure = { err ->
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
            repository.saveSettings(next)
            val current = _sensorState.value
            _sensorState.value = current.copy(
                lastStatus = if (next.sensorStatusEnabled) current.lastStatus else null,
                lastCoarseLocation = if (next.sensorLocationEnabled) current.lastCoarseLocation else null,
                pendingCameraSnapshot = if (next.sensorCameraEnabled) current.pendingCameraSnapshot else null,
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
                message = "All stored API keys, PATs, Bearer tokens, and Discord Bot Token were erased from Android Keystore.",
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
                    _notice.value = BannerNotice(
                        title = "Discord Bridge Starting",
                        message = "Foreground service started. Tap Stop in Settings or the notification at any time.",
                    )
                },
                onFailure = { err ->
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

    fun updateAvatar(avatar: AvatarState) {
        viewModelScope.launch {
            repository.updateAvatar(avatar)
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
                },
                onFailure = { err ->
                    _notice.value = BannerNotice(
                        title = "Device Status",
                        message = err.message ?: "Unable to read device status.",
                        isError = true,
                    )
                },
            )
        }
    }

    fun triggerCoarseLocation(onResultText: ((String) -> Unit)? = null) {
        if (_sensorState.value.busySensor != null) return
        viewModelScope.launch {
            _sensorState.value = _sensorState.value.copy(busySensor = "location")
            val result = repository.readCoarseLocation()
            _sensorState.value = _sensorState.value.copy(busySensor = null)
            result.fold(
                onSuccess = { snap ->
                    _sensorState.value = _sensorState.value.copy(lastCoarseLocation = snap)
                    onResultText?.invoke(snap.toDisplaySummary())
                },
                onFailure = { err ->
                    _notice.value = BannerNotice(
                        title = "Coarse Location",
                        message = err.message ?: "Unable to obtain coarse location fix.",
                        isError = true,
                    )
                },
            )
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
                    _notice.value = BannerNotice(
                        title = "Speech Complete",
                        message = "Text-to-Speech finished and released engine.",
                    )
                },
                onFailure = { err ->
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
                    _sensorState.value = _sensorState.value.copy(pendingCameraSnapshot = snap)
                    _notice.value = BannerNotice(
                        title = "Snapshot Ready (In Memory)",
                        message = "${snap.lensLabel}: ${snap.width}x${snap.height} px kept in RAM only.",
                    )
                },
                onFailure = { err ->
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
}
