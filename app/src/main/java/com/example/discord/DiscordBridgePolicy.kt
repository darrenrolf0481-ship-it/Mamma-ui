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
            )
    }
}

data class DiscordIncomingMessage(
    val channelId: String,
    val guildId: String?,
    val authorId: String,
    val content: String,
    val attachments: List<DiscordAttachment> = emptyList(),
) {
    val isDm: Boolean
        get() = guildId.isNullOrBlank()
}

sealed class DiscordGateDecision {
    data class Allow(val isOwner: Boolean) : DiscordGateDecision()
    data class Ignore(val reason: String) : DiscordGateDecision()
}

/**
 * Pure Kotlin safety policy for the in-APK Discord Bot Bridge:
 * 1. Allowlist: Accepts only Owner User ID or configured Family Bot IDs; always ignores own bot ID.
 * 2. Scope: Responds only in DMs from the Owner User ID, or in the configured Allowed Channel ID.
 * 3. Circuit breaker: Caps consecutive bot-to-bot replies at 6; pauses until Owner posts (resets counter).
 * 4. Reply sanitizer: Strips reasoning blocks, splits > 1,900 chars, and suppresses empty output.
 */
class DiscordBridgePolicy(
    initialConfig: DiscordBridgeConfig,
) {
    private val lock = Any()
    private var config: DiscordBridgeConfig = initialConfig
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
        consecutiveBotReplies = 0
    }

    fun evaluateIncoming(message: DiscordIncomingMessage): DiscordGateDecision = synchronized(lock) {
        val authorId = message.authorId.trim()
        val channelId = message.channelId.trim()

        if (authorId.isEmpty()) {
            return DiscordGateDecision.Ignore("Missing author ID.")
        }
        if (config.selfBotId.isNotEmpty() && authorId == config.selfBotId) {
            return DiscordGateDecision.Ignore("Own bot message ignored.")
        }

        val isOwner = config.ownerUserId.isNotEmpty() && authorId == config.ownerUserId
        val isFamilyBot = !isOwner && authorId in config.allowedFamilyBotIds

        if (!isOwner && !isFamilyBot) {
            return DiscordGateDecision.Ignore("Author not in allowlist.")
        }

        if (message.isDm) {
            if (!isOwner) {
                return DiscordGateDecision.Ignore("DMs are allowed from Owner User ID only.")
            }
        } else {
            if (config.allowedChannelId.isEmpty() || channelId != config.allowedChannelId) {
                return DiscordGateDecision.Ignore("Channel is outside configured Allowed Channel ID.")
            }
        }

        if (message.content.isBlank() && message.attachments.isEmpty()) {
            return DiscordGateDecision.Ignore("Empty incoming message.")
        }

        if (isOwner) {
            consecutiveBotReplies = 0
            return DiscordGateDecision.Allow(isOwner = true)
        }

        // Family bot turn — enforce max 6 consecutive bot replies
        if (consecutiveBotReplies >= MAX_CONSECUTIVE_BOT_REPLIES) {
            return DiscordGateDecision.Ignore(
                "Circuit breaker paused after $MAX_CONSECUTIVE_BOT_REPLIES consecutive bot replies until owner posts."
            )
        }
        return DiscordGateDecision.Allow(isOwner = false)
    }

    /**
     * Records a completed outbound bot reply.
     * Bot-to-bot replies increment the circuit breaker counter; owner-triggered replies keep it reset at 0.
     */
    fun recordBotReplySent(triggeredByOwner: Boolean = false) = synchronized(lock) {
        if (triggeredByOwner) {
            consecutiveBotReplies = 0
        } else {
            consecutiveBotReplies++
        }
    }

    companion object {
        const val MAX_CONSECUTIVE_BOT_REPLIES = 6
        const val MAX_CHUNK_CHARS = 1900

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
