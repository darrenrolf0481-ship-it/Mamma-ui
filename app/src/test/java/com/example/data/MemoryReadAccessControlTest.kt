package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.SafBackupManager
import com.example.data.local.AppDatabase
import com.example.data.local.MemoryEntity
import com.example.data.local.Provenance
import com.example.data.network.ChatCompletionGateway
import com.example.data.network.LlmTurnResponse
import com.example.data.network.OpenAiChatMessage
import com.example.data.network.OpenAiToolCall
import com.example.data.network.OpenAiToolCallFunction
import com.example.data.network.OpenAiToolDefinition
import com.example.security.AppSettings
import com.example.security.DiagnosticAction
import com.example.security.EncryptedPreferencesBackend
import com.example.security.EncryptedPreferencesEditor
import com.example.security.EncryptedSettingsManager
import com.example.sensors.PhoneSensorsManager
import com.example.tools.ToolCallingOrchestrator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MemoryReadAccessControlTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var settingsManager: EncryptedSettingsManager
    private lateinit var repository: CompanionRepository

    private val observerId = "discord-obs-123456789012345678-2026-12-28"
    private val secretMarker = "SYNTHETIC_PRIVATE_TRANSCRIPT_MARKER"

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settingsManager = EncryptedSettingsManager(InMemoryBackend())
        repository = CompanionRepository(
            database = db,
            settingsManager = settingsManager,
            safBackupManager = SafBackupManager(context),
            sensorsManager = PhoneSensorsManager(context),
            appContext = context,
        )
        db.memoryDao().upsert(
            MemoryEntity(
                id = observerId,
                title = "[SAGE-MAMA:SPIRITUAL-SOCIETY] Discord Observer Log — 2026-12-28 (#123456789012345678)",
                body = "Synthetic discussion containing $secretMarker.",
                tags = "discord-observer,sage-mama,spiritual-society",
                createdAt = 1000L,
                updatedAt = 1000L,
                provenance = Provenance.PRESENTED_UNVERIFIED.name,
            )
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun ownerPrivateWithMemoryContextEnabledCanReadTranscript() = runBlocking {
        settingsManager.save(AppSettings(includeMemoryContext = true))
        val env = repository.createToolExecutionEnvironment(
            audience = CompanionRepository.DiscordMemoryAudience.OWNER_PRIVATE,
        )

        val result = env.memoryRead(observerId, 0)
        assertTrue(result.contains(TranscriptRecall.LABEL))
        assertTrue(result.contains(secretMarker))
    }

    @Test
    fun unauthorizedAudienceCannotReadMemoryDirectlyOrViaOrchestrator() = runBlocking {
        val sharedSettings = AppSettings(
            llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
            llmModelId = "test/model",
            llmApiKey = "sk-test-12345678",
            includeMemoryContext = true,
            includeJournalContext = false,
            perplexityEnabled = false,
            githubEnabled = false,
            mcpEnabled = false,
            supermemoryEnabled = false,
        )
        settingsManager.save(sharedSettings)
        val env = repository.createToolExecutionEnvironment(
            audience = CompanionRepository.DiscordMemoryAudience.DISCORD_SHARED_CHANNEL,
        )

        val directResult = env.memoryRead(observerId, 0)
        assertEquals("Memory unavailable.", directResult)
        assertFalse(directResult.contains(secretMarker))

        val observedToolMessages = mutableListOf<OpenAiChatMessage>()
        val gateway = object : ChatCompletionGateway {
            private var turn = 0
            override suspend fun sendChatCompletionTurn(
                endpointUrl: String,
                modelId: String,
                apiKey: String,
                messages: List<OpenAiChatMessage>,
                tools: List<OpenAiToolDefinition>,
                attachedImageJpeg: ByteArray?,
            ): Result<LlmTurnResponse> {
                if (turn == 0) {
                    turn++
                    return Result.success(
                        LlmTurnResponse(
                            content = null,
                            toolCalls = listOf(
                                OpenAiToolCall(
                                    id = "mr-unauth",
                                    function = OpenAiToolCallFunction(
                                        ToolCallingOrchestrator.TOOL_MEMORY_READ,
                                        """{"id":"$observerId","offset":0}""",
                                    ),
                                ),
                            ),
                        )
                    )
                }
                observedToolMessages += messages.filter { it.role == "tool" }
                return Result.success(LlmTurnResponse(content = "Unavailable."))
            }
        }

        val orchestrator = ToolCallingOrchestrator(gateway = gateway, env = env)
        val result = orchestrator.runConversation(
            settings = sharedSettings,
            initialMessages = listOf(OpenAiChatMessage(role = "user", content = "Read private log")),
        )

        assertTrue(result.isSuccess)
        assertEquals(1, observedToolMessages.size)
        assertEquals("Memory unavailable.", observedToolMessages.first().content)
        assertFalse(observedToolMessages.first().content.orEmpty().contains(secretMarker))
        val logs = db.diagnosticLogDao().observeLatest100().first()
        assertTrue(logs.any { it.action == DiagnosticAction.TOOL_CALL.code && !it.ok })
    }

    @Test
    fun ownerPrivateCannotReadMemoryDirectlyWhenMemoryContextDisabled() = runBlocking {
        settingsManager.save(AppSettings(includeMemoryContext = false))
        val env = repository.createToolExecutionEnvironment(
            audience = CompanionRepository.DiscordMemoryAudience.OWNER_PRIVATE,
        )

        val directResult = env.memoryRead(observerId, 0)
        assertEquals("Memory unavailable.", directResult)
        assertFalse(directResult.contains(secretMarker))
    }

    private class InMemoryBackend : EncryptedPreferencesBackend {
        private val store = mutableMapOf<String, Any>()

        override fun getString(key: String, defaultValue: String): String =
            store[key] as? String ?: defaultValue

        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            store[key] as? Boolean ?: defaultValue

        override fun getInt(key: String, defaultValue: Int): Int =
            store[key] as? Int ?: defaultValue

        override fun editAll(block: EncryptedPreferencesEditor.() -> Unit) {
            val puts = mutableMapOf<String, Any>()
            val removals = mutableSetOf<String>()
            val editor = object : EncryptedPreferencesEditor {
                override fun putString(key: String, value: String) {
                    puts[key] = value
                    removals.remove(key)
                }

                override fun putBoolean(key: String, value: Boolean) {
                    puts[key] = value
                    removals.remove(key)
                }

                override fun putInt(key: String, value: Int) {
                    puts[key] = value
                    removals.remove(key)
                }

                override fun remove(key: String) {
                    removals.add(key)
                    puts.remove(key)
                }
            }
            editor.block()
            removals.forEach { store.remove(it) }
            store.putAll(puts)
        }

        override fun clearAll() {
            store.clear()
        }
    }
}
