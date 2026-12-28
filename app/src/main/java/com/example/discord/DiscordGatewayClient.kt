package com.example.discord

import com.example.data.DocumentStorageManager
import com.example.data.network.MAX_API_RESPONSE_BYTES
import com.example.data.network.readStringBounded
import com.example.security.AppSettings
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Minimal Discord Gateway v10 WebSocket + REST v10 client built strictly on existing OkHttp + Moshi.
 * Zero extra Discord SDKs, zero logging interceptors, no redirects, and strict host validation
 * (`wss://gateway.discord.gg` and `https://discord.com/api/v10/...`).
 */
class DiscordGatewayClient(
    private val scope: CoroutineScope,
    private val onStateChanged: (DiscordConnectionState) -> Unit,
    private val onReady: (selfBotId: String) -> Unit,
    private val onMessageCreate: (DiscordIncomingMessage) -> Unit,
    private val onConnectAttemptResult: (ok: Boolean) -> Unit,
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // Long-lived WebSocket
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val restClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val moshi = Moshi.Builder().build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    )
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val isStopped = AtomicBoolean(false)
    private val hasReportedConnectOutcome = AtomicBoolean(false)
    private val activeSocket = AtomicReference<WebSocket?>(null)
    private val lastSequence = AtomicReference<Long?>(null)
    @Volatile
    private var sessionId: String? = null
    @Volatile
    private var heartbeatAckPending = false
    @Volatile
    private var heartbeatJob: Job? = null
    @Volatile
    private var reconnectJob: Job? = null
    @Volatile
    private var currentToken: String = ""

    fun connect(botToken: String) {
        val trimmed = botToken.trim()
        if (trimmed.isEmpty()) {
            reportConnectOutcome(false)
            onStateChanged(DiscordConnectionState.DISCONNECTED)
            return
        }
        hasReportedConnectOutcome.set(false)
        currentToken = trimmed
        isStopped.set(false)
        openSocket()
    }

    private fun reportConnectOutcome(ok: Boolean) {
        if (hasReportedConnectOutcome.compareAndSet(false, true)) {
            onConnectAttemptResult(ok)
        }
    }

    fun disconnect(finalState: DiscordConnectionState = DiscordConnectionState.STOPPED) {
        isStopped.set(true)
        reconnectJob?.cancel()
        reconnectJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        heartbeatAckPending = false
        sessionId = null
        activeSocket.getAndSet(null)?.close(1000, "User stopped bridge")
        lastSequence.set(null)
        onStateChanged(finalState)
    }

    private fun openSocket() {
        if (isStopped.get()) return
        val gatewayCheck = EndpointValidator.validateDiscordGatewayUrl(AppSettings.DISCORD_GATEWAY_URL)
        if (gatewayCheck !is UrlValidationResult.Valid) {
            reportConnectOutcome(false)
            onStateChanged(DiscordConnectionState.DISCONNECTED)
            return
        }

        heartbeatJob?.cancel()
        activeSocket.getAndSet(null)?.cancel()
        heartbeatAckPending = false
        onStateChanged(DiscordConnectionState.CONNECTING)

        val request = Request.Builder()
            .url(gatewayCheck.normalizedUrl)
            .addHeader("User-Agent", USER_AGENT)
            .build()

        val ws = client.newWebSocket(request, GatewayListener())
        activeSocket.set(ws)
    }

    private fun scheduleReconnect(delayMs: Long = RECONNECT_DELAY_MS) {
        if (isStopped.get()) return
        reconnectJob?.cancel()
        reconnectJob = scope.launch(Dispatchers.IO) {
            delay(delayMs)
            if (!isStopped.get() && isActive) {
                openSocket()
            }
        }
    }

    private fun startHeartbeat(intervalMs: Long) {
        heartbeatJob?.cancel()
        heartbeatAckPending = false
        val safeInterval = intervalMs.coerceIn(5_000L, 120_000L)
        heartbeatJob = scope.launch(Dispatchers.IO) {
            delay((safeInterval * 0.25).toLong().coerceAtLeast(1_000L))
            while (isActive && !isStopped.get()) {
                if (heartbeatAckPending) {
                    // The previous heartbeat was never ACKed — the socket is silently dead.
                    activeSocket.get()?.close(4000, "Heartbeat ACK timeout")
                    return@launch
                }
                sendHeartbeat()
                delay(safeInterval)
            }
        }
    }

    private fun sendHeartbeat() {
        val payload = mapAdapter.toJson(
            mapOf<String, Any?>(
                "op" to OP_HEARTBEAT,
                "d" to lastSequence.get(),
            )
        )
        val ws = activeSocket.get()
        if (ws != null && ws.send(payload)) {
            heartbeatAckPending = true
        }
    }

    /**
     * After HELLO, resume the prior gateway session when possible (OP 6 RESUME with the stored
     * session id + last sequence) instead of burning a fresh IDENTIFY on every reconnect.
     */
    private fun sendResumeOrIdentify() {
        val sid = sessionId
        val seq = lastSequence.get()
        if (sid != null && seq != null) {
            val payload = mapAdapter.toJson(
                mapOf<String, Any?>(
                    "op" to OP_RESUME,
                    "d" to mapOf(
                        "token" to currentToken,
                        "session_id" to sid,
                        "seq" to seq,
                    ),
                )
            )
            activeSocket.get()?.send(payload)
        } else {
            sendIdentify()
        }
    }

    private fun sendIdentify() {
        val payload = mapAdapter.toJson(
            mapOf<String, Any?>(
                "op" to OP_IDENTIFY,
                "d" to mapOf(
                    "token" to currentToken,
                    "intents" to GATEWAY_INTENTS,
                    "properties" to mapOf(
                        "os" to "android",
                        "browser" to "adhd",
                        "device" to "adhd",
                    ),
                ),
            )
        )
        activeSocket.get()?.send(payload)
    }

    /**
     * Posts a single sanitized message chunk (<= 1,900 chars) to Discord REST v10.
     * Never logs token, channel content, or usernames.
     */
    suspend fun postMessage(
        channelId: String,
        botToken: String,
        content: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanChannelId = channelId.trim()
        val cleanToken = botToken.trim()
        if (!EndpointValidator.isValidDiscordSnowflake(cleanChannelId)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid Discord channel ID."))
        }
        if (cleanToken.isEmpty() || content.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Missing bot token or reply content."))
        }

        val url = "${AppSettings.DISCORD_API_BASE_URL}/channels/$cleanChannelId/messages"
        val urlCheck = EndpointValidator.validateDiscordApiUrl(url)
        if (urlCheck !is UrlValidationResult.Valid) {
            return@withContext Result.failure(
                IllegalArgumentException((urlCheck as UrlValidationResult.Invalid).reason)
            )
        }

        val bodyJson = mapAdapter.toJson(
            mapOf(
                "content" to content.take(DiscordBridgePolicy.MAX_CHUNK_CHARS),
                "allowed_mentions" to mapOf("parse" to listOf("users")),
            )
        )
        val request = Request.Builder()
            .url(urlCheck.normalizedUrl)
            .addHeader("Authorization", "Bot $cleanToken")
            .addHeader("Content-Type", "application/json")
            .addHeader("User-Agent", USER_AGENT)
            .post(bodyJson.toRequestBody(jsonMediaType))
            .build()

        var attempt = 0
        while (attempt < MAX_POST_ATTEMPTS) {
            attempt++
            val outcome = try {
                restClient.newCall(request).execute().use { response ->
                    when {
                        response.code == 429 -> {
                            val retryMs = parseRateLimitRetryMs(response)
                            if (attempt < MAX_POST_ATTEMPTS && retryMs > 0) {
                                PostOutcome.RateLimited(retryMs)
                            } else {
                                PostOutcome.Failure(
                                    IOException("Discord API rate limited the reply.")
                                )
                            }
                        }
                        !response.isSuccessful -> PostOutcome.Failure(
                            IOException("Discord API returned HTTP ${response.code}.")
                        )
                        else -> PostOutcome.Success
                    }
                }
            } catch (_: IOException) {
                PostOutcome.Failure(IOException("Discord REST post failed."))
            } catch (_: Exception) {
                PostOutcome.Failure(IOException("Unexpected Discord REST error."))
            }

            when (outcome) {
                PostOutcome.Success -> return@withContext Result.success(Unit)
                is PostOutcome.RateLimited -> delay(outcome.retryAfterMs)
                is PostOutcome.Failure -> return@withContext Result.failure(outcome.error)
            }
        }
        Result.failure(IOException("Discord API rate limited the reply."))
    }

    /**
     * Reads Discord's rate-limit hint: `Retry-After` header first, then the JSON body's
     * `retry_after` field (float seconds). Clamped to [MIN_RETRY_DELAY_MS]..[MAX_RETRY_DELAY_MS].
     */
    private fun parseRateLimitRetryMs(response: Response): Long {
        response.header("Retry-After")?.trim()?.toDoubleOrNull()?.let { seconds ->
            return (seconds * 1000).toLong().coerceIn(MIN_RETRY_DELAY_MS, MAX_RETRY_DELAY_MS)
        }
        val body = runCatching { response.body?.readStringBounded(MAX_API_RESPONSE_BYTES, "Discord").orEmpty() }.getOrDefault("")
        val seconds = runCatching {
            (mapAdapter.fromJson(body)?.get("retry_after") as? Number)?.toDouble()
        }.getOrNull() ?: return DEFAULT_RETRY_DELAY_MS
        return (seconds * 1000).toLong().coerceIn(MIN_RETRY_DELAY_MS, MAX_RETRY_DELAY_MS)
    }

    private sealed interface PostOutcome {
        data object Success : PostOutcome
        data class RateLimited(val retryAfterMs: Long) : PostOutcome
        data class Failure(val error: IOException) : PostOutcome
    }

    suspend fun downloadAttachmentToFile(
        attachment: DiscordAttachment,
        cacheDir: java.io.File,
    ): Result<Pair<java.io.File, String>> = withContext(Dispatchers.IO) {
        if (!DiscordBridgePolicy.isTrustedAttachmentUrl(attachment.url)) {
            return@withContext Result.failure(IllegalArgumentException("Untrusted attachment URL."))
        }
        val request = Request.Builder()
            .url(attachment.url)
            .addHeader("User-Agent", USER_AGENT)
            .get()
            .build()
        var tempFile: java.io.File? = null
        try {
            restClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException("Discord CDN returned HTTP ${response.code}."))
                }
                val body = response.body
                    ?: return@withContext Result.failure(IOException("Empty attachment response."))
                val headerMime = response.header("Content-Type")
                    ?.substringBefore(';')
                    ?.trim()
                    .orEmpty()
                val effectiveMime = attachment.contentType
                    .substringBefore(';')
                    .trim()
                    .ifEmpty { headerMime }
                val ext = attachment.filename.substringAfterLast('.', "")
                    .replace(Regex("[^A-Za-z0-9]"), "")
                    .take(8)
                tempFile = java.io.File.createTempFile(
                    "mama_discord_",
                    if (ext.isNotEmpty()) ".$ext" else ".tmp",
                    cacheDir,
                )
                body.byteStream().use { stream ->
                    DocumentStorageManager.copyStreamBounded(
                        stream = stream,
                        targetFile = tempFile!!,
                        maxBytes = DocumentStorageManager.MAX_MEDIA_INPUT_BYTES.toLong(),
                        oversizeMessage = DocumentStorageManager.MEDIA_OVERSIZE_MESSAGE,
                    )
                }
                Result.success(tempFile!! to effectiveMime)
            }
        } catch (e: IOException) {
            tempFile?.delete()
            Result.failure(e)
        } catch (_: Exception) {
            tempFile?.delete()
            Result.failure(IOException("Failed to download Discord attachment."))
        }
    }

    suspend fun downloadAttachment(
        attachment: DiscordAttachment,
    ): Result<Pair<ByteArray, String>> = withContext(Dispatchers.IO) {
        if (!DiscordBridgePolicy.isTrustedAttachmentUrl(attachment.url)) {
            return@withContext Result.failure(IllegalArgumentException("Untrusted attachment URL."))
        }
        val request = Request.Builder()
            .url(attachment.url)
            .addHeader("User-Agent", USER_AGENT)
            .get()
            .build()
        try {
            restClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException("Discord CDN returned HTTP ${response.code}."))
                }
                val body = response.body
                    ?: return@withContext Result.failure(IOException("Empty attachment response."))
                val headerMime = response.header("Content-Type")
                    ?.substringBefore(';')
                    ?.trim()
                    .orEmpty()
                val effectiveMime = attachment.contentType
                    .substringBefore(';')
                    .trim()
                    .ifEmpty { headerMime }
                val bytes = body.byteStream().use { stream ->
                    DocumentStorageManager.readBytesBounded(
                        stream = stream,
                        maxBytes = DocumentStorageManager.MAX_MEDIA_INPUT_BYTES,
                        oversizeMessage = DocumentStorageManager.MEDIA_OVERSIZE_MESSAGE,
                    )
                }
                Result.success(bytes to effectiveMime)
            }
        } catch (e: IOException) {
            Result.failure(e)
        } catch (_: Exception) {
            Result.failure(IOException("Failed to download Discord attachment."))
        }
    }

    private inner class GatewayListener : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            if (isStopped.get()) return
            val payload = try {
                mapAdapter.fromJson(text)
            } catch (_: Exception) {
                null
            } ?: return

            val seq = (payload["s"] as? Number)?.toLong()
            if (seq != null) {
                lastSequence.set(seq)
            }
            val op = (payload["op"] as? Number)?.toInt() ?: return
            val eventType = payload["t"] as? String
            val data = payload["d"] as? Map<*, *>

            when (op) {
                OP_HELLO -> {
                    val interval = (data?.get("heartbeat_interval") as? Number)?.toLong() ?: 41_250L
                    startHeartbeat(interval)
                    sendResumeOrIdentify()
                }

                OP_HEARTBEAT_ACK -> {
                    heartbeatAckPending = false
                }

                OP_HEARTBEAT -> {
                    sendHeartbeat()
                }

                OP_RECONNECT -> {
                    heartbeatJob?.cancel()
                    webSocket.close(4000, "Reconnecting")
                    scheduleReconnect(2_000L)
                }

                OP_INVALID_SESSION -> {
                    heartbeatJob?.cancel()
                    sessionId = null
                    lastSequence.set(null)
                    webSocket.close(4000, "Invalid session")
                    scheduleReconnect(5_000L)
                }

                OP_DISPATCH -> {
                    when (eventType) {
                        "READY" -> {
                            sessionId = data?.get("session_id") as? String
                            val userObj = data?.get("user") as? Map<*, *>
                            val selfId = (userObj?.get("id") as? String).orEmpty()
                            onReady(selfId)
                            onStateChanged(DiscordConnectionState.CONNECTED)
                            reportConnectOutcome(true)
                        }

                        "RESUMED" -> {
                            onStateChanged(DiscordConnectionState.CONNECTED)
                            reportConnectOutcome(true)
                        }

                        "MESSAGE_CREATE" -> {
                            if (data != null) {
                                val channelId = (data["channel_id"] as? String).orEmpty()
                                val guildId = data["guild_id"] as? String
                                val authorObj = data["author"] as? Map<*, *>
                                val memberObj = data["member"] as? Map<*, *>
                                val messageId = (data["id"] as? String).orEmpty()
                                val authorId = (authorObj?.get("id") as? String).orEmpty()
                                val authorDisplayName = DiscordBridgePolicy.sanitizeSpeakerName(
                                    (memberObj?.get("nick") as? String)?.takeIf { it.isNotBlank() }
                                        ?: (authorObj?.get("global_name") as? String)?.takeIf { it.isNotBlank() }
                                        ?: (authorObj?.get("username") as? String).orEmpty()
                                )
                                val parentChannelId = (data["channel"] as? Map<*, *>)?.get("parent_id") as? String
                                val isBot = (authorObj?.get("bot") as? Boolean) ?: false
                                val isWebhook = data["webhook_id"] != null
                                val mentionedUserIds = (data["mentions"] as? List<*>)
                                    ?.mapNotNull { (it as? Map<*, *>)?.get("id") as? String }
                                    ?.filter { it.isNotBlank() }
                                    ?.toSet()
                                    .orEmpty()
                                val repliedToAuthorId = ((data["referenced_message"] as? Map<*, *>)
                                    ?.get("author") as? Map<*, *>)
                                    ?.get("id") as? String
                                val content = (data["content"] as? String).orEmpty()
                                val attachments = parseAttachments(data["attachments"])
                                onMessageCreate(
                                    DiscordIncomingMessage(
                                        channelId = channelId,
                                        guildId = guildId,
                                        authorId = authorId,
                                        content = content,
                                        attachments = attachments,
                                        isBot = isBot,
                                        isWebhook = isWebhook,
                                        mentionedUserIds = mentionedUserIds,
                                        repliedToAuthorId = repliedToAuthorId,
                                        messageId = messageId,
                                        authorDisplayName = authorDisplayName,
                                        parentChannelId = parentChannelId,
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            heartbeatJob?.cancel()
            if (isStopped.get()) return
            // Fatal Discord close codes (4004 Authentication failed, 4013/4014 Invalid/Disallowed intents)
            if (code == 4004 || code == 4013 || code == 4014) {
                isStopped.set(true)
                reportConnectOutcome(false)
                onStateChanged(DiscordConnectionState.DISCONNECTED)
            } else {
                onStateChanged(DiscordConnectionState.DISCONNECTED)
                scheduleReconnect()
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            heartbeatJob?.cancel()
            if (isStopped.get()) return
            reportConnectOutcome(false)
            onStateChanged(DiscordConnectionState.DISCONNECTED)
            scheduleReconnect()
        }
    }

    companion object {
        private const val USER_AGENT = "DiscordBot (ADHD-Android, 1.0)"
        private const val OP_DISPATCH = 0
        private const val OP_HEARTBEAT = 1
        private const val OP_IDENTIFY = 2
        private const val OP_RESUME = 6
        private const val OP_RECONNECT = 7
        private const val OP_INVALID_SESSION = 9
        private const val OP_HELLO = 10
        private const val OP_HEARTBEAT_ACK = 11

        // GUILD_MESSAGES (1<<9 = 512) | DIRECT_MESSAGES (1<<12 = 4096) | MESSAGE_CONTENT (1<<15 = 32768)
        private const val GATEWAY_INTENTS = (1 shl 9) or (1 shl 12) or (1 shl 15)
        private const val RECONNECT_DELAY_MS = 5_000L
        private const val MAX_POST_ATTEMPTS = 3
        private const val MIN_RETRY_DELAY_MS = 500L
        private const val MAX_RETRY_DELAY_MS = 10_000L
        private const val DEFAULT_RETRY_DELAY_MS = 2_000L
        const val MAX_ATTACHMENTS_PER_MESSAGE = 4

        fun parseAttachments(raw: Any?): List<DiscordAttachment> {
            val items = raw as? List<*> ?: return emptyList()
            val parsed = mutableListOf<DiscordAttachment>()
            for (item in items) {
                if (parsed.size >= MAX_ATTACHMENTS_PER_MESSAGE) break
                val map = item as? Map<*, *> ?: continue
                val url = (map["url"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: (map["proxy_url"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: continue
                if (!DiscordBridgePolicy.isTrustedAttachmentUrl(url)) continue
                val filename = (map["filename"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: "attachment"
                val contentType = (map["content_type"] as? String)?.trim().orEmpty()
                val size = (map["size"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
                parsed += DiscordAttachment(
                    url = url,
                    filename = filename,
                    contentType = contentType,
                    size = size,
                )
            }
            return parsed
        }
    }
}
