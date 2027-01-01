package com.example.discord

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DiscordConnectionState(val label: String) {
    DISCONNECTED("Disconnected"),
    CONNECTING("Connecting"),
    CONNECTED("Connected"),
    STOPPED("Stopped");

    val isActive: Boolean
        get() = this == CONNECTING || this == CONNECTED
}

/**
 * Process-scoped live state holder shared between [DiscordBridgeService] and Settings UI.
 * Holds only connection state enum — never stores tokens, usernames, or message content.
 */
object DiscordBridgeStateHolder {
    private val _state = MutableStateFlow(DiscordConnectionState.DISCONNECTED)
    val state: StateFlow<DiscordConnectionState> = _state.asStateFlow()

    fun update(newState: DiscordConnectionState) {
        _state.value = newState
    }
}
