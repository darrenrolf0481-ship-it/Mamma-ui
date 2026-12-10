package com.example.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.security.GeneralSecurityException

data class AppSettings(
    val llmEndpointUrl: String = DEFAULT_LLM_ENDPOINT,
    val llmModelId: String = "",
    val llmApiKey: String = "",
    val loopbackEnabled: Boolean = false,
    val loopbackBaseUrl: String = DEFAULT_LOOPBACK_URL,
    val loopbackBearerToken: String = "",
    val includeMemoryContext: Boolean = true,
    val includeJournalContext: Boolean = true,
    val maxContextMemories: Int = DEFAULT_MAX_CONTEXT_MEMORIES,
    val sensorStatusEnabled: Boolean = false,
    val sensorLocationEnabled: Boolean = false,
    val sensorSpeechEnabled: Boolean = false,
    val sensorCameraEnabled: Boolean = false,
) {
    val isLlmReady: Boolean
        get() = EndpointValidator.validateLlmEndpoint(llmEndpointUrl) is UrlValidationResult.Valid &&
            llmModelId.isNotBlank() &&
            llmApiKey.isNotBlank()

    companion object {
        const val DEFAULT_LLM_ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"
        const val DEFAULT_LOOPBACK_URL = "http://127.0.0.1:8765"
        const val DEFAULT_MAX_CONTEXT_MEMORIES = 8
        const val MIN_CONTEXT_MEMORIES = 1
        const val MAX_CONTEXT_MEMORIES = 20
    }
}

/**
 * Storage abstraction over Android SharedPreferences so EncryptedSettingsManager can be
 * thoroughly unit tested on the JVM while production uses Android Security Crypto exclusively.
 */
interface EncryptedPreferencesBackend {
    fun getString(key: String, defaultValue: String): String
    fun getBoolean(key: String, defaultValue: Boolean): Boolean
    fun getInt(key: String, defaultValue: Int): Int
    fun editAll(block: EncryptedPreferencesEditor.() -> Unit)
    fun clearAll()
}

interface EncryptedPreferencesEditor {
    fun putString(key: String, value: String)
    fun putBoolean(key: String, value: Boolean)
    fun putInt(key: String, value: Int)
    fun remove(key: String)
}

private class SharedPreferencesBackend(
    private val prefs: SharedPreferences,
) : EncryptedPreferencesBackend {

    override fun getString(key: String, defaultValue: String): String =
        prefs.getString(key, defaultValue) ?: defaultValue

    override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
        prefs.getBoolean(key, defaultValue)

    override fun getInt(key: String, defaultValue: Int): Int =
        prefs.getInt(key, defaultValue)

    override fun editAll(block: EncryptedPreferencesEditor.() -> Unit) {
        val editor = prefs.edit()
        val wrapper = object : EncryptedPreferencesEditor {
            override fun putString(key: String, value: String) {
                editor.putString(key, value)
            }

            override fun putBoolean(key: String, value: Boolean) {
                editor.putBoolean(key, value)
            }

            override fun putInt(key: String, value: Int) {
                editor.putInt(key, value)
            }

            override fun remove(key: String) {
                editor.remove(key)
            }
        }
        wrapper.block()
        editor.apply()
    }

    override fun clearAll() {
        prefs.edit().clear().apply()
    }
}

/**
 * Encrypted settings manager backed by Android Security Crypto (MasterKey AES256_GCM +
 * EncryptedSharedPreferences AES256_SIV keys / AES256_GCM values).
 *
 * Security invariants:
 * - Never falls back to plaintext SharedPreferences.
 * - Recovers from corrupted Keystore keysets by deleting and recreating the encrypted file.
 * - Never logs preference values, API keys, or bearer tokens.
 */
