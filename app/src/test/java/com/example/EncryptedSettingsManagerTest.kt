package com.example

import com.example.avatar.AvatarAttire
import com.example.avatar.AvatarAura
import com.example.avatar.AvatarEyeColor
import com.example.avatar.AvatarForm
import com.example.avatar.AvatarHairColor
import com.example.avatar.AvatarHairStyle
import com.example.avatar.AvatarMood
import com.example.avatar.AvatarPalette
import com.example.avatar.AvatarState
import com.example.security.AppSettings
import com.example.security.EncryptedPreferencesBackend
import com.example.security.EncryptedPreferencesEditor
import com.example.security.EncryptedSettingsManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedSettingsManagerTest {
    @Test
    fun appearancePreferencesSurviveManagerRecreation() {
        val backend = InMemoryEncryptedBackend()
        val saved = AppSettings(reduceMotion = true, favoriteLooks = listOf("form=orb", "form=star"))
        EncryptedSettingsManager(backend).save(saved)
        val restored = EncryptedSettingsManager(backend).current()
        assertTrue(restored.reduceMotion)
        assertEquals(saved.favoriteLooks, restored.favoriteLooks)
    }


    private class InMemoryEncryptedBackend : EncryptedPreferencesBackend {
        private val store = mutableMapOf<String, Any>()

        override fun getString(key: String, defaultValue: String): String =
            store[key] as? String ?: defaultValue

        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            store[key] as? Boolean ?: defaultValue

        override fun getInt(key: String, defaultValue: Int): Int =
            store[key] as? Int ?: defaultValue

        override fun editAll(block: EncryptedPreferencesEditor.() -> Unit) {
            val pendingPuts = mutableMapOf<String, Any>()
            val pendingRemovals = mutableSetOf<String>()
            val editor = object : EncryptedPreferencesEditor {
                override fun putString(key: String, value: String) {
                    pendingPuts[key] = value
                    pendingRemovals.remove(key)
                }

                override fun putBoolean(key: String, value: Boolean) {
                    pendingPuts[key] = value
                    pendingRemovals.remove(key)
                }

                override fun putInt(key: String, value: Int) {
                    pendingPuts[key] = value
                    pendingRemovals.remove(key)
                }

                override fun remove(key: String) {
                    pendingRemovals.add(key)
                    pendingPuts.remove(key)
                }
            }
            editor.block()
            pendingRemovals.forEach { store.remove(it) }
            store.putAll(pendingPuts)
        }

        override fun clearAll() {
            store.clear()
        }
    }

    @Test
    fun savePersistsAcrossInstancesAndTrimsValues() {
        val backend = InMemoryEncryptedBackend()
        val manager = EncryptedSettingsManager(backend)

        assertFalse(manager.current().isLlmReady)
        assertEquals(AppSettings.DEFAULT_LLM_ENDPOINT, manager.current().llmEndpointUrl)
        assertEquals(AppSettings.DEFAULT_LLM_MODEL, manager.current().llmModelId)
        assertEquals(AppSettings.DEFAULT_LLM_FALLBACK_MODELS, manager.current().llmFallbackModels)

        manager.save(
            AppSettings(
                llmEndpointUrl = "  https://openrouter.ai/api/v1/chat/completions  ",
                llmModelId = "  test/model-1  ",
                llmFallbackModels = "  fallback/one\nfallback/two  ",
                llmApiKey = "  sk-test-12345678  ",
                includeMemoryContext = false,
                includeJournalContext = true,
                maxContextMemories = 99,
            )
        )

        val reloaded = EncryptedSettingsManager(backend).current()
        assertTrue(reloaded.isLlmReady)
        assertEquals("https://openrouter.ai/api/v1/chat/completions", reloaded.llmEndpointUrl)
        assertEquals("test/model-1", reloaded.llmModelId)
        assertEquals("fallback/one\nfallback/two", reloaded.llmFallbackModels)
        assertEquals("sk-test-12345678", reloaded.llmApiKey)
        assertFalse(reloaded.includeMemoryContext)
        assertTrue(reloaded.includeJournalContext)
        assertEquals(AppSettings.MAX_CONTEXT_MEMORIES, reloaded.maxContextMemories)
    }

    @Test
    fun clearSecretsRemovesOnlyApiKeyAndBearerToken() {
        val backend = InMemoryEncryptedBackend()
        val manager = EncryptedSettingsManager(backend)

        manager.save(
            AppSettings(
                llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
                llmModelId = "test/model-2",
                llmFallbackModels = "meta/muse-ember\nparticle-ai/particle-1:free",
                llmApiKey = "sk-secret-key",
                perplexityEnabled = true,
                perplexityApiKey = "pplx-secret-9999",
                perplexityModel = "sonar-pro",
                githubEnabled = true,
                githubPat = "ghp_secretpat1234567890",
                githubDefaultRepo = "octocat/hello-world",
                mcpEnabled = true,
                mcpServerUrl = "https://mcp.example.com/rpc",
                mcpBearerToken = "mcp-secret-token",
                supermemoryEnabled = true,
                supermemoryApiKey = "sm_secret_supermemory_key_99",
                supermemoryContainerTag = "work-notes",
                discordEnabled = true,
                discordBotToken = "discord-secret-bot-token",
                discordOwnerUserId = "100000000000000001",
                discordFamilyBotIds = "200000000000000002",
                discordChannelId = "500000000000000005",
                includeMemoryContext = false,
                includeJournalContext = false,
                maxContextMemories = 4,
            )
        )

        manager.clearSecrets()

        val afterClear = manager.settings.value
        assertEquals("", afterClear.llmApiKey)
        assertEquals("", afterClear.perplexityApiKey)
        assertEquals("", afterClear.githubPat)
        assertEquals("", afterClear.mcpBearerToken)
        assertEquals("", afterClear.supermemoryApiKey)
        assertEquals("", afterClear.discordBotToken)
        assertFalse(afterClear.hasAnyStoredSecret)
        assertFalse(afterClear.isLlmReady)
        assertEquals("test/model-2", afterClear.llmModelId)
        assertEquals("meta/muse-ember\nparticle-ai/particle-1:free", afterClear.llmFallbackModels)
        assertEquals("sonar-pro", afterClear.perplexityModel)
        assertEquals("octocat/hello-world", afterClear.githubDefaultRepo)
        assertEquals("https://mcp.example.com/rpc", afterClear.mcpServerUrl)
        assertEquals("work-notes", afterClear.supermemoryContainerTag)
        assertEquals("100000000000000001", afterClear.discordOwnerUserId)
        assertEquals("500000000000000005", afterClear.discordChannelId)
        assertFalse(afterClear.includeMemoryContext)
        assertEquals(4, afterClear.maxContextMemories)
    }

    @Test
    fun updateAndResetToDefaultsWorkReactively() {
        val backend = InMemoryEncryptedBackend()
        val manager = EncryptedSettingsManager(backend)

        // All 4 phone sensor switches AND all 3 v4 external tool switches must be OFF by default
        assertFalse(manager.current().sensorStatusEnabled)
        assertFalse(manager.current().sensorLocationEnabled)
        assertFalse(manager.current().sensorSpeechEnabled)
        assertFalse(manager.current().piperTtsEnabled)
        assertEquals(AppSettings.DEFAULT_PIPER_TTS_ENDPOINT, manager.current().piperTtsEndpointUrl)
        assertEquals("", manager.current().piperTtsVoice)
        assertEquals(AppSettings.DEFAULT_PIPER_LENGTH_SCALE_PCT, manager.current().piperTtsLengthScalePct)
        assertTrue(manager.current().piperTtsFallbackToDevice)
        assertFalse(manager.current().sensorCameraEnabled)
        assertFalse(manager.current().perplexityEnabled)
        assertFalse(manager.current().githubEnabled)
        assertFalse(manager.current().mcpEnabled)
        assertFalse(manager.current().supermemoryEnabled)
        assertFalse(manager.current().discordEnabled)
        assertEquals(AppSettings.DEFAULT_PERPLEXITY_MODEL, manager.current().perplexityModel)
        assertEquals(AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG, manager.current().supermemoryContainerTag)

        manager.update {
            it.copy(
                llmModelId = "custom/model",
                maxContextMemories = 0,
                sensorStatusEnabled = true,
                sensorSpeechEnabled = true,
                piperTtsEnabled = true,
                piperTtsEndpointUrl = "http://127.0.0.1:5000",
                piperTtsVoice = "en_US-amy-medium",
                piperTtsLengthScalePct = 115,
                piperTtsFallbackToDevice = false,
                avatar = AvatarState(
                    form = AvatarForm.HUMAN_CYBER,
                    hair = AvatarHairStyle.SPIKED,
                    hairColor = AvatarHairColor.AUBURN,
                    eyeColor = AvatarEyeColor.GREEN,
                    attire = AvatarAttire.JACKET,
                    mood = AvatarMood.HAPPY,
                    palette = AvatarPalette.ROSE,
                    aura = AvatarAura.ORBIT,
                    energy = 0.85f,
                    aiControlEnabled = false,
                ),
            )
        }
        val reloaded = EncryptedSettingsManager(backend).current()
        assertEquals("custom/model", reloaded.llmModelId)
        assertEquals(AppSettings.MIN_CONTEXT_MEMORIES, reloaded.maxContextMemories)
        assertTrue(reloaded.sensorStatusEnabled)
        assertTrue(reloaded.sensorSpeechEnabled)
        assertTrue(reloaded.piperTtsEnabled)
        assertEquals("http://127.0.0.1:5000", reloaded.piperTtsEndpointUrl)
        assertEquals("en_US-amy-medium", reloaded.piperTtsVoice)
        assertEquals(115, reloaded.piperTtsLengthScalePct)
        assertFalse(reloaded.piperTtsFallbackToDevice)
        assertFalse(reloaded.sensorLocationEnabled)
        assertFalse(reloaded.sensorCameraEnabled)
        assertEquals(AvatarForm.HUMAN_CYBER, reloaded.avatar.form)
        assertEquals(AvatarHairStyle.SPIKED, reloaded.avatar.hair)
        assertEquals(AvatarHairColor.AUBURN, reloaded.avatar.hairColor)
        assertEquals(AvatarEyeColor.GREEN, reloaded.avatar.eyeColor)
        assertEquals(AvatarAttire.JACKET, reloaded.avatar.attire)
        assertEquals(AvatarMood.HAPPY, reloaded.avatar.mood)
        assertEquals(AvatarPalette.ROSE, reloaded.avatar.palette)
        assertEquals(AvatarAura.ORBIT, reloaded.avatar.aura)
        assertEquals(0.85f, reloaded.avatar.energy, 0.001f)
        assertFalse(reloaded.avatar.aiControlEnabled)

        manager.resetToDefaults()
        assertEquals(AppSettings(), manager.settings.value)
    }

    @Test
    fun migratesRetiredMuseEmberFreeSlugOnceWithoutOverwritingCustomModels() {
        val legacyBackend = InMemoryEncryptedBackend()
        legacyBackend.editAll {
            putString("llm_model_id", "meta/muse-ember-1.1:free")
            putString("llm_fallback_models", "meta/muse-ember-1.1:free\nmeta/muse-ember")
        }
        val migrated = EncryptedSettingsManager(legacyBackend).current()
        assertEquals("meta/muse-ember-1.1", migrated.llmModelId)
        assertEquals("meta/muse-ember-1.1\nmeta/muse-ember", migrated.llmFallbackModels)

        // Custom user model must remain untouched
        val customBackend = InMemoryEncryptedBackend()
        customBackend.editAll {
            putString("llm_model_id", "custom/audio-model")
        }
        val custom = EncryptedSettingsManager(customBackend).current()
        assertEquals("custom/audio-model", custom.llmModelId)
    }
}
