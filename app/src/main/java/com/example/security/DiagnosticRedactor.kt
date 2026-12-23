package com.example.security

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Closed set of diagnostic action codes.
 * Diagnostic logs ONLY ever record (timestamp, action code, ok/fail) —
 * never chat text, memory content, journal entries, API keys, or tokens.
 */
enum class DiagnosticAction(val code: String) {
    CHAT_SEND("chat_send"),
    CHAT_CLEAR("chat_clear"),
    MEMORY_CREATE("memory_create"),
    MEMORY_UPDATE("memory_update"),
    MEMORY_DELETE("memory_delete"),
    JOURNAL_SAVE("journal_save"),
    JOURNAL_DELETE("journal_delete"),
    DOCUMENT_SAVE("document_save"),
    DOCUMENT_DELETE("document_delete"),
    DOCUMENT_READ("document_read"),
    SAF_EXPORT("saf_export"),
    SAF_IMPORT("saf_import"),
    PDF_EXPORT("pdf_export"),
    SETTINGS_SAVE("settings_save"),
    URL_REJECTED("url_rejected"),
    SENSOR_STATUS("sensor_status"),
    SENSOR_LOCATION("sensor_location"),
    SENSOR_SPEAK("sensor_speak"),
    SENSOR_CAMERA("sensor_camera"),
    AVATAR_UPDATE("avatar_update"),
    TOOL_CALL("tool_call"),
    PERPLEXITY_SEARCH("perplexity_search"),
    GITHUB_READ("github_read"),
    MCP_CALL("mcp_call"),
    SUPERMEMORY_CALL("supermemory_call"),
    GEMINI_NOTEBOOK_AI("gemini_notebook_ai"),
    NOTEBOOK_SAVE("notebook_save"),
    NOTEBOOK_DELETE("notebook_delete"),
    DISCORD_CONNECT("discord_connect"),
    DISCORD_DISCONNECT("discord_disconnect"),
    DISCORD_REPLY("discord_reply"),
    GROKBOT_OFFICE("grokbot_office"),
    AUDIO_TRANSCRIPTION_FALLBACK("audio_transcription_fallback");

    companion object {
        private val byCode = entries.associateBy { it.code }
        fun fromCodeOrNull(code: String): DiagnosticAction? = byCode[code]
    }
}

data class SafeDiagnosticRecord(
    val timestampMs: Long,
    val action: DiagnosticAction,
    val ok: Boolean,
) {
    fun toLogLine(): String {
        val ts = TIME_FORMATTER.format(Instant.ofEpochMilli(timestampMs))
        val status = if (ok) "OK" else "FAIL"
        return "$ts | ${action.code} | $status"
    }

    companion object {
        private val TIME_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
    }
}

object DiagnosticRedactor {

    private val secretPatterns = listOf(
        Regex("(?i)bearer\\s+[A-Za-z0-9._\\-+/=]+"),
        Regex("(?i)bot\\s+[A-Za-z0-9._\\-+/=]{16,}"),
        Regex("\\b[A-Za-z0-9_-]{24,28}\\.[A-Za-z0-9_-]{6}\\.[A-Za-z0-9_-]{27,}\\b"),
        Regex("\\bsk-[A-Za-z0-9_\\-]{8,}\\b"),
        Regex("\\bsk-or-v1-[A-Za-z0-9_\\-]{8,}\\b"),
        Regex("\\bpplx-[A-Za-z0-9_\\-]{8,}\\b"),
        Regex("\\bsm_[A-Za-z0-9_\\-]{8,}\\b"),
        Regex("\\bgh[pousr]_[A-Za-z0-9_]{12,}\\b"),
        Regex("\\bgithub_pat_[A-Za-z0-9_]{12,}\\b"),
        Regex("(?i)(api[_-]?key|token|secret|authorization)\\s*[:=]\\s*\\S+"),
    )

    /**
     * Produces a strict allowlisted diagnostic record. Any free-form input is ignored
     * so message, journal, memory, or key material can never enter the diagnostic log.
     */
    fun createSafeRecord(
        action: DiagnosticAction,
        ok: Boolean,
        timestampMs: Long = System.currentTimeMillis(),
    ): SafeDiagnosticRecord = SafeDiagnosticRecord(
        timestampMs = timestampMs,
        action = action,
        ok = ok,
    )

    /**
     * Redacts any secret-looking substrings if an error message is surfaced in transient UI state.
     */
    fun redactSecrets(input: String): String {
        var sanitized = input
        for (pattern in secretPatterns) {
            sanitized = pattern.replace(sanitized, "[REDACTED]")
        }
        return sanitized
    }

    /**
     * Masks an API key or bearer token for safe UI hints without exposing the secret.
     */
    fun maskSecret(secret: String): String {
        val trimmed = secret.trim()
        if (trimmed.isEmpty()) return "Not set"
        if (trimmed.length <= 6) return "••••••"
        return "••••••${trimmed.takeLast(4)}"
    }
}