class EncryptedSettingsManager(
    private val backend: EncryptedPreferencesBackend,
    val isHardwareKeystoreBacked: Boolean = true,
) {
    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    fun current(): AppSettings = _settings.value

    fun save(updated: AppSettings) {
        val clampedCount = updated.maxContextMemories.coerceIn(
            AppSettings.MIN_CONTEXT_MEMORIES,
            AppSettings.MAX_CONTEXT_MEMORIES,
        )
        backend.editAll {
            putString(KEY_LLM_ENDPOINT, updated.llmEndpointUrl.trim())
            putString(KEY_LLM_MODEL, updated.llmModelId.trim())
            putString(KEY_LLM_API_KEY, updated.llmApiKey.trim())
            putBoolean(KEY_LOOPBACK_ENABLED, updated.loopbackEnabled)
            putString(KEY_LOOPBACK_URL, updated.loopbackBaseUrl.trim())
            putString(KEY_LOOPBACK_TOKEN, updated.loopbackBearerToken.trim())
            putBoolean(KEY_INCLUDE_MEMORY_CONTEXT, updated.includeMemoryContext)
            putBoolean(KEY_INCLUDE_JOURNAL_CONTEXT, updated.includeJournalContext)
            putInt(KEY_MAX_CONTEXT_MEMORIES, clampedCount)
            putBoolean(KEY_SENSOR_STATUS_ENABLED, updated.sensorStatusEnabled)
            putBoolean(KEY_SENSOR_LOCATION_ENABLED, updated.sensorLocationEnabled)
            putBoolean(KEY_SENSOR_SPEECH_ENABLED, updated.sensorSpeechEnabled)
            putBoolean(KEY_SENSOR_CAMERA_ENABLED, updated.sensorCameraEnabled)
        }
        _settings.value = readSettings()
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        save(transform(current()))
    }

    /**
     * Erases stored API key and loopback bearer token from encrypted storage while
     * preserving non-secret preferences.
     */
    fun clearSecrets() {
        backend.editAll {
            remove(KEY_LLM_API_KEY)
            remove(KEY_LOOPBACK_TOKEN)
        }
        _settings.value = readSettings()
    }

    /**
     * Clears all encrypted settings and restores clean defaults.
     */
    fun resetToDefaults() {
        backend.clearAll()
        _settings.value = readSettings()
    }

    private fun readSettings(): AppSettings = AppSettings(
        llmEndpointUrl = backend.getString(KEY_LLM_ENDPOINT, AppSettings.DEFAULT_LLM_ENDPOINT),
        llmModelId = backend.getString(KEY_LLM_MODEL, ""),
        llmApiKey = backend.getString(KEY_LLM_API_KEY, ""),
        loopbackEnabled = backend.getBoolean(KEY_LOOPBACK_ENABLED, false),
        loopbackBaseUrl = backend.getString(KEY_LOOPBACK_URL, AppSettings.DEFAULT_LOOPBACK_URL),
        loopbackBearerToken = backend.getString(KEY_LOOPBACK_TOKEN, ""),
        includeMemoryContext = backend.getBoolean(KEY_INCLUDE_MEMORY_CONTEXT, true),
        includeJournalContext = backend.getBoolean(KEY_INCLUDE_JOURNAL_CONTEXT, true),
        maxContextMemories = backend.getInt(
            KEY_MAX_CONTEXT_MEMORIES,
            AppSettings.DEFAULT_MAX_CONTEXT_MEMORIES,
        ).coerceIn(AppSettings.MIN_CONTEXT_MEMORIES, AppSettings.MAX_CONTEXT_MEMORIES),
        sensorStatusEnabled = backend.getBoolean(KEY_SENSOR_STATUS_ENABLED, false),
        sensorLocationEnabled = backend.getBoolean(KEY_SENSOR_LOCATION_ENABLED, false),
        sensorSpeechEnabled = backend.getBoolean(KEY_SENSOR_SPEECH_ENABLED, false),
        sensorCameraEnabled = backend.getBoolean(KEY_SENSOR_CAMERA_ENABLED, false),
    )

    companion object {
        const val PREFS_FILE_NAME = "mama_encrypted_settings"

        private const val KEY_LLM_ENDPOINT = "llm_endpoint_url"
        private const val KEY_LLM_MODEL = "llm_model_id"
        private const val KEY_LLM_API_KEY = "llm_api_key"
        private const val KEY_LOOPBACK_ENABLED = "loopback_enabled"
        private const val KEY_LOOPBACK_URL = "loopback_base_url"
        private const val KEY_LOOPBACK_TOKEN = "loopback_bearer_token"
        private const val KEY_INCLUDE_MEMORY_CONTEXT = "include_memory_context"
        private const val KEY_INCLUDE_JOURNAL_CONTEXT = "include_journal_context"
        private const val KEY_MAX_CONTEXT_MEMORIES = "max_context_memories"
        private const val KEY_SENSOR_STATUS_ENABLED = "sensor_status_enabled"
        private const val KEY_SENSOR_LOCATION_ENABLED = "sensor_location_enabled"
        private const val KEY_SENSOR_SPEECH_ENABLED = "sensor_speech_enabled"
        private const val KEY_SENSOR_CAMERA_ENABLED = "sensor_camera_enabled"

        fun create(context: Context): EncryptedSettingsManager {
            val appContext = context.applicationContext
            val encryptedPrefs = try {
                openEncryptedPrefs(appContext)
            } catch (_: GeneralSecurityException) {
                recoverCorruptedEncryptedPrefs(appContext)
            } catch (_: IOException) {
                recoverCorruptedEncryptedPrefs(appContext)
            }
            return EncryptedSettingsManager(
                backend = SharedPreferencesBackend(encryptedPrefs),
                isHardwareKeystoreBacked = true,
            )
        }

        private fun openEncryptedPrefs(context: Context): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            return EncryptedSharedPreferences.create(
                context,
                PREFS_FILE_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }

        /**
         * If the Keystore keyset becomes unreadable (for example, after device security reset),
         * remove only the broken encrypted file and recreate a new EncryptedSharedPreferences.
         * Never falls back to unencrypted SharedPreferences.
         */
        private fun recoverCorruptedEncryptedPrefs(context: Context): SharedPreferences {
            context.deleteSharedPreferences(PREFS_FILE_NAME)
            return openEncryptedPrefs(context)
        }
    }
}
