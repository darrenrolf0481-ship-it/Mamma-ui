package com.example.discord

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

enum class DiscordConnectionState(val label: String) {
    DISCONNECTED("Disconnected"),
    CONNECTING("Connecting"),
    CONNECTED("Connected"),
    STOPPED("Stopped");

    val isActive: Boolean
        get() = this == CONNECTING || this == CONNECTED
}

/**
 * Strictly metadata-only diagnostic event for the live Discord bridge.
 * Never stores message contents, titles, bodies, usernames, attachment names, or credentials.
 */
data class DiscordDiagnosticEvent(
    val timestampMs: Long,
    val stage: String,
    val outcome: String,
    val channelTag: String = "-",
    val speakerTag: String = "-",
    val detail: String = "",
) {
    fun formattedTimeUtc(): String = TIME_FMT.format(Instant.ofEpochMilli(timestampMs))

    companion object {
        private val TIME_FMT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.UTC)

        fun maskId(raw: String?, isDm: Boolean = false): String {
            if (isDm) return "DM"
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return "-"
            return if (trimmed.length <= 4) "…$trimmed" else "…${trimmed.takeLast(4)}"
        }
    }
}

/**
 * Process-scoped live state holder shared between [DiscordBridgeService] and Settings UI.
 * Holds only connection state enum and bounded metadata-only diagnostic events.
 */
object DiscordBridgeStateHolder {
    private const val MAX_DIAGNOSTIC_EVENTS = 120

    private val _state = MutableStateFlow(DiscordConnectionState.DISCONNECTED)
    val state: StateFlow<DiscordConnectionState> = _state.asStateFlow()

    private val _diagnostics = MutableStateFlow<List<DiscordDiagnosticEvent>>(emptyList())
    val diagnostics: StateFlow<List<DiscordDiagnosticEvent>> = _diagnostics.asStateFlow()

    fun update(newState: DiscordConnectionState) {
        _state.value = newState
    }

    fun record(
        stage: String,
        outcome: String,
        channelId: String? = null,
        speakerId: String? = null,
        isDm: Boolean = false,
        detail: String = "",
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        val event = DiscordDiagnosticEvent(
            timestampMs = timestampMs,
            stage = stage,
            outcome = outcome,
            channelTag = DiscordDiagnosticEvent.maskId(channelId, isDm = isDm),
            speakerTag = DiscordDiagnosticEvent.maskId(speakerId),
            detail = detail.take(80),
        )
        synchronized(this) {
            val updated = (listOf(event) + _diagnostics.value).take(MAX_DIAGNOSTIC_EVENTS)
            _diagnostics.value = updated
        }
    }

    fun clearDiagnostics() {
        synchronized(this) {
            _diagnostics.value = emptyList()
        }
    }
}
