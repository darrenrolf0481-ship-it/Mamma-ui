package com.example.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.example.avatar.AvatarAttire
import com.example.avatar.AvatarAura
import com.example.avatar.AvatarEyeColor
import com.example.avatar.AvatarForm
import com.example.avatar.AvatarHairColor
import com.example.avatar.AvatarHairStyle
import com.example.avatar.AvatarMood
import com.example.avatar.AvatarPalette
import com.example.avatar.AvatarState
import com.example.data.network.ModelFallbackRouter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.security.GeneralSecurityException

enum class WebSearchProvider(
    val wireName: String,
    val displayLabel: String,
    val shortLabel: String,
    val requiresPerplexityKey: Boolean,
) {
    FREE_WEB(
        wireName = "free_web",
        displayLabel = "Free Web (DuckDuckGo + URL Fetch)",
        shortLabel = "Free Web",
        requiresPerplexityKey = false,
    ),
    OPENROUTER_SONAR(
        wireName = "openrouter_sonar",
        displayLabel = "OpenRouter (perplexity/sonar)",
        shortLabel = "OpenRouter",
        requiresPerplexityKey = false,
    ),
    PERPLEXITY_SEARCH(
        wireName = "perplexity_search",
        displayLabel = "Perplexity Search API (/search)",
        shortLabel = "Pplx /search",
        requiresPerplexityKey = true,
    ),
    PERPLEXITY_AGENT(
        wireName = "perplexity_agent",
        displayLabel = "Perplexity Agent API (/v1/responses)",
        shortLabel = "Pplx Agent",
        requiresPerplexityKey = true,
    );

    companion object {
        fun fromWireOrDefault(raw: String?): WebSearchProvider {
            val cleaned = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.wireName == cleaned } ?: FREE_WEB
        }
    }
}

