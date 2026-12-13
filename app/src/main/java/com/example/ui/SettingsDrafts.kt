package com.example.ui

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel

/** In-memory only, including keys and tokens. Each field follows its own saved value. */
class SettingsDrafts : ViewModel() {
    private class Field<T>(val saved: T, val state: MutableState<T>)
    private val fields = mutableMapOf<String, Field<*>>()

    @Suppress("UNCHECKED_CAST")
    fun <T> field(name: String, saved: T): MutableState<T> {
        val previous = fields[name]
        if (previous != null && previous.saved == saved) return previous.state as MutableState<T>
        val state = mutableStateOf(saved)
        fields[name] = Field(saved, state)
        return state
    }

    fun clearSecrets() {
        for (name in listOf("llmApiKey", "githubPat", "mcpBearerToken", "supermemoryApiKey",
                "perplexityApiKey", "discordBotToken")) {
            field(name, "").value = ""
            fields.remove(name)
        }
    }
}
