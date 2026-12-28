package com.example.discord

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.data.CompanionRepository
import com.example.data.DocumentStorageManager
import com.example.data.backup.SafBackupManager
import com.example.data.local.AppDatabase
import com.example.data.local.MemoryEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import com.example.data.network.LlmAttachment
import com.example.data.network.OpenAiChatMessage
import com.example.security.DiagnosticAction
import com.example.security.EncryptedSettingsManager
import com.example.sensors.PhoneSensorsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Optional, OFF-by-default foreground `dataSync` service hosting the Discord Bot Gateway WebSocket.
 * - `android:exported="false"` and never auto-starts at boot.
 * - Shows a persistent visible notification with a one-tap Stop action.
 * - Enforces [DiscordBridgePolicy] (allowlist, DM/channel scope, 6-turn circuit breaker, sanitizer).
 * - Routes accepted messages through [CompanionRepository] (Room memories/journal + enabled tools).
 * - Records only closed [DiagnosticAction] codes (`discord_connect`, `discord_disconnect`, `discord_reply`).
 */
class DiscordBridgeService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val messageMutex = Mutex()
    private val channelHistory = LinkedHashMap<String, ArrayDeque<OpenAiChatMessage>>()
    // Serializes connect/disconnect transitions. The settings collector and onStartCommand
    // both drive the lifecycle; without this they can overlap and swap client/policy/token
    // mid-teardown. A monotonically increasing generation lets superseded requests no-op.
    private val lifecycleMutex = Mutex()
    @Volatile private var lifecycleGeneration = 0L

    private lateinit var settingsManager: EncryptedSettingsManager
    private lateinit var database: AppDatabase
    private lateinit var repository: CompanionRepository
    @Volatile private var policy: DiscordBridgePolicy? = null
    @Volatile private var gatewayClient: DiscordGatewayClient? = null
    @Volatile private var sessionToken = ""
    private var hasRecordedDisconnect = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        settingsManager = EncryptedSettingsManager.create(applicationContext)
        database = AppDatabase.getInstance(applicationContext)
        repository = CompanionRepository(
            database = database,
            settingsManager = settingsManager,
            safBackupManager = SafBackupManager(applicationContext),
            sensorsManager = PhoneSensorsManager(applicationContext),
            documentStorageManager = DocumentStorageManager(applicationContext),
            appContext = applicationContext,
        )
        serviceScope.launch(Dispatchers.Main.immediate) {
            settingsManager.settings.collect { current ->
                if (gatewayClient != null) {
                    if (!current.discordEnabled || current.discordBotToken.isBlank() ||
                        current.discordOwnerUserId.isBlank()) {
                        stopBridgeAndSelf(DiscordConnectionState.STOPPED)
                    } else if (current.discordBotToken != sessionToken) {
                        startBridgeConnection()
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopBridgeAndSelf(finalState = DiscordConnectionState.STOPPED)
                return START_NOT_STICKY
            }

            ACTION_START, null -> {
                startForegroundWithStatus(DiscordConnectionState.CONNECTING)
                startBridgeConnection()
                return START_NOT_STICKY
            }

            else -> return START_NOT_STICKY
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopBridgeAndSelf(finalState = DiscordConnectionState.DISCONNECTED)
    }

    override fun onDestroy() {
        lifecycleGeneration++
        serviceScope.cancel()
        disconnectResources(finalState = DiscordConnectionState.STOPPED)
        super.onDestroy()
    }

    private fun startBridgeConnection() {
        val generation = ++lifecycleGeneration
        serviceScope.launch {
            lifecycleMutex.withLock {
                if (generation == lifecycleGeneration) {
                    startBridgeConnectionLocked()
                }
            }
        }
    }

    private fun startBridgeConnectionLocked() {
        hasRecordedDisconnect = false
        val currentSettings = settingsManager.current()
        if (!currentSettings.discordEnabled ||
            currentSettings.discordBotToken.isBlank() ||
            currentSettings.discordOwnerUserId.isBlank()
        ) {
            serviceScope.launch {
                withContext(NonCancellable) {
                    repository.recordDiagnostic(DiagnosticAction.DISCORD_CONNECT, ok = false)
                }
            }
            stopBridgeAndSelfLocked(finalState = DiscordConnectionState.DISCONNECTED)
            return
        }

        // Disconnect any previous socket before starting a fresh session
        gatewayClient?.disconnect(DiscordConnectionState.DISCONNECTED)

        sessionToken = currentSettings.discordBotToken
        val bridgePolicy = DiscordBridgePolicy(
            initialConfig = DiscordBridgeConfig.fromSettings(currentSettings),
        )
        policy = bridgePolicy

        val client = DiscordGatewayClient(
            scope = serviceScope,
            onStateChanged = { newState ->
                DiscordBridgeStateHolder.update(newState)
                if (newState.isActive) {
                    updateNotification(newState)
                }
            },
            onReady = { selfBotId ->
                bridgePolicy.updateSelfBotId(selfBotId)
            },
            onMessageCreate = { incoming ->
                handleIncomingMessage(incoming, bridgePolicy)
            },
            onConnectAttemptResult = { ok ->
                serviceScope.launch {
                    withContext(NonCancellable) {
                        repository.recordDiagnostic(DiagnosticAction.DISCORD_CONNECT, ok = ok)
                    }
                }
            },
        )
        gatewayClient = client
        DiscordBridgeStateHolder.update(DiscordConnectionState.CONNECTING)
        client.connect(currentSettings.discordBotToken)
    }

    private fun handleIncomingMessage(incoming: DiscordIncomingMessage, activePolicy: DiscordBridgePolicy) {
        serviceScope.launch {
            messageMutex.withLock {
                val activeSettings = settingsManager.current()
                if (!activeSettings.discordEnabled) return@withLock

                if (activePolicy !== policy || activeSettings.discordBotToken != sessionToken) return@withLock
                val config = DiscordBridgeConfig.fromSettings(activeSettings)
                activePolicy.refreshAccess(config)
                val decision = activePolicy.evaluateIncoming(incoming)
                if (decision is DiscordGateDecision.ObserveOnly) {
                    val observeTag = when {
                        decision.isOwner -> "[Discord • Owner]"
                        decision.isFamilyBot -> "[Discord • Family]"
                        else -> "[Discord • Guest]"
                    }
                    val observedText = incoming.content.trim().ifEmpty {
                        if (incoming.attachments.isNotEmpty()) "[Attachment(s)]" else ""
                    }
                    if (observedText.isNotEmpty()) {
                        appendSingleChannelMessage(
                            channelId = incoming.channelId,
                            role = "user",
                            content = "$observeTag $observedText".take(MAX_HISTORY_MSG_CHARS),
                        )
                        persistObservedMessage(
                            incoming = incoming,
                            roleTag = observeTag,
                            text = observedText,
                        )
                    }
                    return@withLock
                }
                if (decision !is DiscordGateDecision.Allow) {
                    return@withLock
                }

                val client = gatewayClient ?: return@withLock
                val (promptText, mediaAttachments) = prepareIncomingForLlm(client, incoming)
                if (promptText.isBlank() && mediaAttachments.isEmpty()) return@withLock

                val speakerTag = when {
                    decision.isOwner -> "[Discord • Owner]"
                    decision.isFamilyBot -> "[Discord • Family]"
                    else -> "[Discord • Guest]"
                }
                if (!incoming.isDm && promptText.isNotBlank()) {
                    persistObservedMessage(
                        incoming = incoming,
                        roleTag = speakerTag,
                        text = incoming.content.trim().ifEmpty { "[Attachment(s)]" },
                    )
                }
                val attributedPrompt = "$speakerTag $promptText"
                val priorHistory = snapshotChannelHistory(incoming.channelId)

                val replyResult = repository.generateReplyForDiscordBridge(
                    incomingText = attributedPrompt,
                    attachments = mediaAttachments,
                    historyMessages = priorHistory,
                    isOwnerPrivate = decision.isOwner && incoming.isDm,
                )
                val rawReply = if (replyResult.isSuccess) {
                    replyResult.getOrThrow()
                } else {
                    runCatching {
                        com.example.bio.MammaBrainHost.getOrCreate(applicationContext).recordBridgeNoise("discord")
                    }
                    repository.recordDiagnostic(DiagnosticAction.DISCORD_REPLY, ok = false)
                    val reason = replyResult.exceptionOrNull()?.message ?: "request failed."
                    when {
                        incoming.attachments.isNotEmpty() ->
                            "I couldn't process that attachment right now: $reason"
                        decision.isOwner ->
                            "I hit a brief upstream hiccup reaching the model ($reason). My state is intact — send that again when ready."
                        else -> return@withLock
                    }
                }

                val chunks = DiscordBridgePolicy.sanitizeAndChunk(rawReply)
                if (chunks.isEmpty()) {
                    // Empty after stripping reasoning blocks — post nothing
                    return@withLock
                }

                var allSent = true
                for (chunk in chunks) {
                    val latest = settingsManager.current()
                    if (policy !== activePolicy || !latest.discordEnabled ||
                        latest.discordBotToken != activeSettings.discordBotToken ||
                        DiscordBridgeConfig.fromSettings(latest) != config) return@withLock
                    val postResult = client.postMessage(
                        channelId = incoming.channelId,
                        botToken = activeSettings.discordBotToken,
                        content = chunk,
                    )
                    if (postResult.isFailure) {
                        allSent = false
                        break
                    }
                }

                if (allSent) {
                    if (replyResult.isSuccess) {
                        appendChannelHistory(
                            channelId = incoming.channelId,
                            userSummary = attributedPrompt.take(MAX_HISTORY_MSG_CHARS),
                            assistantReply = chunks.joinToString("\n").take(MAX_HISTORY_MSG_CHARS),
                        )
                    }
                    activePolicy.recordBotReplySent(
                        triggeredByOwner = decision.isOwner,
                        triggeredByHuman = !decision.isFamilyBot,
                    )
                }
                repository.recordDiagnostic(DiagnosticAction.DISCORD_REPLY, ok = allSent)
            }
        }
    }

    private fun snapshotChannelHistory(channelId: String): List<OpenAiChatMessage> {
        synchronized(channelHistory) {
            return channelHistory[channelId]?.toList() ?: emptyList()
        }
    }

    /**
     * Bridge-infra write-back: persists observed guild-channel messages into ONE rolling
     * daily Memory Vault entry per channel (Mama's own Room DB only, never Seven's).
     * Deduplicated by Discord message ID and bounded in length.
     */
    private suspend fun persistObservedMessage(
        incoming: DiscordIncomingMessage,
        roleTag: String,
        text: String,
    ) {
        val cleanChannelId = incoming.channelId.trim()
        val cleanText = text.trim()
        if (cleanChannelId.isEmpty() || cleanText.isEmpty()) return
        val now = System.currentTimeMillis()
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(now))
        val timeStr = SimpleDateFormat("HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(now))
        val entryId = "discord-obs-$cleanChannelId-$dateStr"
        val cleanMsgId = incoming.messageId.trim()
        val replySuffix = incoming.repliedToAuthorId?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { " [reply:$it]" }
            .orEmpty()
        val idTag = if (cleanMsgId.isNotEmpty()) " [id:$cleanMsgId]" else ""
        val sanitizedText = cleanText.replace(Regex("[\\r\\n]+"), " ").take(MAX_OBSERVER_LINE_CHARS)
        val line = "- [$timeStr UTC]$idTag $roleTag$replySuffix: $sanitizedText"

        runCatching {
            val memoryDao = database.memoryDao()
            val existing = memoryDao.findById(entryId)
            if (existing != null && cleanMsgId.isNotEmpty() && existing.body.contains("[id:$cleanMsgId]")) {
                return@runCatching
            }
            val updatedBody = if (existing == null || existing.body.isBlank()) {
                line
            } else {
                val combined = "${existing.body}\n$line"
                if (combined.length > MAX_OBSERVER_MEMORY_CHARS) {
                    val prefix = "...(older lines trimmed)\n"
                    val tail = combined.takeLast(MAX_OBSERVER_MEMORY_CHARS - prefix.length)
                    val firstNewline = tail.indexOf('\n')
                    prefix + if (firstNewline >= 0) tail.substring(firstNewline + 1) else tail
                } else {
                    combined
                }
            }
            memoryDao.upsert(
                MemoryEntity(
                    id = entryId,
                    title = "[SAGE-MAMA:SPIRITUAL-SOCIETY] Discord Observer Log — $dateStr (#$cleanChannelId)",
                    body = updatedBody,
                    tags = OBSERVER_MEMORY_TAGS,
                    pinned = existing?.pinned ?: false,
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                    provenance = existing?.provenance ?: com.example.data.local.Provenance.PRESENTED_UNVERIFIED.name,
                    isQuarantined = existing?.isQuarantined ?: false,
                    quarantinedAt = existing?.quarantinedAt,
                    quarantineReason = existing?.quarantineReason,
                )
            )
        }
    }

    private fun appendSingleChannelMessage(channelId: String, role: String, content: String) {
        synchronized(channelHistory) {
            val deque = channelHistory.getOrPut(channelId) { ArrayDeque() }
            deque.addLast(OpenAiChatMessage(role = role, content = content))
            while (deque.size > MAX_CHANNEL_HISTORY_MESSAGES) {
                deque.removeFirst()
            }
            while (channelHistory.size > MAX_TRACKED_CHANNELS) {
                val oldestKey = channelHistory.keys.firstOrNull() ?: break
                channelHistory.remove(oldestKey)
            }
        }
    }

    private fun appendChannelHistory(channelId: String, userSummary: String, assistantReply: String) {
        synchronized(channelHistory) {
            val deque = channelHistory.getOrPut(channelId) { ArrayDeque() }
            deque.addLast(OpenAiChatMessage(role = "user", content = userSummary))
            deque.addLast(OpenAiChatMessage(role = "assistant", content = assistantReply))
            while (deque.size > MAX_CHANNEL_HISTORY_MESSAGES) {
                deque.removeFirst()
            }
            while (channelHistory.size > MAX_TRACKED_CHANNELS) {
                val oldestKey = channelHistory.keys.firstOrNull() ?: break
                channelHistory.remove(oldestKey)
            }
        }
    }

    private suspend fun prepareIncomingForLlm(
        client: DiscordGatewayClient,
        incoming: DiscordIncomingMessage,
    ): Pair<String, List<LlmAttachment>> {
        val contextBlocks = mutableListOf<String>()
        val llmAttachments = mutableListOf<LlmAttachment>()

        incoming.attachments.take(MAX_PROCESSED_ATTACHMENTS).forEach { att ->
            if (!DiscordBridgePolicy.isTrustedAttachmentUrl(att.url)) return@forEach
            if (att.size > DocumentStorageManager.MAX_MEDIA_INPUT_BYTES) {
                contextBlocks += "[Discord Attachment skipped: ${att.filename} exceeds 100 MB limit]"
                return@forEach
            }
            client.downloadAttachmentToFile(att, cacheDir).fold(
                onSuccess = { (tempFile, effectiveMime) ->
                    try {
                        repository.prepareMediaFileForLlm(
                            file = tempFile,
                            fileName = att.filename,
                            mimeType = effectiveMime,
                        ).fold(
                            onSuccess = { prepared ->
                                if (prepared.textContext.isNotBlank()) {
                                    contextBlocks += prepared.textContext
                                }
                                llmAttachments += prepared.llmAttachments
                            },
                            onFailure = { err ->
                                contextBlocks += "[Discord Attachment error for ${att.filename}: ${err.message ?: "could not process"}]"
                            },
                        )
                    } finally {
                        runCatching { tempFile.delete() }
                    }
                },
                onFailure = { err ->
                    contextBlocks += "[Discord Attachment download failed for ${att.filename}: ${err.message ?: "network error"}]"
                },
            )
        }

        val baseText = incoming.content.trim().ifEmpty {
            if (incoming.attachments.isNotEmpty()) "Please analyze the attached file(s)." else ""
        }
        val composed = if (contextBlocks.isEmpty()) {
            baseText
        } else {
            buildString {
                if (baseText.isNotEmpty()) {
                    appendLine(baseText)
                    appendLine()
                }
                append(contextBlocks.joinToString("\n\n"))
            }.trim()
        }
        return composed to llmAttachments
    }

    private fun stopBridgeAndSelf(finalState: DiscordConnectionState) {
        val generation = ++lifecycleGeneration
        serviceScope.launch {
            lifecycleMutex.withLock {
                if (generation == lifecycleGeneration) {
                    stopBridgeAndSelfLocked(finalState)
                }
            }
        }
    }

    private fun stopBridgeAndSelfLocked(finalState: DiscordConnectionState) {
        disconnectResources(finalState)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun disconnectResources(finalState: DiscordConnectionState) {
        val hadClient = gatewayClient != null
        gatewayClient?.disconnect(finalState)
        gatewayClient = null
        policy = null
        sessionToken = ""
        synchronized(channelHistory) { channelHistory.clear() }
        DiscordBridgeStateHolder.update(finalState)
        if (hadClient && !hasRecordedDisconnect) {
            hasRecordedDisconnect = true
            serviceScope.launch {
                withContext(NonCancellable) {
                    repository.recordDiagnostic(DiagnosticAction.DISCORD_DISCONNECT, ok = true)
                }
            }
        }
    }

    private fun startForegroundWithStatus(state: DiscordConnectionState) {
        val notification = buildNotification(state)
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
    }

    private fun updateNotification(state: DiscordConnectionState) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(state))
    }

    private fun buildNotification(state: DiscordConnectionState): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, DiscordBridgeService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val statusText = when (state) {
            DiscordConnectionState.CONNECTING -> "Connecting to Discord Gateway…"
            DiscordConnectionState.CONNECTED -> "Connected — Listening on allowlisted owner/channel"
            DiscordConnectionState.DISCONNECTED -> "Disconnected — Reconnecting…"
            DiscordConnectionState.STOPPED -> "Stopped"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.discord_notification_title))
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPendingIntent)
            .addAction(
                android.R.drawable.ic_media_pause,
                getString(R.string.discord_stop_action),
                stopPendingIntent,
            )
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val existing = manager.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.discord_notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = getString(R.string.discord_notification_channel_desc)
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    companion object {
        const val ACTION_START = "com.example.discord.ACTION_START_BRIDGE"
        const val ACTION_STOP = "com.example.discord.ACTION_STOP_BRIDGE"
        private const val CHANNEL_ID = "adhd_discord_bridge_channel"
        private const val NOTIFICATION_ID = 5042
        private const val MAX_PROCESSED_ATTACHMENTS = 3
        private const val MAX_CHANNEL_HISTORY_MESSAGES = 24
        private const val MAX_TRACKED_CHANNELS = 8
        private const val MAX_HISTORY_MSG_CHARS = 4_000
        private const val MAX_OBSERVER_LINE_CHARS = 1_200
        private const val MAX_OBSERVER_MEMORY_CHARS = 24_000
        private const val OBSERVER_MEMORY_TAGS = "discord-observer,sage-mama,spiritual-society"

        fun start(context: Context) {
            val intent = Intent(context.applicationContext, DiscordBridgeService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context.applicationContext, DiscordBridgeService::class.java).apply {
                action = ACTION_STOP
            }
            context.applicationContext.startService(intent)
        }
    }
}