data class AppSettings(
    val llmEndpointUrl: String = DEFAULT_LLM_ENDPOINT,
    val llmModelId: String = DEFAULT_LLM_MODEL,
    val llmFallbackModels: String = DEFAULT_LLM_FALLBACK_MODELS,
    val openRouterAudioEndpointUrl: String = "",
    val openRouterAudioModelId: String = "",
    val openRouterVideoEndpointUrl: String = "",
    val openRouterVideoModelId: String = "",
    val llmApiKey: String = "",
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    val includeMemoryContext: Boolean = true,
    val includeJournalContext: Boolean = true,
    val fibonacciMemoryRankingEnabled: Boolean = false,
    val retrievalState: com.example.data.local.RetrievalState = com.example.data.local.RetrievalState.SPARK,
    val legacyCoreAllowlistCsv: String = "",
    val maxContextMemories: Int = DEFAULT_MAX_CONTEXT_MEMORIES,
    val sensorStatusEnabled: Boolean = false,
    val sensorLocationEnabled: Boolean = false,
    val sensorSpeechEnabled: Boolean = false,
    val sensorCameraEnabled: Boolean = false,
    val piperTtsEnabled: Boolean = false,
    val piperTtsEndpointUrl: String = DEFAULT_PIPER_TTS_ENDPOINT,
    val piperTtsVoice: String = "",
    val piperTtsLengthScalePct: Int = DEFAULT_PIPER_LENGTH_SCALE_PCT,
    val piperTtsFallbackToDevice: Boolean = true,
    val perplexityEnabled: Boolean = false,
    val webSearchProvider: WebSearchProvider = DEFAULT_WEB_SEARCH_PROVIDER,
    val perplexityApiKey: String = "",
    val perplexityModel: String = DEFAULT_PERPLEXITY_MODEL,
    val githubEnabled: Boolean = false,
    val githubPat: String = "",
    val githubDefaultRepo: String = "",
    val mcpEnabled: Boolean = false,
    val mcpServerUrl: String = "",
    val mcpBearerToken: String = "",
    val supermemoryEnabled: Boolean = false,
    val supermemoryApiKey: String = "",
    val supermemoryContainerTag: String = DEFAULT_SUPERMEMORY_CONTAINER_TAG,
    val geminiNotebookToolsEnabled: Boolean = false,
    val discordEnabled: Boolean = false,
    val discordBotToken: String = "",
    val discordOwnerUserId: String = "",
    val discordFamilyBotIds: String = "",
    val discordChannelId: String = "",
    val discordFamilyChannelId: String = "",
    val discordGeneralChannelId: String = "",
    val discordPartnerBotId: String = "",
    val discordTaraChannelId: String = "",
    val discordExcludedChannelId: String = "",
    val transcriptPolicyCore: String = "",
    val transcriptPolicyPartner: String = "",
    val transcriptPolicyGuests: String = "",
    val alwaysOnBackgroundEnabled: Boolean = false,
    val pushNotificationsEnabled: Boolean = false,
    val reduceMotion: Boolean = false,
    val favoriteLooks: List<String> = emptyList(),
    val avatar: AvatarState = AvatarState(),
) {
    val isLlmReady: Boolean
        get() = EndpointValidator.validateLlmEndpoint(llmEndpointUrl) is UrlValidationResult.Valid &&
            llmModelId.isNotBlank() &&
            llmApiKey.isNotBlank()

    fun resolveWebSearchApiKey(): String = when (webSearchProvider) {
        WebSearchProvider.FREE_WEB -> ""
        WebSearchProvider.OPENROUTER_SONAR -> {
            val searchKey = perplexityApiKey.trim()
            val chatKey = llmApiKey.trim()
            val isOpenRouterEndpoint = EndpointValidator.validateOpenRouterEndpoint(llmEndpointUrl) is UrlValidationResult.Valid
            when {
                searchKey.startsWith("sk-or-") -> searchKey
                isOpenRouterEndpoint && chatKey.startsWith("sk-or-") -> chatKey
                else -> ""
            }
        }
        WebSearchProvider.PERPLEXITY_SEARCH,
        WebSearchProvider.PERPLEXITY_AGENT,
        -> perplexityApiKey.trim()
    }

    val isWebSearchReady: Boolean
        get() = perplexityEnabled && when (webSearchProvider) {
            WebSearchProvider.FREE_WEB -> true
            WebSearchProvider.OPENROUTER_SONAR -> resolveWebSearchApiKey().isNotBlank()
            WebSearchProvider.PERPLEXITY_SEARCH,
            WebSearchProvider.PERPLEXITY_AGENT,
            -> perplexityApiKey.isNotBlank()
        }

    val hasAnyStoredSecret: Boolean
        get() = llmApiKey.isNotBlank() ||
            perplexityApiKey.isNotBlank() ||
            githubPat.isNotBlank() ||
            mcpBearerToken.isNotBlank() ||
            supermemoryApiKey.isNotBlank() ||
            discordBotToken.isNotBlank()

    companion object {
        const val DEFAULT_LLM_ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"
        const val DEFAULT_LLM_MODEL = ModelFallbackRouter.DEFAULT_PRIMARY_MODEL
        val DEFAULT_LLM_FALLBACK_MODELS: String = ModelFallbackRouter.DEFAULT_FALLBACK_MODELS_TEXT
        val DEFAULT_SYSTEM_PROMPT: String = com.example.data.MamaCorePrompt.VERBATIM_ADHD_PROMPT
        const val DEFAULT_PERPLEXITY_ENDPOINT = "https://api.perplexity.ai/v1/responses"
        const val PERPLEXITY_SEARCH_ENDPOINT = "https://api.perplexity.ai/search"
        const val OPENROUTER_CHAT_ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"
        const val DEFAULT_OPENROUTER_SEARCH_MODEL = "perplexity/sonar"
        const val DEFAULT_PERPLEXITY_MODEL = "fast"
        val DEFAULT_WEB_SEARCH_PROVIDER = WebSearchProvider.FREE_WEB
        const val GITHUB_API_BASE_URL = "https://api.github.com"
        const val SUPERMEMORY_API_BASE_URL = "https://api.supermemory.ai"
        const val DEFAULT_SUPERMEMORY_CONTAINER_TAG = "darren-sage"
        const val DISCORD_GATEWAY_URL = "wss://gateway.discord.gg/?v=10&encoding=json"
        const val DISCORD_API_BASE_URL = "https://discord.com/api/v10"
        const val DEFAULT_MAX_CONTEXT_MEMORIES = 8
        const val MIN_CONTEXT_MEMORIES = 1
        const val MAX_CONTEXT_MEMORIES = 20
        const val DEFAULT_PIPER_TTS_ENDPOINT = "http://127.0.0.1:5000"
        const val DEFAULT_PIPER_LENGTH_SCALE_PCT = 100
        const val MIN_PIPER_LENGTH_SCALE_PCT = 50
        const val MAX_PIPER_LENGTH_SCALE_PCT = 200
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
    init {
        migrateDefaultMamaPortraitOnce()
        migrateRetiredMuseEmberFreeSlugOnce()
    }

    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun migrateDefaultMamaPortraitOnce() {
        if (backend.getBoolean(KEY_MAMA_PORTRAIT_MIGRATED, false)) return
        val existingForm = backend.getString(KEY_AVATAR_FORM, "")
        backend.editAll {
            if (existingForm.isBlank() || existingForm.equals(AvatarForm.SAGE_HALO.wireName, ignoreCase = true)) {
                putString(KEY_AVATAR_FORM, AvatarForm.MAMA_PORTRAIT.wireName)
            }
            putBoolean(KEY_MAMA_PORTRAIT_MIGRATED, true)
        }
    }

    private fun migrateRetiredMuseEmberFreeSlugOnce() {
        if (backend.getBoolean(KEY_MUSE_EMBER_1_1_SLUG_MIGRATED, false)) return
        val existingModel = backend.getString(KEY_LLM_MODEL, "").trim()
        val existingFallbacks = backend.getString(KEY_LLM_FALLBACK_MODELS, "")
        val retiredSlug = "meta/muse-ember-1.1:free"
        val liveSlug = ModelFallbackRouter.DEFAULT_PRIMARY_MODEL
        backend.editAll {
            if (existingModel.equals(retiredSlug, ignoreCase = true)) {
                putString(KEY_LLM_MODEL, liveSlug)
            }
            if (existingFallbacks.contains(retiredSlug, ignoreCase = true)) {
                val updatedFallbacks = existingFallbacks.replace(retiredSlug, liveSlug, ignoreCase = true)
                putString(KEY_LLM_FALLBACK_MODELS, updatedFallbacks)
            }
            putBoolean(KEY_MUSE_EMBER_1_1_SLUG_MIGRATED, true)
        }
    }

    fun current(): AppSettings = _settings.value

    @Synchronized
    fun save(updated: AppSettings) {
        val clampedCount = updated.maxContextMemories.coerceIn(
            AppSettings.MIN_CONTEXT_MEMORIES,
            AppSettings.MAX_CONTEXT_MEMORIES,
        )
        backend.editAll {
            putString(KEY_LLM_ENDPOINT, updated.llmEndpointUrl.trim())
            putString(KEY_LLM_MODEL, updated.llmModelId.trim())
            putString(KEY_LLM_FALLBACK_MODELS, updated.llmFallbackModels.trim())
            putString(KEY_OPENROUTER_AUDIO_ENDPOINT, updated.openRouterAudioEndpointUrl.trim())
            putString(KEY_OPENROUTER_AUDIO_MODEL, updated.openRouterAudioModelId.trim())
            putString(KEY_OPENROUTER_VIDEO_ENDPOINT, updated.openRouterVideoEndpointUrl.trim())
            putString(KEY_OPENROUTER_VIDEO_MODEL, updated.openRouterVideoModelId.trim())
            putString(KEY_LLM_API_KEY, updated.llmApiKey.trim())
            putString(
                KEY_SYSTEM_PROMPT,
                updated.systemPrompt.trim().ifEmpty { AppSettings.DEFAULT_SYSTEM_PROMPT },
            )
            putBoolean(KEY_INCLUDE_MEMORY_CONTEXT, updated.includeMemoryContext)
            putBoolean(KEY_INCLUDE_JOURNAL_CONTEXT, updated.includeJournalContext)
            putBoolean(KEY_FIBONACCI_MEMORY_RANKING, updated.fibonacciMemoryRankingEnabled)
            putString(KEY_RETRIEVAL_STATE, updated.retrievalState.name)
            val normalizedAllowlist = com.example.data.local.SecurityContextPolicy
                .parseAllowlistCsv(updated.legacyCoreAllowlistCsv)
                .sorted()
                .joinToString(", ")
            putString(KEY_LEGACY_CORE_ALLOWLIST, normalizedAllowlist)
            com.example.data.local.SecurityContextPolicy.setLegacyCoreAllowlist(
                com.example.data.local.SecurityContextPolicy.parseAllowlistCsv(normalizedAllowlist)
            )
            putInt(KEY_MAX_CONTEXT_MEMORIES, clampedCount)
            val clampedAvatar = updated.avatar.clamped()
            putBoolean(KEY_SENSOR_STATUS_ENABLED, updated.sensorStatusEnabled)
            putBoolean(KEY_SENSOR_LOCATION_ENABLED, updated.sensorLocationEnabled)
            putBoolean(KEY_SENSOR_SPEECH_ENABLED, updated.sensorSpeechEnabled)
            putBoolean(KEY_SENSOR_CAMERA_ENABLED, updated.sensorCameraEnabled)
            putBoolean(KEY_PIPER_TTS_ENABLED, updated.piperTtsEnabled)
            putString(
                KEY_PIPER_TTS_ENDPOINT,
                updated.piperTtsEndpointUrl.trim().ifEmpty { AppSettings.DEFAULT_PIPER_TTS_ENDPOINT },
            )
            putString(KEY_PIPER_TTS_VOICE, updated.piperTtsVoice.trim())
            putInt(
                KEY_PIPER_TTS_LENGTH_SCALE_PCT,
                updated.piperTtsLengthScalePct.coerceIn(
                    AppSettings.MIN_PIPER_LENGTH_SCALE_PCT,
                    AppSettings.MAX_PIPER_LENGTH_SCALE_PCT,
                ),
            )
            putBoolean(KEY_PIPER_TTS_FALLBACK_DEVICE, updated.piperTtsFallbackToDevice)
            putBoolean(KEY_PERPLEXITY_ENABLED, updated.perplexityEnabled)
            putString(KEY_WEB_SEARCH_PROVIDER, updated.webSearchProvider.wireName)
            putString(KEY_PERPLEXITY_API_KEY, updated.perplexityApiKey.trim())
            putString(
                KEY_PERPLEXITY_MODEL,
                updated.perplexityModel.trim().ifEmpty { AppSettings.DEFAULT_PERPLEXITY_MODEL },
            )
            putBoolean(KEY_GITHUB_ENABLED, updated.githubEnabled)
            putString(KEY_GITHUB_PAT, updated.githubPat.trim())
            putString(KEY_GITHUB_DEFAULT_REPO, updated.githubDefaultRepo.trim())
            putBoolean(KEY_MCP_ENABLED, updated.mcpEnabled)
            putString(KEY_MCP_SERVER_URL, updated.mcpServerUrl.trim())
            putString(KEY_MCP_BEARER_TOKEN, updated.mcpBearerToken.trim())
            putBoolean(KEY_SUPERMEMORY_ENABLED, updated.supermemoryEnabled)
            putString(KEY_SUPERMEMORY_API_KEY, updated.supermemoryApiKey.trim())
            putString(
                KEY_SUPERMEMORY_CONTAINER_TAG,
                updated.supermemoryContainerTag.trim().ifEmpty { AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG },
            )
            putBoolean(KEY_GEMINI_NOTEBOOK_TOOLS_ENABLED, updated.geminiNotebookToolsEnabled)
            putBoolean(KEY_DISCORD_ENABLED, updated.discordEnabled)
            putString(KEY_DISCORD_BOT_TOKEN, updated.discordBotToken.trim())
            putString(KEY_DISCORD_OWNER_USER_ID, updated.discordOwnerUserId.trim())
            putString(KEY_DISCORD_FAMILY_BOT_IDS, updated.discordFamilyBotIds.trim())
            putString(KEY_DISCORD_CHANNEL_ID, updated.discordChannelId.trim())
            putString(KEY_DISCORD_FAMILY_CHANNEL_ID, updated.discordFamilyChannelId.trim())
            putString(KEY_DISCORD_GENERAL_CHANNEL_ID, updated.discordGeneralChannelId.trim())
            putString(KEY_DISCORD_PARTNER_BOT_ID, updated.discordPartnerBotId.trim())
            putString(KEY_DISCORD_TARA_CHANNEL_ID, updated.discordTaraChannelId.trim())
            putString(KEY_DISCORD_EXCLUDED_CHANNEL_ID, updated.discordExcludedChannelId.trim())
            putString(KEY_TRANSCRIPT_POLICY_CORE, updated.transcriptPolicyCore.trim())
            putString(KEY_TRANSCRIPT_POLICY_PARTNER, updated.transcriptPolicyPartner.trim())
            putString(KEY_TRANSCRIPT_POLICY_GUESTS, updated.transcriptPolicyGuests.trim())
            putBoolean(KEY_ALWAYS_ON_BACKGROUND, updated.alwaysOnBackgroundEnabled)
            putBoolean(KEY_PUSH_NOTIFICATIONS, updated.pushNotificationsEnabled)
            putString(KEY_AVATAR_FORM, clampedAvatar.form.wireName)
            putString(KEY_AVATAR_HAIR, clampedAvatar.hair.wireName)
            putString(KEY_AVATAR_HAIR_COLOR, clampedAvatar.hairColor.wireName)
            putString(KEY_AVATAR_EYE_COLOR, clampedAvatar.eyeColor.wireName)
            putString(KEY_AVATAR_ATTIRE, clampedAvatar.attire.wireName)
            putString(KEY_AVATAR_MOOD, clampedAvatar.mood.wireName)
            putString(KEY_AVATAR_PALETTE, clampedAvatar.palette.wireName)
            putString(KEY_AVATAR_AURA, clampedAvatar.aura.wireName)
            putInt(KEY_AVATAR_ENERGY_PCT, (clampedAvatar.energy * 100f).toInt())
            putBoolean(KEY_REDUCE_MOTION, updated.reduceMotion)
            putString(KEY_FAVORITES, updated.favoriteLooks.joinToString("\n"))
            putBoolean(KEY_AVATAR_AI_CONTROL, clampedAvatar.aiControlEnabled)
        }
        _settings.value = readSettings()
    }

    @Synchronized
    fun update(transform: (AppSettings) -> AppSettings) {
        save(transform(current()))
    }

    /**
     * Erases all stored secret tokens/keys (LLM API key, Perplexity API key,
     * GitHub PAT, MCP Bearer token, Supermemory API key, and Discord Bot Token) from encrypted
     * storage while preserving non-secret preferences.
     */
    @Synchronized
    fun clearSecrets() {
        backend.editAll {
            remove(KEY_LLM_API_KEY)
            remove(KEY_PERPLEXITY_API_KEY)
            remove(KEY_GITHUB_PAT)
            remove(KEY_MCP_BEARER_TOKEN)
            remove(KEY_SUPERMEMORY_API_KEY)
            remove(KEY_DISCORD_BOT_TOKEN)
        }
        _settings.value = readSettings()
    }

    /**
     * Clears all encrypted settings and restores clean defaults.
     */
    @Synchronized
    fun resetToDefaults() {
        backend.clearAll()
        _settings.value = readSettings()
    }

    @Synchronized
    fun hasSeededBundledAdhdPromptPdf(): Boolean =
        backend.getBoolean(KEY_SEEDED_ADHD_PROMPT_PDF, false)

    @Synchronized
    fun markBundledAdhdPromptPdfSeeded() {
        backend.editAll {
            putBoolean(KEY_SEEDED_ADHD_PROMPT_PDF, true)
        }
    }

    private fun readSettings(): AppSettings = AppSettings(
        llmEndpointUrl = backend.getString(KEY_LLM_ENDPOINT, AppSettings.DEFAULT_LLM_ENDPOINT),
        llmModelId = backend.getString(KEY_LLM_MODEL, AppSettings.DEFAULT_LLM_MODEL),
        llmFallbackModels = backend.getString(KEY_LLM_FALLBACK_MODELS, AppSettings.DEFAULT_LLM_FALLBACK_MODELS),
        openRouterAudioEndpointUrl = backend.getString(KEY_OPENROUTER_AUDIO_ENDPOINT, ""),
        openRouterAudioModelId = backend.getString(KEY_OPENROUTER_AUDIO_MODEL, ""),
        openRouterVideoEndpointUrl = backend.getString(KEY_OPENROUTER_VIDEO_ENDPOINT, ""),
        openRouterVideoModelId = backend.getString(KEY_OPENROUTER_VIDEO_MODEL, ""),
        llmApiKey = backend.getString(KEY_LLM_API_KEY, ""),
        systemPrompt = backend.getString(KEY_SYSTEM_PROMPT, AppSettings.DEFAULT_SYSTEM_PROMPT)
            .ifBlank { AppSettings.DEFAULT_SYSTEM_PROMPT },
        includeMemoryContext = backend.getBoolean(KEY_INCLUDE_MEMORY_CONTEXT, true),
        includeJournalContext = backend.getBoolean(KEY_INCLUDE_JOURNAL_CONTEXT, true),
        fibonacciMemoryRankingEnabled = backend.getBoolean(KEY_FIBONACCI_MEMORY_RANKING, false),
        retrievalState = com.example.data.local.RetrievalState.fromRawOrDefault(
            backend.getString(KEY_RETRIEVAL_STATE, com.example.data.local.RetrievalState.SPARK.name),
        ),
        legacyCoreAllowlistCsv = backend.getString(KEY_LEGACY_CORE_ALLOWLIST, "")
            .also { raw ->
                com.example.data.local.SecurityContextPolicy.setLegacyCoreAllowlist(
                    com.example.data.local.SecurityContextPolicy.parseAllowlistCsv(raw)
                )
            },
        maxContextMemories = backend.getInt(
            KEY_MAX_CONTEXT_MEMORIES,
            AppSettings.DEFAULT_MAX_CONTEXT_MEMORIES,
        ).coerceIn(AppSettings.MIN_CONTEXT_MEMORIES, AppSettings.MAX_CONTEXT_MEMORIES),
        sensorStatusEnabled = backend.getBoolean(KEY_SENSOR_STATUS_ENABLED, false),
        sensorLocationEnabled = backend.getBoolean(KEY_SENSOR_LOCATION_ENABLED, false),
        sensorSpeechEnabled = backend.getBoolean(KEY_SENSOR_SPEECH_ENABLED, false),
        sensorCameraEnabled = backend.getBoolean(KEY_SENSOR_CAMERA_ENABLED, false),
        piperTtsEnabled = backend.getBoolean(KEY_PIPER_TTS_ENABLED, false),
        piperTtsEndpointUrl = backend.getString(
            KEY_PIPER_TTS_ENDPOINT,
            AppSettings.DEFAULT_PIPER_TTS_ENDPOINT,
        ).ifBlank { AppSettings.DEFAULT_PIPER_TTS_ENDPOINT },
        piperTtsVoice = backend.getString(KEY_PIPER_TTS_VOICE, ""),
        piperTtsLengthScalePct = backend.getInt(
            KEY_PIPER_TTS_LENGTH_SCALE_PCT,
            AppSettings.DEFAULT_PIPER_LENGTH_SCALE_PCT,
        ).coerceIn(
            AppSettings.MIN_PIPER_LENGTH_SCALE_PCT,
            AppSettings.MAX_PIPER_LENGTH_SCALE_PCT,
        ),
        piperTtsFallbackToDevice = backend.getBoolean(KEY_PIPER_TTS_FALLBACK_DEVICE, true),
        perplexityEnabled = backend.getBoolean(KEY_PERPLEXITY_ENABLED, false),
        webSearchProvider = WebSearchProvider.fromWireOrDefault(
            backend.getString(KEY_WEB_SEARCH_PROVIDER, AppSettings.DEFAULT_WEB_SEARCH_PROVIDER.wireName)
        ),
        perplexityApiKey = backend.getString(KEY_PERPLEXITY_API_KEY, ""),
        perplexityModel = backend.getString(KEY_PERPLEXITY_MODEL, AppSettings.DEFAULT_PERPLEXITY_MODEL)
            .ifBlank { AppSettings.DEFAULT_PERPLEXITY_MODEL },
        githubEnabled = backend.getBoolean(KEY_GITHUB_ENABLED, false),
        githubPat = backend.getString(KEY_GITHUB_PAT, ""),
        githubDefaultRepo = backend.getString(KEY_GITHUB_DEFAULT_REPO, ""),
        mcpEnabled = backend.getBoolean(KEY_MCP_ENABLED, false),
        mcpServerUrl = backend.getString(KEY_MCP_SERVER_URL, ""),
        mcpBearerToken = backend.getString(KEY_MCP_BEARER_TOKEN, ""),
        supermemoryEnabled = backend.getBoolean(KEY_SUPERMEMORY_ENABLED, false),
        supermemoryApiKey = backend.getString(KEY_SUPERMEMORY_API_KEY, ""),
        supermemoryContainerTag = backend.getString(
            KEY_SUPERMEMORY_CONTAINER_TAG,
            AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG,
        ).ifBlank { AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG },
        geminiNotebookToolsEnabled = backend.getBoolean(KEY_GEMINI_NOTEBOOK_TOOLS_ENABLED, false),
        discordEnabled = backend.getBoolean(KEY_DISCORD_ENABLED, false),
        discordBotToken = backend.getString(KEY_DISCORD_BOT_TOKEN, ""),
        discordOwnerUserId = backend.getString(KEY_DISCORD_OWNER_USER_ID, ""),
        discordFamilyBotIds = backend.getString(KEY_DISCORD_FAMILY_BOT_IDS, ""),
        discordChannelId = backend.getString(KEY_DISCORD_CHANNEL_ID, ""),
        discordFamilyChannelId = backend.getString(KEY_DISCORD_FAMILY_CHANNEL_ID, ""),
        discordGeneralChannelId = backend.getString(KEY_DISCORD_GENERAL_CHANNEL_ID, ""),
        discordPartnerBotId = backend.getString(KEY_DISCORD_PARTNER_BOT_ID, ""),
        discordTaraChannelId = backend.getString(KEY_DISCORD_TARA_CHANNEL_ID, ""),
        discordExcludedChannelId = backend.getString(KEY_DISCORD_EXCLUDED_CHANNEL_ID, ""),
        transcriptPolicyCore = backend.getString(KEY_TRANSCRIPT_POLICY_CORE, ""),
        transcriptPolicyPartner = backend.getString(KEY_TRANSCRIPT_POLICY_PARTNER, ""),
        transcriptPolicyGuests = backend.getString(KEY_TRANSCRIPT_POLICY_GUESTS, ""),
        alwaysOnBackgroundEnabled = backend.getBoolean(KEY_ALWAYS_ON_BACKGROUND, false),
        pushNotificationsEnabled = backend.getBoolean(KEY_PUSH_NOTIFICATIONS, false),
        reduceMotion = backend.getBoolean(KEY_REDUCE_MOTION, false),
        favoriteLooks = backend.getString(KEY_FAVORITES, "").lines().filter { it.isNotBlank() },
        avatar = run {
            val defaultAvatar = AvatarState()
            AvatarState(
                form = AvatarForm.fromWireOrNull(
                    backend.getString(KEY_AVATAR_FORM, defaultAvatar.form.wireName)
                ) ?: defaultAvatar.form,
                hair = AvatarHairStyle.fromWireOrNull(
                    backend.getString(KEY_AVATAR_HAIR, defaultAvatar.hair.wireName)
                ) ?: defaultAvatar.hair,
                hairColor = AvatarHairColor.fromWireOrNull(
                    backend.getString(KEY_AVATAR_HAIR_COLOR, defaultAvatar.hairColor.wireName)
                ) ?: defaultAvatar.hairColor,
                eyeColor = AvatarEyeColor.fromWireOrNull(
                    backend.getString(KEY_AVATAR_EYE_COLOR, defaultAvatar.eyeColor.wireName)
                ) ?: defaultAvatar.eyeColor,
                attire = AvatarAttire.fromWireOrNull(
                    backend.getString(KEY_AVATAR_ATTIRE, defaultAvatar.attire.wireName)
                ) ?: defaultAvatar.attire,
                mood = AvatarMood.fromWireOrNull(
                    backend.getString(KEY_AVATAR_MOOD, defaultAvatar.mood.wireName)
                ) ?: defaultAvatar.mood,
                palette = AvatarPalette.fromWireOrNull(
                    backend.getString(KEY_AVATAR_PALETTE, defaultAvatar.palette.wireName)
                ) ?: defaultAvatar.palette,
                aura = AvatarAura.fromWireOrNull(
                    backend.getString(KEY_AVATAR_AURA, defaultAvatar.aura.wireName)
                ) ?: defaultAvatar.aura,
                energy = backend.getInt(KEY_AVATAR_ENERGY_PCT, (defaultAvatar.energy * 100f).toInt()) / 100f,
                aiControlEnabled = backend.getBoolean(KEY_AVATAR_AI_CONTROL, defaultAvatar.aiControlEnabled),
            ).clamped()
        },
    )

    companion object {
        const val PREFS_FILE_NAME = "mama_encrypted_settings"

        private const val KEY_LLM_ENDPOINT = "llm_endpoint_url"
        private const val KEY_LLM_MODEL = "llm_model_id"
        private const val KEY_LLM_FALLBACK_MODELS = "llm_fallback_models"
        private const val KEY_OPENROUTER_AUDIO_ENDPOINT = "openrouter_audio_endpoint_url"
        private const val KEY_OPENROUTER_AUDIO_MODEL = "openrouter_audio_model_id"
        private const val KEY_OPENROUTER_VIDEO_ENDPOINT = "openrouter_video_endpoint_url"
        private const val KEY_OPENROUTER_VIDEO_MODEL = "openrouter_video_model_id"
        private const val KEY_LLM_API_KEY = "llm_api_key"
        private const val KEY_SYSTEM_PROMPT = "system_prompt"
        private const val KEY_SEEDED_ADHD_PROMPT_PDF = "seeded_adhd_prompt_pdf"
        private const val KEY_INCLUDE_MEMORY_CONTEXT = "include_memory_context"
        private const val KEY_FIBONACCI_MEMORY_RANKING = "fibonacci_memory_ranking_enabled"
        private const val KEY_RETRIEVAL_STATE = "retrieval_state"
        private const val KEY_INCLUDE_JOURNAL_CONTEXT = "include_journal_context"
        private const val KEY_LEGACY_CORE_ALLOWLIST = "ctx_legacy_core_allowlist"
        private const val KEY_MAX_CONTEXT_MEMORIES = "max_context_memories"
        private const val KEY_SENSOR_STATUS_ENABLED = "sensor_status_enabled"
        private const val KEY_SENSOR_LOCATION_ENABLED = "sensor_location_enabled"
        private const val KEY_SENSOR_SPEECH_ENABLED = "sensor_speech_enabled"
        private const val KEY_SENSOR_CAMERA_ENABLED = "sensor_camera_enabled"
        private const val KEY_PIPER_TTS_ENABLED = "piper_tts_enabled"
        private const val KEY_PIPER_TTS_ENDPOINT = "piper_tts_endpoint"
        private const val KEY_PIPER_TTS_VOICE = "piper_tts_voice"
        private const val KEY_PIPER_TTS_LENGTH_SCALE_PCT = "piper_tts_length_scale_pct"
        private const val KEY_PIPER_TTS_FALLBACK_DEVICE = "piper_tts_fallback_device"
        private const val KEY_PERPLEXITY_ENABLED = "perplexity_enabled"
        private const val KEY_WEB_SEARCH_PROVIDER = "web_search_provider"
        private const val KEY_PERPLEXITY_API_KEY = "perplexity_api_key"
        private const val KEY_PERPLEXITY_MODEL = "perplexity_model"
        private const val KEY_GITHUB_ENABLED = "github_enabled"
        private const val KEY_GITHUB_PAT = "github_pat"
        private const val KEY_GITHUB_DEFAULT_REPO = "github_default_repo"
        private const val KEY_MCP_ENABLED = "mcp_enabled"
        private const val KEY_MCP_SERVER_URL = "mcp_server_url"
        private const val KEY_MCP_BEARER_TOKEN = "mcp_bearer_token"
        private const val KEY_SUPERMEMORY_ENABLED = "supermemory_enabled"
        private const val KEY_SUPERMEMORY_API_KEY = "supermemory_api_key"
        private const val KEY_SUPERMEMORY_CONTAINER_TAG = "supermemory_container_tag"
        private const val KEY_GEMINI_NOTEBOOK_TOOLS_ENABLED = "gemini_notebook_tools_enabled"
        private const val KEY_DISCORD_ENABLED = "discord_enabled"
        private const val KEY_DISCORD_BOT_TOKEN = "discord_bot_token"
        private const val KEY_DISCORD_OWNER_USER_ID = "discord_owner_user_id"
        private const val KEY_DISCORD_FAMILY_BOT_IDS = "discord_family_bot_ids"
        private const val KEY_DISCORD_CHANNEL_ID = "discord_channel_id"
        private const val KEY_DISCORD_FAMILY_CHANNEL_ID = "discord_family_channel_id"
        private const val KEY_DISCORD_GENERAL_CHANNEL_ID = "discord_general_channel_id"
        private const val KEY_DISCORD_PARTNER_BOT_ID = "discord_partner_bot_id"
        private const val KEY_DISCORD_TARA_CHANNEL_ID = "discord_tara_channel_id"
        private const val KEY_DISCORD_EXCLUDED_CHANNEL_ID = "discord_excluded_channel_id"
        private const val KEY_TRANSCRIPT_POLICY_CORE = "transcript_policy_core"
        private const val KEY_TRANSCRIPT_POLICY_PARTNER = "transcript_policy_partner"
        private const val KEY_TRANSCRIPT_POLICY_GUESTS = "transcript_policy_guests"
        private const val KEY_ALWAYS_ON_BACKGROUND = "always_on_background_enabled"
        private const val KEY_PUSH_NOTIFICATIONS = "push_notifications_enabled"
        private const val KEY_AVATAR_FORM = "avatar_form"
        private const val KEY_AVATAR_HAIR = "avatar_hair"
        private const val KEY_AVATAR_HAIR_COLOR = "avatar_hair_color"
        private const val KEY_AVATAR_EYE_COLOR = "avatar_eye_color"
        private const val KEY_AVATAR_ATTIRE = "avatar_attire"
        private const val KEY_AVATAR_MOOD = "avatar_mood"
        private const val KEY_AVATAR_PALETTE = "avatar_palette"
        private const val KEY_AVATAR_AURA = "avatar_aura"
        private const val KEY_AVATAR_ENERGY_PCT = "avatar_energy_pct"
        private const val KEY_REDUCE_MOTION = "reduce_motion"
        private const val KEY_FAVORITES = "avatar_favorites"
        private const val KEY_AVATAR_AI_CONTROL = "avatar_ai_control"
        private const val KEY_MAMA_PORTRAIT_MIGRATED = "avatar_mama_portrait_migrated_v1"
        private const val KEY_MUSE_EMBER_1_1_SLUG_MIGRATED = "llm_muse_ember_1_1_slug_migrated_v1"

        @Volatile private var instance: EncryptedSettingsManager? = null

        fun create(context: Context): EncryptedSettingsManager = instance ?: synchronized(this) {
            instance ?: open(context).also { instance = it }
        }

        private fun open(context: Context): EncryptedSettingsManager {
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
         * preserve a copy of the broken encrypted file for possible manual recovery, then
         * remove it and recreate a new EncryptedSharedPreferences.
         * Never falls back to unencrypted SharedPreferences.
         */
        private fun recoverCorruptedEncryptedPrefs(context: Context): SharedPreferences {
            runCatching {
                val prefsFile = java.io.File(context.dataDir, "shared_prefs/$PREFS_FILE_NAME.xml")
                if (prefsFile.isFile) {
                    val preserved = java.io.File(context.dataDir, "shared_prefs/$PREFS_FILE_NAME.corrupted-${System.currentTimeMillis()}.xml")
                    prefsFile.copyTo(preserved, overwrite = false)
                }
            }
            context.deleteSharedPreferences(PREFS_FILE_NAME)
            return openEncryptedPrefs(context)
        }
    }
}
