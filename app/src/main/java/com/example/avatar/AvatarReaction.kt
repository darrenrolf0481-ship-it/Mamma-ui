package com.example.avatar

/**
 * Transient, in-memory animation reactions for the ADHD AI avatar.
 * Strictly UI-only — never persisted to disk or written to diagnostics/logs.
 */
enum class AvatarReactionType(
    val label: String,
    val durationMs: Long
) {
    IDLE("Idle", 0L),
    LISTENING("Listening", 0L),
    CURIOUS_LEAN("Curious", 1650L),
    NOD_ACKNOWLEDGE("Got it", 1350L),
    THINKING_PULSE("Thinking", 0L),
    CELEBRATE_TASK("Task Done!", 2200L),
    SURPRISED_DELIGHT("Spark!", 1750L),
    CONCERN_SHAKE("Alert", 1650L)
}

enum class TaskCompletionKind(val defaultBadge: String) {
    CHAT_REPLY("Reply Ready"),
    MEMORY_SAVED("Memory Saved"),
    JOURNAL_SAVED("Journal Saved"),
    BACKUP_TRANSFERRED("Backup Synced"),
    SETTINGS_SAVED("Updated"),
    SENSOR_COMPLETED("Sensor Done"),
    DISCORD_EVENT("Bridge Ready")
}

data class AvatarReactionEvent(
    val type: AvatarReactionType = AvatarReactionType.IDLE,
    val triggerId: Long = 0L,
    val badgeText: String? = null
) {
    val isActiveBurst: Boolean
        get() = type != AvatarReactionType.IDLE && type != AvatarReactionType.LISTENING
}

/**
 * Pure-Kotlin, zero-IO analyzer that maps user prompt intent and app task completions
 * to expressive avatar body & facial reactions.
 */
object AvatarReactionAnalyzer {

    private val urgentOrErrorKeywords = listOf(
        "error", "fail", "failed", "broken", "crash", "bug", "urgent",
        "stuck", "issue", "problem", "wrong", "panic", "help!", "can't", "cannot"
    )

    private val celebrationOrDelightKeywords = listOf(
        "thank", "thanks", "awesome", "amazing", "great", "perfect", "nice",
        "love", "yay", "woohoo", "cheers", "brilliant", "good job", "well done", "fixed"
    )

    private val questionPrefixes = listOf(
        "who ", "what ", "where ", "when ", "why ", "how ",
        "can ", "could ", "would ", "should ", "is ", "are ", "do ", "does ", "did "
    )

    fun reactToUserPrompt(prompt: String): AvatarReactionType {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return AvatarReactionType.IDLE
        val lower = trimmed.lowercase()

        if (urgentOrErrorKeywords.any { lower.contains(it) }) {
            return AvatarReactionType.CONCERN_SHAKE
        }

        if (celebrationOrDelightKeywords.any { lower.contains(it) } ||
            trimmed.endsWith("!") ||
            trimmed.contains("!!")
        ) {
            return AvatarReactionType.SURPRISED_DELIGHT
        }

        if (trimmed.contains("?") || questionPrefixes.any { lower.startsWith(it) }) {
            return AvatarReactionType.CURIOUS_LEAN
        }

        return AvatarReactionType.NOD_ACKNOWLEDGE
    }

    fun reactToTaskCompletion(
        success: Boolean,
        kind: TaskCompletionKind
    ): AvatarReactionEvent {
        return if (success) {
            AvatarReactionEvent(
                type = AvatarReactionType.CELEBRATE_TASK,
                badgeText = kind.defaultBadge
            )
        } else {
            AvatarReactionEvent(
                type = AvatarReactionType.CONCERN_SHAKE,
                badgeText = "Needs Attention"
            )
        }
    }
}
