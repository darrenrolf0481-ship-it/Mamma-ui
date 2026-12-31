package com.example.discord

import com.example.avatar.AvatarDirectiveParser
import com.example.avatar.AvatarState
import com.example.security.AppSettings
import java.net.URI
import java.util.Locale

data class DiscordAttachment(
    val url: String,
    val filename: String,
    val contentType: String = "",
    val size: Long = 0L,
)

data class DiscordBridgeConfig(
    val ownerUserId: String,
    val allowedFamilyBotIds: Set<String>,
    val allowedChannelId: String,
    val selfBotId: String = "",
    val familyChannelId: String = "",
) {
    companion object {
        fun parseIdList(csv: String): Set<String> = csv
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        fun fromSettings(settings: AppSettings, selfBotId: String = ""): DiscordBridgeConfig =
            DiscordBridgeConfig(
                ownerUserId = settings.discordOwnerUserId.trim(),
                allowedFamilyBotIds = parseIdList(settings.discordFamilyBotIds),
                allowedChannelId = settings.discordChannelId.trim(),
                selfBotId = selfBotId.trim(),
                familyChannelId = settings.discordFamilyChannelId.trim(),
            )
    }
}

data class DiscordIncomingMessage(
    val channelId: String,
    val guildId: String?,
    val authorId: String,
    val content: String,
    val attachments: List<DiscordAttachment> = emptyList(),
    val isBot: Boolean = false,
    val isWebhook: Boolean = false,
    val mentionedUserIds: Set<String> = emptySet(),
    val repliedToAuthorId: String? = null,
    val messageId: String = "",
    val authorDisplayName: String = "",
    val parentChannelId: String? = null,
) {
    val isDm: Boolean
        get() = guildId.isNullOrBlank()
}

enum class DiscordSpeakerRole(val label: String) {
    OWNER("Owner"),
    FAMILY_BOT("Family"),
    GUEST("Guest"),
}

/**
 * Stable, ID-anchored identity and spatial (channel/thread) attribution for one turn.
 * Display names are sanitized metadata labels only and are NEVER used for authorization.
 */
data class ConversationIdentity(
    val speakerId: String,
    val speakerName: String,
    val speakerRole: DiscordSpeakerRole,
    val channelId: String,
    val isDm: Boolean = false,
    val parentChannelId: String? = null,
) {
    fun toContextBlock(): String = buildString {
        val safeName = DiscordBridgePolicy.sanitizeSpeakerName(speakerName)
        appendLine("[Active Conversation Identity]")
        if (speakerId.isNotBlank()) {
            val nameSuffix = if (safeName.isNotEmpty()) " (label: $safeName)" else ""
            appendLine("- Speaker ID: ${speakerId.trim()}$nameSuffix")
        }
        appendLine("- Speaker Role: ${speakerRole.label}")
        if (channelId.isNotBlank()) {
            val chType = if (isDm) "DM" else "Channel/Thread"
            appendLine("- Channel ID: ${channelId.trim()} ($chType)")
        }
        if (!parentChannelId.isNullOrBlank()) {
            appendLine("- Parent Channel ID: ${parentChannelId.trim()}")
        }
        append("- Identity rule: Identify speakers by stable Discord ID, never display name alone. Renamed users keep the same ID. Do not use display names for authorization.")
    }
}

/**
 * Persisted turn record keyed by channelId for restart-safe speaker & channel separation.
 */
data class PersistedHistoryEntry(
    val role: String,
    val content: String,
    val authorId: String = "",
    val authorName: String = "",
    val authorRole: String = "",
    val channelId: String = "",
) {
    fun toMap(): Map<String, String> = buildMap {
        put("role", role)
        put("content", content)
        if (authorId.isNotEmpty()) put("author_id", authorId)
        if (authorName.isNotEmpty()) put("author_name", authorName)
        if (authorRole.isNotEmpty()) put("author_role", authorRole)
        if (channelId.isNotEmpty()) put("channel_id", channelId)
    }

    companion object {
        fun fromMap(map: Map<String, String>, fallbackChannelId: String): PersistedHistoryEntry? {
            val role = map["role"]?.takeIf { it == "user" || it == "assistant" } ?: return null
            val content = map["content"]?.takeIf { it.isNotBlank() } ?: return null
            return PersistedHistoryEntry(
                role = role,
                content = content,
                authorId = map["author_id"].orEmpty(),
                authorName = map["author_name"].orEmpty(),
                authorRole = map["author_role"].orEmpty(),
                channelId = map["channel_id"].orEmpty().ifBlank { fallbackChannelId },
            )
        }
    }
}

sealed class DiscordGateDecision {
    data class Allow(val isOwner: Boolean, val isFamilyBot: Boolean = false) : DiscordGateDecision()
    data class ObserveOnly(val isOwner: Boolean, val isFamilyBot: Boolean, val reason: String) : DiscordGateDecision()
    data class Ignore(val reason: String) : DiscordGateDecision()
}

/**
 * Pure Kotlin safety policy for the in-APK Discord Bot Bridge (Mama observer mode):
 * 1. Allowlist: Accepts Owner, configured Family Bots, and human guests in the configured private channel.
 *    Always ignores own bot ID, webhooks, and unknown bots.
 * 2. Owner DMs and family channel owner/family messages can proceed without a tag.
 * 3. Six family replies per owner turn. Other channels retain the one-reply breaker.
 * 4. Reply sanitizer: Strips reasoning blocks, splits > 1,900 chars, and suppresses empty output.
 */
class DiscordBridgePolicy(
    initialConfig: DiscordBridgeConfig,
) {
    private val lock = Any()
    private var config: DiscordBridgeConfig = initialConfig
    val generalTurns = GeneralTurns(mama = true)
    fun readyId(): String = synchronized(lock) { config.selfBotId }
    private var familyReplies = 0
    private var consecutiveBotReplies: Int = 0

    fun updateSelfBotId(botId: String) = synchronized(lock) {
        config = config.copy(selfBotId = botId.trim())
    }

    fun updateConfig(newConfig: DiscordBridgeConfig) = synchronized(lock) {
        config = newConfig
    }

    fun refreshAccess(newConfig: DiscordBridgeConfig) = synchronized(lock) {
        config = newConfig.copy(selfBotId = config.selfBotId)
    }

    fun currentConsecutiveBotReplies(): Int = synchronized(lock) { consecutiveBotReplies }

    fun resetCircuitBreaker() = synchronized(lock) {
        familyReplies = 0
        consecutiveBotReplies = 0
    }

    fun evaluateIncoming(message: DiscordIncomingMessage): DiscordGateDecision = synchronized(lock) {
        val authorId = message.authorId.trim()
        val channelId = message.channelId.trim()

        if (authorId.isEmpty()) {
            return DiscordGateDecision.Ignore("Missing author ID.")
        }
        if (message.isWebhook) {
            return DiscordGateDecision.Ignore("Webhook messages ignored.")
        }
        if (config.selfBotId.isNotEmpty() && authorId == config.selfBotId) {
            return DiscordGateDecision.Ignore("Own bot message ignored.")
        }

        val isOwner = config.ownerUserId.isNotEmpty() && authorId == config.ownerUserId
        val isFamilyBot = !isOwner && authorId in config.allowedFamilyBotIds
        val isGuestHuman = !isOwner && !isFamilyBot && !message.isBot

        if (!isOwner && !isFamilyBot && !isGuestHuman) {
            return DiscordGateDecision.Ignore("Author not in allowlist.")
        }

        if (message.isDm) {
            if (!isOwner) {
                return DiscordGateDecision.Ignore("DMs are allowed from Owner User ID only.")
            }
        } else {
            val allowedChannelIds = DiscordBridgeConfig.parseIdList(config.allowedChannelId)
            if (allowedChannelIds.isEmpty() || channelId !in allowedChannelIds) {
                return DiscordGateDecision.Ignore("Channel is outside configured Allowed Channel ID.")
            }
        }

        if (message.content.isBlank() && message.attachments.isEmpty()) {
            return DiscordGateDecision.Ignore("Empty incoming message.")
        }

        if (message.isDm && isOwner) {
            consecutiveBotReplies = 0
            return DiscordGateDecision.Allow(isOwner = true, isFamilyBot = false)
        }

        val familyRoom = !message.isDm && channelId == config.familyChannelId
        if (familyRoom && isOwner) {
            familyReplies = 0
            return DiscordGateDecision.Allow(isOwner = true)
        }
        if (familyRoom && isFamilyBot) {
            if (familyReplies >= 6) return DiscordGateDecision.Ignore("Waiting for owner in family channel.")
            return DiscordGateDecision.Allow(isOwner = false, isFamilyBot = true)
        }
        val isTagged = config.selfBotId.isNotEmpty() && (
            config.selfBotId in message.mentionedUserIds ||
                message.repliedToAuthorId == config.selfBotId
            )

        if (isOwner) {
            consecutiveBotReplies = 0
            return if (isTagged) {
                DiscordGateDecision.Allow(isOwner = true, isFamilyBot = false)
            } else {
                DiscordGateDecision.ObserveOnly(
                    isOwner = true,
                    isFamilyBot = false,
                    reason = "Observer mode: owner message not tagged.",
                )
            }
        }

        if (isGuestHuman) {
            consecutiveBotReplies = 0
            return if (isTagged) {
                DiscordGateDecision.Allow(isOwner = false, isFamilyBot = false)
            } else {
                DiscordGateDecision.ObserveOnly(
                    isOwner = false,
                    isFamilyBot = false,
                    reason = "Observer mode: guest message not tagged.",
                )
            }
        }

        // Family bot turn (e.g., Seven) — only respond when tagged, max 1 reply per human turn
        if (!isTagged) {
            return DiscordGateDecision.ObserveOnly(
                isOwner = false,
                isFamilyBot = true,
                reason = "Observer mode: family bot message not tagged.",
            )
        }
        if (consecutiveBotReplies >= MAX_CONSECUTIVE_BOT_REPLIES) {
            return DiscordGateDecision.Ignore(
                "Circuit breaker paused after $MAX_CONSECUTIVE_BOT_REPLIES consecutive bot reply until a human posts."
            )
        }
        return DiscordGateDecision.Allow(isOwner = false, isFamilyBot = true)
    }

    /**
     * Records a completed outbound bot reply.
     * Bot-to-bot replies increment the circuit breaker counter; human-triggered replies keep it reset at 0.
     */
    fun recordBotReplySent(triggeredByOwner: Boolean = false, triggeredByHuman: Boolean = triggeredByOwner, channelId: String = "") = synchronized(lock) {
        if (channelId.isNotBlank() && channelId == config.familyChannelId) {
            if (!triggeredByHuman && !triggeredByOwner) familyReplies++
        } else if (triggeredByOwner || triggeredByHuman) {
            consecutiveBotReplies = 0
        } else {
            consecutiveBotReplies++
        }
        Unit
    }

    companion object {
        const val MAX_CONSECUTIVE_BOT_REPLIES = 1
        const val MAX_CHUNK_CHARS = 1900

        fun sanitizeSpeakerName(rawName: String, maxLen: Int = 48): String = rawName
            .replace(Regex("[\\[\\]\\r\\n\\t]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(maxLen)

        fun resolveSpeakerRole(isOwner: Boolean, isFamilyBot: Boolean): DiscordSpeakerRole = when {
            isOwner -> DiscordSpeakerRole.OWNER
            isFamilyBot -> DiscordSpeakerRole.FAMILY_BOT
            else -> DiscordSpeakerRole.GUEST
        }

        fun formatSpeakerTag(
            isOwner: Boolean,
            isFamilyBot: Boolean,
            authorDisplayName: String = "",
            authorId: String = "",
            channelId: String = "",
        ): String {
            val cleanName = sanitizeSpeakerName(authorDisplayName)
            val cleanId = authorId.trim()
            val cleanChannel = channelId.trim()
            val role = resolveSpeakerRole(isOwner = isOwner, isFamilyBot = isFamilyBot)
            val parts = mutableListOf("Discord")
            if (cleanId.isNotEmpty()) parts += "id:$cleanId"
            if (cleanChannel.isNotEmpty()) parts += "ch:$cleanChannel"
            val labelPart = if (cleanName.isNotEmpty()) "$cleanName (${role.label})" else role.label
            parts += labelPart
            return "[${parts.joinToString(" • ")}]"
        }

        private val TRUSTED_ATTACHMENT_HOSTS = setOf(
            "cdn.discordapp.com",
            "media.discordapp.net",
            "cdn.discord.com",
        )

        fun isTrustedAttachmentUrl(rawUrl: String): Boolean {
            if (rawUrl.isBlank()) return false
            return try {
                val uri = URI(rawUrl.trim())
                val scheme = uri.scheme?.lowercase(Locale.US)
                val host = uri.host?.lowercase(Locale.US).orEmpty()
                scheme == "https" && host in TRUSTED_ATTACHMENT_HOSTS
            } catch (_: Exception) {
                false
            }
        }

        private val CLOSED_REASONING_REGEX = Regex(
            pattern = "<\\s*(think|thinking|reasoning|analysis)\\b[^>]*>.*?<\\s*/\\s*\\1\\s*>",
            options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val UNCLOSED_REASONING_REGEX = Regex(
            pattern = "<\\s*(think|thinking|reasoning|analysis)\\b[^>]*>.*$",
            options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val MULTI_BLANK_LINES = Regex("\\n{3,}")

        /**
         * Strips `<think>...</think>` / reasoning blocks and avatar directives, trims whitespace,
         * and splits replies exceeding 1,900 characters into Discord-safe chunks.
         * Returns an empty list if nothing remains after cleaning.
         */
        fun sanitizeAndChunk(
            rawReply: String,
            maxChunkChars: Int = MAX_CHUNK_CHARS,
        ): List<String> {
            val safeLimit = maxChunkChars.coerceAtLeast(1)
            var cleaned = CLOSED_REASONING_REGEX.replace(rawReply, "")
            cleaned = UNCLOSED_REASONING_REGEX.replace(cleaned, "")
            // Also strip any [[avatar: ...]] directive tags before posting to Discord
            cleaned = AvatarDirectiveParser.parseAndStrip(
                rawReply = cleaned,
                current = AvatarState(aiControlEnabled = false),
            ).cleanReply
            cleaned = MULTI_BLANK_LINES.replace(cleaned, "\n\n").trim()

            if (cleaned.isEmpty()) return emptyList()
            if (cleaned.length <= safeLimit) return listOf(cleaned)

            val chunks = mutableListOf<String>()
            var remaining = cleaned
            while (remaining.isNotEmpty()) {
                if (remaining.length <= safeLimit) {
                    val tail = remaining.trim()
                    if (tail.isNotEmpty()) chunks += tail
                    break
                }
                val window = remaining.substring(0, safeLimit)
                val splitIdx = findCleanSplitIndex(window, safeLimit)
                val part = remaining.substring(0, splitIdx).trim()
                if (part.isNotEmpty()) {
                    chunks += part
                }
                remaining = remaining.substring(splitIdx).trimStart()
            }
            return chunks
        }

        private fun findCleanSplitIndex(window: String, limit: Int): Int {
            val minPreferred = (limit * 0.55f).toInt().coerceAtLeast(1)
            val paraBreak = window.lastIndexOf("\n\n")
            if (paraBreak >= minPreferred) return paraBreak
            val lineBreak = window.lastIndexOf('\n')
            if (lineBreak >= minPreferred) return lineBreak
            val spaceBreak = window.lastIndexOf(' ')
            if (spaceBreak >= minPreferred) return spaceBreak
            return limit
        }
    }
}
