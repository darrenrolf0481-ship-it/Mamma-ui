package com.example

import com.example.data.network.ChatCompletionGateway
import com.example.data.network.LlmClient
import com.example.data.network.LlmAttachment
import com.example.data.network.LlmAttachmentType
import com.example.data.network.LlmHttpException
import com.example.data.network.LlmTurnResponse
import com.example.data.network.OpenAiChatMessage
import com.example.data.network.OpenAiToolCall
import com.example.data.network.OpenAiToolCallFunction
import com.example.data.network.OpenAiToolDefinition
import com.example.security.AppSettings
import com.example.security.DiagnosticAction
import com.example.tools.McpDiscoveredTool
import com.example.tools.McpHttpClient
import com.example.tools.ToolCallingOrchestrator
import com.example.tools.ToolExecutionEnvironment
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolCallingOrchestratorTest {

    private class RecordingEnv : ToolExecutionEnvironment {
        val diagnostics = mutableListOf<Pair<DiagnosticAction, Boolean>>()
        var memorySearchCalls = 0
        var memoryReadCalls = 0
        var memorySaveCalls = 0
        val journalWrites = mutableListOf<Triple<String, String, String>>()
        var deviceStatusCalls = 0
        var locationCalls = 0
        var speakCalls = 0
        var perplexityCalls = 0
        var githubListCalls = 0
        var githubGetCalls = 0
        var mcpListCalls = 0
        var mcpCallCount = 0
        var supermemorySearchCalls = 0
        var supermemoryAddCalls = 0
        var transcribeAudioCalls = 0
        var transcribeAudioResult: Result<String> = Result.failure(UnsupportedOperationException("disabled"))
        var discoveredMcpTools: List<McpDiscoveredTool> = emptyList()

        override suspend fun transcribeAudio(audioBytes: ByteArray, mimeType: String): Result<String> {
            transcribeAudioCalls++
            return transcribeAudioResult
        }

        override suspend fun recordDiagnostic(action: DiagnosticAction, ok: Boolean) {
            diagnostics += action to ok
        }

        override suspend fun memorySearch(query: String, limit: Int): String {
            memorySearchCalls++
            return "Result for $query"
        }

        override suspend fun memoryRead(id: String, offset: Int): String {
            memoryReadCalls++
            return "SYNTHETIC_TRANSCRIPT for $id@$offset"
        }

        val documentReadCalls = mutableListOf<Triple<String, Int, Int>>()
        val documentReadPageRanges = mutableListOf<Pair<Int?, Int?>>()

        override suspend fun documentRead(
            idOrName: String,
            offset: Int,
            maxChars: Int,
            startPage: Int?,
            endPage: Int?,
        ): String {
            documentReadCalls += Triple(idOrName, offset, maxChars)
            documentReadPageRanges += (startPage to endPage)
            return "Doc $idOrName [$offset..+${maxChars}]"
        }

        override suspend fun memorySave(title: String, body: String, tags: String, pinned: Boolean): String {
            memorySaveCalls++
            return "Saved '$title'"
        }

        override suspend fun journalRead(date: String?, limit: Int): String =
            "2026-12-10 — Daily note"

        override suspend fun journalWrite(date: String, title: String, body: String): String {
            journalWrites += Triple(date, title, body)
            return "Saved journal $date"
        }

        override suspend fun readDeviceStatus(): Result<String> {
            deviceStatusCalls++
            return Result.success("Battery: 82%")
        }

        override suspend fun readCoarseLocation(): Result<String> {
            locationCalls++
            return Result.success("Approx: 37.77, -122.42")
        }

        override suspend fun speakText(text: String): Result<Unit> {
            speakCalls++
            return Result.success(Unit)
        }

        override suspend fun perplexitySearch(query: String, apiKey: String, model: String): Result<String> {
            perplexityCalls++
            return Result.success("Grounded web answer")
        }

        override suspend fun githubListFiles(
            ownerRepo: String,
            path: String,
            ref: String?,
            pat: String,
        ): Result<String> {
            githubListCalls++
            return Result.success("- [file] README.md (1024 B)")
        }

        override suspend fun githubGetFile(
            ownerRepo: String,
            path: String,
            ref: String?,
            pat: String,
        ): Result<String> {
            githubGetCalls++
            return Result.success("File: README.md\n# Hello")
        }

        override suspend fun mcpListTools(serverUrl: String, bearerToken: String): Result<List<McpDiscoveredTool>> {
            mcpListCalls++
            return Result.success(discoveredMcpTools)
        }

        override suspend fun mcpCallTool(
            serverUrl: String,
            bearerToken: String,
            toolName: String,
            arguments: Map<String, Any?>,
        ): Result<String> {
            mcpCallCount++
            return Result.success("MCP result for $toolName")
        }

        override suspend fun supermemorySearch(
            query: String,
            apiKey: String,
            containerTag: String,
            limit: Int,
        ): Result<String> {
            supermemorySearchCalls++
            return Result.success("[1] Found in $containerTag")
        }

        override suspend fun supermemoryAdd(
            content: String,
            apiKey: String,
            containerTag: String,
        ): Result<String> {
            supermemoryAddCalls++
            return Result.success("Saved to Supermemory tag '$containerTag'.")
        }
    }

    @Test
    fun journalMirroringSupportsJournalTagsAndTitlesWhileRespectingSwitches() = runTest {
        val env = RecordingEnv()
        val tools = ToolCallingOrchestrator(LlmClient(), env)
        suspend fun save(
            tags: String,
            title: String = "Notes",
            settings: AppSettings = AppSettings(),
        ) = tools.executeToolCall(
            OpenAiToolCall("save", function = OpenAiToolCallFunction(
                "memory_save", """{"title":"$title","body":"A journal reflection.","tags":"$tags"}""",
            )), settings, emptyMap(),
        )

        save("journal", settings = AppSettings(includeMemoryContext = false))
        assertEquals(0, env.memorySaveCalls)
        save("journal", settings = AppSettings(includeJournalContext = false))
        save("travel-journal, ideas")
        save("", title = "Journal app bug")
        assertEquals(3, env.memorySaveCalls)
        assertTrue(env.journalWrites.isEmpty())

        val today = LocalDate.now().toString()
        val result1 = save("travel, Journal , journal")
        val result2 = save("#journaling")
        val result3 = save("daily-journal")
        val result4 = save("", title = "Daily Journal: Quiet night")
        assertEquals(7, env.memorySaveCalls)
        assertEquals(4, env.journalWrites.size)
        assertEquals(Triple(today, "Notes", "A journal reflection."), env.journalWrites[0])
        assertEquals(Triple(today, "Daily Journal: Quiet night", "A journal reflection."), env.journalWrites[3])
        assertEquals("Saved 'Notes'\nSaved journal $today", result1)
        assertTrue(result2.contains("Saved journal $today"))
        assertTrue(result3.contains("Saved journal $today"))
        assertTrue(result4.contains("Saved journal $today"))
    }

    @Test
    fun journalWriteFailureRecordsFailedDiagnosticAndSystemPromptIncludesJournalNote() = runTest {
        val env = object : ToolExecutionEnvironment by RecordingEnv() {
            val recorded = mutableListOf<Pair<DiagnosticAction, Boolean>>()
            override suspend fun recordDiagnostic(action: DiagnosticAction, ok: Boolean) {
                recorded += action to ok
            }
            override suspend fun journalWrite(date: String, title: String, body: String): String =
                "Error: Journal entry could not be saved."
        }
        var capturedSystem = ""
        val gateway = object : ChatCompletionGateway {
            override suspend fun sendChatCompletionTurn(
                endpointUrl: String,
                modelId: String,
                apiKey: String,
                messages: List<OpenAiChatMessage>,
                tools: List<OpenAiToolDefinition>,
                attachedImageJpeg: ByteArray?,
            ): Result<LlmTurnResponse> {
                capturedSystem = messages.firstOrNull { it.role == "system" }?.content.orEmpty()
                return Result.success(LlmTurnResponse(content = "OK"))
            }
        }
        val orchestrator = ToolCallingOrchestrator(gateway, env)
        val writeRes = orchestrator.executeToolCall(
            OpenAiToolCall("jw", function = OpenAiToolCallFunction(
                "journal_write", """{"title":"Check","body":"Body"}""",
            )),
            AppSettings(),
            emptyMap(),
        )
        assertTrue(writeRes.startsWith("Error:"))
        assertEquals(listOf(DiagnosticAction.TOOL_CALL to false), env.recorded)

        orchestrator.runConversation(
            settings = AppSettings(llmApiKey = "sk-test-12345678"),
            initialMessages = listOf(
                OpenAiChatMessage(role = "system", content = "You are ADHD."),
                OpenAiChatMessage(role = "user", content = "Write a journal entry"),
            ),
        )
        assertTrue(capturedSystem.contains("Journal note:"))
        assertTrue(capturedSystem.contains("journal_write"))
    }

    @Test
    fun overLimitCallsHaveMatchingResultsWithoutExtraExecutions() = runTest {
        val env = RecordingEnv()
        var turns = 0
        val calls = List(8) { index ->
            OpenAiToolCall(id = "call_$index", function = OpenAiToolCallFunction(
                name = ToolCallingOrchestrator.TOOL_MEMORY_SEARCH, arguments = "{}"
            ))
        }
        val gateway = object : ChatCompletionGateway {
            override suspend fun sendChatCompletionTurn(
                endpointUrl: String, modelId: String, apiKey: String,
                messages: List<OpenAiChatMessage>, tools: List<OpenAiToolDefinition>,
                attachedImageJpeg: ByteArray?,
            ): Result<LlmTurnResponse> {
                turns++
                if (turns == 1) return Result.success(LlmTurnResponse(null, calls))
                val outputs = messages.filter { it.role == "tool" }
                assertEquals(calls.map { it.id }, outputs.map { it.toolCallId })
                assertTrue(outputs.takeLast(2).all { "limit" in it.content.orEmpty() })
                return Result.success(LlmTurnResponse("done", emptyList()))
            }
        }
        val answer = ToolCallingOrchestrator(gateway, env).runConversation(
            AppSettings(llmApiKey = "test"),
            listOf(OpenAiChatMessage(role = "user", content = "search")),
        ).getOrThrow()
        assertEquals("done", answer)
        assertEquals(2, turns)
        assertEquals(6, env.memorySearchCalls)
    }

    @Test
    fun twelveToolRoundsFeedResultsIntoATextOnlyThirteenthTurn() = runTest {
        val env = RecordingEnv()
        var callCount = 0
        val system = OpenAiChatMessage(role = "system", content = "Help find notes.")
        val user = OpenAiChatMessage(role = "user", content = "Find my notes")

        val gateway = object : ChatCompletionGateway {
            override suspend fun sendChatCompletionTurn(
                endpointUrl: String,
                modelId: String,
                apiKey: String,
                messages: List<OpenAiChatMessage>,
                tools: List<OpenAiToolDefinition>,
                attachedImageJpeg: ByteArray?,
            ): Result<LlmTurnResponse> {
                val round = callCount++
                assertEquals(user, messages[1])
                assertEquals(2 + round * 2, messages.size)
                repeat(round) { index ->
                    val assistant = messages[2 + index * 2]
                    val result = messages[3 + index * 2]
                    assertEquals("assistant", assistant.role)
                    assertEquals("call_$index", assistant.toolCalls?.single()?.id)
                    assertEquals("tool", result.role)
                    assertEquals("call_$index", result.toolCallId)
                    assertEquals("Result for project $index", result.content)
                }
                val call = OpenAiToolCall(
                    id = "call_$round",
                    function = OpenAiToolCallFunction(
                        name = ToolCallingOrchestrator.TOOL_MEMORY_SEARCH,
                        arguments = """{"query":"project $round","limit":3}""",
                    ),
                )
                return if (round < 12) {
                    assertTrue(tools.any { it.function.name == ToolCallingOrchestrator.TOOL_MEMORY_SEARCH })
                    assertTrue(messages.first().content.orEmpty().contains("12 rounds"))
                    Result.success(LlmTurnResponse(null, listOf(call)))
                } else {
                    assertTrue(tools.isEmpty())
                    assertEquals(system, messages.first())
                    // Even a provider that returns another call cannot extend the loop.
                    Result.success(LlmTurnResponse("Final answer", listOf(call)))
                }
            }
        }

        val orchestrator = ToolCallingOrchestrator(gateway = gateway, env = env)
        val settings = AppSettings(
            llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
            llmModelId = "test/model",
            llmApiKey = "sk-test-12345678",
        )

        val result = orchestrator.runConversation(
            settings = settings,
            initialMessages = listOf(system, user),
        )

        assertEquals("Final answer", result.getOrThrow())
        assertEquals(13, callCount)
        assertEquals(12, env.memorySearchCalls)
        assertEquals(12, env.diagnostics.count { it == (DiagnosticAction.TOOL_CALL to true) })
    }

    @Test
    fun disabledToolsAreExcludedFromDefinitionsAndRejectedIfCalled() = runTest {
        val env = RecordingEnv()
        val defaultSettings = AppSettings(
            llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
            llmModelId = "test/model",
            llmApiKey = "sk-test-12345678",
            // Explicitly keep Perplexity, GitHub, MCP, and all sensors OFF
            perplexityEnabled = false,
            perplexityApiKey = "pplx-unused-key",
            githubEnabled = false,
            githubPat = "ghp_unused_token_123456",
            mcpEnabled = false,
            mcpServerUrl = "https://mcp.example.com/rpc",
            supermemoryEnabled = false,
            supermemoryApiKey = "sm_unused_key_123456",
            sensorStatusEnabled = false,
            sensorLocationEnabled = false,
            sensorSpeechEnabled = false,
            sensorCameraEnabled = true, // Even when camera switch is ON, camera is NEVER a model tool
        )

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
                    val names = tools.map { it.function.name }.toSet()
                    // Only the 7 local Room tools (memories, memory_read, documents, journals) may be offered
                    assertEquals(
                        setOf(
                            ToolCallingOrchestrator.TOOL_MEMORY_SEARCH,
                            ToolCallingOrchestrator.TOOL_MEMORY_READ,
                            ToolCallingOrchestrator.TOOL_MEMORY_SAVE,
                            ToolCallingOrchestrator.TOOL_DOCUMENT_LIST,
                            ToolCallingOrchestrator.TOOL_DOCUMENT_READ,
                            ToolCallingOrchestrator.TOOL_JOURNAL_READ,
                            ToolCallingOrchestrator.TOOL_JOURNAL_WRITE,
                        ),
                        names,
                    )
                    // Simulate a misbehaving model attempting to call disabled / forbidden tools
                    return Result.success(
                        LlmTurnResponse(
                            content = null,
                            toolCalls = listOf(
                                OpenAiToolCall("c1", function = OpenAiToolCallFunction("web_search", """{"query":"news"}""")),
                                OpenAiToolCall("c2", function = OpenAiToolCallFunction("github_get_file", """{"repo":"a/b","path":"README.md"}""")),
                                OpenAiToolCall("c3", function = OpenAiToolCallFunction("device_status", "{}")),
                                OpenAiToolCall("c4", function = OpenAiToolCallFunction("coarse_location", "{}")),
                                OpenAiToolCall("c5", function = OpenAiToolCallFunction("camera_snapshot", "{}")),
                                OpenAiToolCall("c6", function = OpenAiToolCallFunction("supermemory_search", """{"query":"notes"}""")),
                            ),
                        )
                    )
                }
                observedToolMessages += messages.filter { it.role == "tool" }
                return Result.success(LlmTurnResponse(content = "Understood, those tools are disabled."))
            }
        }

        val orchestrator = ToolCallingOrchestrator(gateway = gateway, env = env)
        val result = orchestrator.runConversation(
            settings = defaultSettings,
            initialMessages = listOf(OpenAiChatMessage(role = "user", content = "Try all tools")),
        )

        assertTrue(result.isSuccess)
        assertEquals(6, observedToolMessages.size)
        observedToolMessages.forEach { toolMsg ->
            assertTrue(
                "Expected disabled error for ${toolMsg.name}, got ${toolMsg.content}",
                toolMsg.content.orEmpty().contains("disabled or unavailable", ignoreCase = true),
            )
        }
        // Zero underlying external or sensor invocations occurred
        assertEquals(0, env.perplexityCalls)
        assertEquals(0, env.githubGetCalls)
        assertEquals(0, env.githubListCalls)
        assertEquals(0, env.deviceStatusCalls)
        assertEquals(0, env.locationCalls)
        assertEquals(0, env.speakCalls)
        assertEquals(0, env.mcpListCalls)
        assertEquals(0, env.mcpCallCount)
        assertEquals(0, env.supermemorySearchCalls)
        assertEquals(0, env.supermemoryAddCalls)
        assertTrue(env.diagnostics.contains(DiagnosticAction.PERPLEXITY_SEARCH to false))
        assertTrue(env.diagnostics.contains(DiagnosticAction.GITHUB_READ to false))
        assertTrue(env.diagnostics.contains(DiagnosticAction.SUPERMEMORY_CALL to false))
        assertTrue(env.diagnostics.contains(DiagnosticAction.TOOL_CALL to false))
    }

    @Test
    fun memoryReadExcludedAndBlockedWhenMemoryContextDisabled() = runTest {
        val env = RecordingEnv()
        val settings = AppSettings(
            llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
            llmModelId = "test/model",
            llmApiKey = "sk-test-12345678",
            includeMemoryContext = false,
            includeJournalContext = true,
            perplexityEnabled = false,
            githubEnabled = false,
            mcpEnabled = false,
            supermemoryEnabled = false,
        )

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
                    val names = tools.map { it.function.name }.toSet()
                    assertFalse(names.contains(ToolCallingOrchestrator.TOOL_MEMORY_READ))
                    assertFalse(names.contains(ToolCallingOrchestrator.TOOL_MEMORY_SEARCH))
                    assertFalse(names.contains(ToolCallingOrchestrator.TOOL_MEMORY_SAVE))
                    assertFalse(names.contains(ToolCallingOrchestrator.TOOL_DOCUMENT_LIST))
                    assertFalse(names.contains(ToolCallingOrchestrator.TOOL_DOCUMENT_READ))
                    assertTrue(names.contains(ToolCallingOrchestrator.TOOL_JOURNAL_READ))
                    assertTrue(names.contains(ToolCallingOrchestrator.TOOL_JOURNAL_WRITE))
                    return Result.success(
                        LlmTurnResponse(
                            content = null,
                            toolCalls = listOf(
                                OpenAiToolCall(
                                    id = "mr-disabled",
                                    function = OpenAiToolCallFunction(
                                        ToolCallingOrchestrator.TOOL_MEMORY_READ,
                                        """{"id":"discord-obs-123456789012345678-2026-12-28","offset":0}""",
                                    ),
                                ),
                            ),
                        )
                    )
                }
                observedToolMessages += messages.filter { it.role == "tool" }
                return Result.success(LlmTurnResponse(content = "Memory is disabled."))
            }
        }

        val orchestrator = ToolCallingOrchestrator(gateway = gateway, env = env)
        val result = orchestrator.runConversation(
            settings = settings,
            initialMessages = listOf(OpenAiChatMessage(role = "user", content = "Read private memory")),
        )

        assertTrue(result.isSuccess)
        assertEquals(1, observedToolMessages.size)
        assertEquals("Memory unavailable.", observedToolMessages.first().content)
        assertEquals(0, env.memoryReadCalls)
        assertTrue(env.diagnostics.contains(DiagnosticAction.TOOL_CALL to false))
    }

    @Test
    fun enabledToolsAreExposedAndExecutedWithClosedDiagnosticCodes() = runTest {
        val env = RecordingEnv().apply {
            discoveredMcpTools = listOf(
                McpDiscoveredTool(
                    name = "weather_lookup",
                    description = "Look up local forecast",
                    inputSchema = mapOf(
                        "type" to "object",
                        "properties" to mapOf("city" to mapOf("type" to "string")),
                    ),
                )
            )
        }
        val enabledSettings = AppSettings(
            llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
            llmModelId = "test/model",
            llmApiKey = "sk-test-12345678",
            perplexityEnabled = true,
            perplexityApiKey = "pplx-valid-key-1234",
            githubEnabled = true,
            githubDefaultRepo = "octocat/hello-world",
            mcpEnabled = true,
            mcpServerUrl = "http://127.0.0.1:8765/mcp",
            supermemoryEnabled = true,
            supermemoryApiKey = "sm_valid_key_123456",
            supermemoryContainerTag = "adhd-cloud",
            sensorStatusEnabled = true,
            sensorLocationEnabled = true,
            sensorSpeechEnabled = true,
            sensorCameraEnabled = true,
        )

        var offeredToolNames = emptySet<String>()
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
                return if (turn++ == 0) {
                    offeredToolNames = tools.map { it.function.name }.toSet()
                    Result.success(
                        LlmTurnResponse(
                            content = null,
                            toolCalls = listOf(
                                OpenAiToolCall("t1", function = OpenAiToolCallFunction("web_search", """{"query":"kotlin"}""")),
                                OpenAiToolCall("t2", function = OpenAiToolCallFunction("github_get_file", """{"path":"README.md"}""")),
                                OpenAiToolCall("t3", function = OpenAiToolCallFunction("mcp_weather_lookup", """{"city":"SF"}""")),
                                OpenAiToolCall("t4", function = OpenAiToolCallFunction("supermemory_search", """{"query":"roadmap"}""")),
                                OpenAiToolCall("t5", function = OpenAiToolCallFunction("supermemory_add", """{"content":"Remember sprint review"}""")),
                            ),
                        )
                    )
                } else {
                    Result.success(LlmTurnResponse(content = "All enabled tools completed."))
                }
            }
        }

        val orchestrator = ToolCallingOrchestrator(gateway = gateway, env = env)
        val result = orchestrator.runConversation(
            settings = enabledSettings,
            initialMessages = listOf(OpenAiChatMessage(role = "user", content = "Check web, repo, weather, and supermemory")),
        )

        assertTrue(result.isSuccess)
        assertTrue("web_search" in offeredToolNames)
        assertTrue("github_list_files" in offeredToolNames)
        assertTrue("github_get_file" in offeredToolNames)
        assertTrue("device_status" in offeredToolNames)
        assertTrue("coarse_location" in offeredToolNames)
        assertTrue("speak_text" in offeredToolNames)
        assertTrue("mcp_weather_lookup" in offeredToolNames)
        assertTrue("supermemory_search" in offeredToolNames)
        assertTrue("supermemory_add" in offeredToolNames)
        // Camera is strictly user-button-triggered only — never offered to model
        assertFalse(offeredToolNames.any { it.contains("camera", ignoreCase = true) })

        assertEquals(1, env.perplexityCalls)
        assertEquals(1, env.githubGetCalls)
        assertEquals(1, env.mcpListCalls)
        assertEquals(1, env.mcpCallCount)
        assertEquals(1, env.supermemorySearchCalls)
        assertEquals(1, env.supermemoryAddCalls)
        assertTrue(env.diagnostics.contains(DiagnosticAction.PERPLEXITY_SEARCH to true))
        assertTrue(env.diagnostics.contains(DiagnosticAction.GITHUB_READ to true))
        assertTrue(env.diagnostics.contains(DiagnosticAction.MCP_CALL to true))
        assertTrue(env.diagnostics.contains(DiagnosticAction.SUPERMEMORY_CALL to true))
        assertTrue(env.diagnostics.contains(DiagnosticAction.TOOL_CALL to true))
    }

    @Test
    fun memoryAndJournalTogglesOffExcludeAndRejectLocalTools() = runTest {
        val env = RecordingEnv()
        val settings = AppSettings(
            llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
            llmModelId = "test/model",
            llmApiKey = "sk-test-12345678",
            includeMemoryContext = false,
            includeJournalContext = false,
        )

        var offeredToolNames = emptySet<String>()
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
                if (turn++ == 0) {
                    offeredToolNames = tools.map { it.function.name }.toSet()
                    return Result.success(
                        LlmTurnResponse(
                            content = null,
                            toolCalls = listOf(
                                OpenAiToolCall("m1", function = OpenAiToolCallFunction(ToolCallingOrchestrator.TOOL_MEMORY_SEARCH, """{"query":"routine"}""")),
                                OpenAiToolCall("m2", function = OpenAiToolCallFunction(ToolCallingOrchestrator.TOOL_MEMORY_SAVE, """{"title":"t","body":"b"}""")),
                                OpenAiToolCall("j1", function = OpenAiToolCallFunction(ToolCallingOrchestrator.TOOL_JOURNAL_READ, """{}""")),
                                OpenAiToolCall("j2", function = OpenAiToolCallFunction(ToolCallingOrchestrator.TOOL_JOURNAL_WRITE, """{"title":"t","body":"b"}""")),
                            ),
                        )
                    )
                }
                observedToolMessages += messages.filter { it.role == "tool" }
                return Result.success(LlmTurnResponse(content = "Local memory and journal tools are off."))
            }
        }

        val orchestrator = ToolCallingOrchestrator(gateway = gateway, env = env)
        val result = orchestrator.runConversation(
            settings = settings,
            initialMessages = listOf(OpenAiChatMessage(role = "user", content = "Check notes")),
        )

        assertTrue(result.isSuccess)
        assertTrue(offeredToolNames.isEmpty())
        assertEquals(4, observedToolMessages.size)
        observedToolMessages.forEach { toolMsg ->
            assertTrue(
                "Expected disabled error for ${toolMsg.name}, got ${toolMsg.content}",
                toolMsg.content.orEmpty().contains("disabled", ignoreCase = true),
            )
        }
        assertEquals(0, env.memorySearchCalls)
    }

    @Test
    fun preservesMultimodalAttachmentsOnUserMessage() = runTest {
        val env = RecordingEnv()
        val settings = AppSettings(
            llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
            llmModelId = "test/model",
            llmApiKey = "sk-test-12345678",
        )
        var captured: List<LlmAttachment> = emptyList()
        val gateway = object : ChatCompletionGateway {
            override suspend fun sendChatCompletionTurn(
                endpointUrl: String,
                modelId: String,
                apiKey: String,
                messages: List<OpenAiChatMessage>,
                tools: List<OpenAiToolDefinition>,
                attachedImageJpeg: ByteArray?,
            ): Result<LlmTurnResponse> {
                captured = messages.last { it.role == "user" }.attachments
                return Result.success(LlmTurnResponse(content = "Processed attachments."))
            }
        }
        val audio = LlmAttachment(
            type = LlmAttachmentType.AUDIO,
            fileName = "voice.ogg",
            mimeType = "audio/ogg",
            base64Data = "T2dnUw==",
            audioFormat = "ogg",
        )
        val image = LlmAttachment(
            type = LlmAttachmentType.IMAGE,
            fileName = "page1.jpg",
            mimeType = "image/jpeg",
            base64Data = "/9j/4AAQ",
        )
        val orchestrator = ToolCallingOrchestrator(gateway = gateway, env = env)
        val result = orchestrator.runConversation(
            settings = settings,
            initialMessages = listOf(
                OpenAiChatMessage(
                    role = "user",
                    content = "Analyze these",
                    attachments = listOf(audio, image),
                )
            ),
        )

        assertTrue(result.isSuccess)
        assertEquals(2, captured.size)
        assertEquals(LlmAttachmentType.AUDIO, captured[0].type)
        assertEquals("ogg", captured[0].audioFormat)
        assertEquals(LlmAttachmentType.IMAGE, captured[1].type)
    }

    @Test
    fun systemPromptReflectsLiveActiveToolsOnly() = runTest {
        val env = RecordingEnv()
        var capturedSystem = ""
        val gateway = object : ChatCompletionGateway {
            override suspend fun sendChatCompletionTurn(
                endpointUrl: String,
                modelId: String,
                apiKey: String,
                messages: List<OpenAiChatMessage>,
                tools: List<OpenAiToolDefinition>,
                attachedImageJpeg: ByteArray?,
            ): Result<LlmTurnResponse> {
                capturedSystem = messages.firstOrNull { it.role == "system" }?.content.orEmpty()
                return Result.success(LlmTurnResponse(content = "OK"))
            }
        }

        val orchestrator = ToolCallingOrchestrator(gateway = gateway, env = env)

        // When Perplexity is enabled with a key, web_search appears in system prompt summary
        val withWebSearch = AppSettings(
            llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
            llmModelId = "test/model",
            llmApiKey = "sk-test-12345678",
            perplexityEnabled = true,
            perplexityApiKey = "pplx-live-key-9999",
            sensorSpeechEnabled = true,
            piperTtsEnabled = true,
        )
        orchestrator.runConversation(
            settings = withWebSearch,
            initialMessages = listOf(
                OpenAiChatMessage(role = "system", content = "You are ADHD."),
                OpenAiChatMessage(role = "user", content = "Check web"),
            ),
        )
        assertTrue(capturedSystem.contains("- web_search:"))
        assertTrue(capturedSystem.contains("Piper Neural TTS"))

        // When Perplexity is OFF, web_search must NOT appear in system prompt summary
        val withoutWebSearch = withWebSearch.copy(perplexityEnabled = false)
        orchestrator.runConversation(
            settings = withoutWebSearch,
            initialMessages = listOf(
                OpenAiChatMessage(role = "system", content = "You are ADHD."),
                OpenAiChatMessage(role = "user", content = "Check web"),
            ),
        )
        assertFalse(capturedSystem.contains("- web_search:"))
    }

    @Test
    fun supermemoryToolDescriptionsAndSummaryFrameUnifiedMemory() = runTest {
        val env = RecordingEnv()
        var capturedSystem = ""
        var capturedTools: List<OpenAiToolDefinition> = emptyList()
        val gateway = object : ChatCompletionGateway {
            override suspend fun sendChatCompletionTurn(
                endpointUrl: String,
                modelId: String,
                apiKey: String,
                messages: List<OpenAiChatMessage>,
                tools: List<OpenAiToolDefinition>,
                attachedImageJpeg: ByteArray?,
            ): Result<LlmTurnResponse> {
                capturedSystem = messages.firstOrNull { it.role == "system" }?.content.orEmpty()
                capturedTools = tools
                return Result.success(LlmTurnResponse(content = "OK"))
            }
        }

        val settings = AppSettings(
            llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
            llmModelId = "test/model",
            llmApiKey = "sk-test-12345678",
            supermemoryEnabled = true,
            supermemoryApiKey = "sm_valid_key_123456",
            supermemoryContainerTag = "darren-sage",
        )
        ToolCallingOrchestrator(gateway = gateway, env = env).runConversation(
            settings = settings,
            initialMessages = listOf(
                OpenAiChatMessage(role = "system", content = "You are ADHD."),
                OpenAiChatMessage(role = "user", content = "What do you remember?"),
            ),
        )

        val memSearchDesc = capturedTools.first { it.function.name == ToolCallingOrchestrator.TOOL_MEMORY_SEARCH }.function.description
        val memSaveDesc = capturedTools.first { it.function.name == ToolCallingOrchestrator.TOOL_MEMORY_SAVE }.function.description
        val smSearchDesc = capturedTools.first { it.function.name == ToolCallingOrchestrator.TOOL_SUPERMEMORY_SEARCH }.function.description
        val smAddDesc = capturedTools.first { it.function.name == ToolCallingOrchestrator.TOOL_SUPERMEMORY_ADD }.function.description

        assertTrue(memSearchDesc.contains("Supermemory"))
        assertTrue(memSaveDesc.contains("Supermemory"))
        assertFalse(smSearchDesc.contains("optional cloud", ignoreCase = true))
        assertFalse(smAddDesc.contains("when explicitly requested", ignoreCase = true))
        assertTrue(capturedSystem.contains("one unified personal memory"))
    }

    @Test
    fun documentReadForwardsOffsetAndMaxChars() = runTest {
        val env = RecordingEnv()
        val orchestrator = ToolCallingOrchestrator(LlmClient(), env)
        val settings = AppSettings(includeMemoryContext = true)

        val defaultOut = orchestrator.executeToolCall(
            OpenAiToolCall(
                "d1",
                function = OpenAiToolCallFunction(
                    ToolCallingOrchestrator.TOOL_DOCUMENT_READ,
                    """{"id_or_name":"notes.md"}""",
                ),
            ),
            settings,
            emptyMap(),
        )
        assertTrue(defaultOut.contains("notes.md"))
        assertEquals(
            Triple("notes.md", 0, com.example.data.DocumentStorageManager.DEFAULT_DOCUMENT_READ_CHARS),
            env.documentReadCalls[0],
        )

        orchestrator.executeToolCall(
            OpenAiToolCall(
                "d2",
                function = OpenAiToolCallFunction(
                    ToolCallingOrchestrator.TOOL_DOCUMENT_READ,
                    """{"id_or_name":"notes.md","offset":120000,"max_chars":150000}""",
                ),
            ),
            settings,
            emptyMap(),
        )
        assertEquals(Triple("notes.md", 120_000, 150_000), env.documentReadCalls[1])
    }

    @Test
    fun notebookToolsRespectSwitchGatingAndExecuteViaGateway() = runTest {
        val env = object : ToolExecutionEnvironment by RecordingEnv() {
            var asked = false
            var savedNote = false
            override suspend fun notebookList(query: String, limit: Int): String =
                "- Focus Playbook (id=nb-1, 2 sources, 1 notes)"

            override suspend fun notebookAsk(idOrTitle: String, question: String, saveNote: Boolean): Result<String> {
                asked = true
                return Result.success("Answer for $idOrTitle: $question (saved=$saveNote)")
            }

            override suspend fun notebookSaveNote(idOrTitle: String, title: String, content: String): String {
                savedNote = true
                return "Saved '$title' to $idOrTitle"
            }
        }
        val orchestrator = ToolCallingOrchestrator(LlmClient(), env)

        val disabledDefs = orchestrator.buildAvailableTools(AppSettings(geminiNotebookToolsEnabled = false))
            .first
            .map { it.function.name }
        assertFalse(ToolCallingOrchestrator.TOOL_NOTEBOOK_LIST in disabledDefs)
        assertFalse(ToolCallingOrchestrator.TOOL_NOTEBOOK_ASK in disabledDefs)

        val disabledCall = orchestrator.executeToolCall(
            OpenAiToolCall(
                "nb1",
                function = OpenAiToolCallFunction(
                    ToolCallingOrchestrator.TOOL_NOTEBOOK_ASK,
                    """{"id_or_title":"Focus Playbook","question":"Summarize"}""",
                ),
            ),
            AppSettings(geminiNotebookToolsEnabled = false),
            emptyMap(),
        )
        assertTrue(disabledCall.contains("disabled", ignoreCase = true))
        assertFalse(env.asked)

        val enabledSettings = AppSettings(geminiNotebookToolsEnabled = true)
        val enabledDefs = orchestrator.buildAvailableTools(enabledSettings).first.map { it.function.name }
        assertTrue(ToolCallingOrchestrator.TOOL_NOTEBOOK_LIST in enabledDefs)
        assertTrue(ToolCallingOrchestrator.TOOL_NOTEBOOK_READ in enabledDefs)
        assertTrue(ToolCallingOrchestrator.TOOL_NOTEBOOK_ASK in enabledDefs)
        assertTrue(ToolCallingOrchestrator.TOOL_NOTEBOOK_SAVE_NOTE in enabledDefs)

        val askOut = orchestrator.executeToolCall(
            OpenAiToolCall(
                "nb2",
                function = OpenAiToolCallFunction(
                    ToolCallingOrchestrator.TOOL_NOTEBOOK_ASK,
                    """{"id_or_title":"Focus Playbook","question":"What matters?","save_note":true}""",
                ),
            ),
            enabledSettings,
            emptyMap(),
        )
        assertTrue(env.asked)
        assertTrue(askOut.contains("Focus Playbook"))

        val saveOut = orchestrator.executeToolCall(
            OpenAiToolCall(
                "nb3",
                function = OpenAiToolCallFunction(
                    ToolCallingOrchestrator.TOOL_NOTEBOOK_SAVE_NOTE,
                    """{"id_or_title":"Focus Playbook","title":"Key Rule","content":"Stay consistent"}""",
                ),
            ),
            enabledSettings,
            emptyMap(),
        )
        assertTrue(env.savedNote)
        assertTrue(saveOut.contains("Key Rule"))
    }

    @Test
    fun mcpNotebookLmAliasesAndUnprefixedCallsRouteToDiscoveredMcpTools() = runTest {
        val env = RecordingEnv()
        val orchestrator = ToolCallingOrchestrator(LlmClient(), env)
        val settings = AppSettings(
            mcpEnabled = true,
            mcpServerUrl = "http://127.0.0.1:8765/mcp",
            mcpBearerToken = "tok",
            geminiNotebookToolsEnabled = false,
        )
        val discovered = listOf(
            McpDiscoveredTool("notebook_list", "List NotebookLM notebooks", mapOf("type" to "object")),
            McpDiscoveredTool("notebook_query", "Query a NotebookLM notebook", mapOf("type" to "object")),
            McpDiscoveredTool("note", "Read/create NotebookLM notes", mapOf("type" to "object")),
        )
        val (defs, wireMap) = orchestrator.buildAvailableTools(settings, discovered)
        assertTrue(defs.any { it.function.name == "mcp_notebook_query" })

        // 1. Standard mcp_ prefixed call
        val r1 = orchestrator.executeToolCall(
            OpenAiToolCall("c1", function = OpenAiToolCallFunction("mcp_notebook_query", """{"notebook_id":"starcity-lounge","query":"status"}""")),
            settings,
            wireMap,
        )
        assertEquals("MCP result for notebook_query", r1)

        // 2. Unprefixed NotebookLM tool call
        val r2 = orchestrator.executeToolCall(
            OpenAiToolCall("c2", function = OpenAiToolCallFunction("notebook_query", """{"notebook_id":"starcity-lounge","query":"status"}""")),
            settings,
            wireMap,
        )
        assertEquals("MCP result for notebook_query", r2)

        // 3. notebooklm__ prefixed alias
        val r3 = orchestrator.executeToolCall(
            OpenAiToolCall("c3", function = OpenAiToolCallFunction("notebooklm__note", """{"notebook_id":"starcity-lounge","action":"list"}""")),
            settings,
            wireMap,
        )
        assertEquals("MCP result for note", r3)

        // 4. Generic mcp_call_tool wrapper
        val r4 = orchestrator.executeToolCall(
            OpenAiToolCall("c4", function = OpenAiToolCallFunction("mcp_call_tool", """{"name":"notebook_query","arguments":{"notebook_id":"starcity-lounge"}}""")),
            settings,
            wireMap,
        )
        assertEquals("MCP result for notebook_query", r4)

        // 5. Built-in notebook_list routes to MCP when Gemini Notebooks are OFF
        val r5 = orchestrator.executeToolCall(
            OpenAiToolCall("c5", function = OpenAiToolCallFunction("notebook_list", """{}""")),
            settings,
            wireMap,
        )
        assertEquals("MCP result for notebook_list", r5)
        assertEquals(5, env.mcpCallCount)
    }

    @Test
    fun mcpFallbackToolsExposedWhenDiscoveryIsEmptyAndSseResponseParses() = runTest {
        val env = RecordingEnv()
        val orchestrator = ToolCallingOrchestrator(LlmClient(), env)
        val settings = AppSettings(
            mcpEnabled = true,
            mcpServerUrl = "http://127.0.0.1:8765/mcp",
            mcpBearerToken = "tok",
        )
        val (defs, wireMap) = orchestrator.buildAvailableTools(settings, emptyList())
        assertTrue(defs.any { it.function.name == ToolCallingOrchestrator.TOOL_MCP_LIST_TOOLS })
        assertTrue(defs.any { it.function.name == ToolCallingOrchestrator.TOOL_MCP_CALL_TOOL })

        val out = orchestrator.executeToolCall(
            OpenAiToolCall("f1", function = OpenAiToolCallFunction("mcp_call_tool", """{"name":"notebooklm__notebook_list","arguments":{}}""")),
            settings,
            wireMap,
        )
        assertEquals("MCP result for notebook_list", out)

        val client = McpHttpClient()
        val sseBody = "event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"tools\":[]}}\n\n"
        val parsed = client.parseJsonRpcObject(sseBody, contentType = "text/event-stream")
        assertTrue(parsed != null && parsed.containsKey("result"))
    }

    @Test
    fun inlineXmlToolCallExtractsUnprefixedAndNotebookLmPrefixedMcpTools() {
        val settings = AppSettings(
            mcpEnabled = true,
            mcpServerUrl = "http://127.0.0.1:8765/mcp",
        )
        val orchestrator = ToolCallingOrchestrator(LlmClient(), RecordingEnv())
        val (defs, wireMap) = orchestrator.buildAvailableTools(
            settings,
            listOf(McpDiscoveredTool("notebook_query", "Query notebook", mapOf("type" to "object"))),
        )
        val allowed = ToolCallingOrchestrator.buildInlineAllowedToolNames(defs, wireMap, mcpEnabled = true)
        val parsed = ToolCallingOrchestrator.extractInlineTextToolCalls(
            rawContent = "<tool_call><function=notebooklm__notebook_query><parameter=notebook_id>starcity-lounge</parameter></function></tool_call>",
            allowedToolNames = allowed,
        )
        assertEquals(1, parsed.size)
        assertEquals("notebooklm__notebook_query", parsed.first().function.name)
    }

    @Test
    fun audioIsNativeFirstAndStrippedOnFollowUpToolRounds() = runTest {
        val env = RecordingEnv().apply {
            transcribeAudioResult = Result.success("should never be called")
        }
        val settings = AppSettings(
            llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
            llmModelId = "meta/muse-ember-1.1",
            llmApiKey = "sk-test",
            includeMemoryContext = true,
        )
        val roundAttachments = mutableListOf<List<LlmAttachmentType>>()
        var callCount = 0
        val gateway = object : ChatCompletionGateway {
            override suspend fun sendChatCompletionTurn(
                endpointUrl: String,
                modelId: String,
                apiKey: String,
                messages: List<OpenAiChatMessage>,
                tools: List<OpenAiToolDefinition>,
                attachedImageJpeg: ByteArray?,
            ): Result<LlmTurnResponse> {
                roundAttachments += messages.first { it.role == "user" }.attachments.map { it.type }
                return if (callCount++ == 0) {
                    Result.success(
                        LlmTurnResponse(
                            content = null,
                            toolCalls = listOf(
                                OpenAiToolCall(
                                    id = "t1",
                                    function = OpenAiToolCallFunction(
                                        name = ToolCallingOrchestrator.TOOL_MEMORY_SEARCH,
                                        arguments = """{"query":"wetsuit"}""",
                                    ),
                                )
                            ),
                        )
                    )
                } else {
                    Result.success(LlmTurnResponse(content = "Native audio understood after memory check."))
                }
            }
        }
        val audio = LlmAttachment(
            type = LlmAttachmentType.AUDIO,
            fileName = "clip.mp3",
            mimeType = "audio/mpeg",
            base64Data = "SUQzAw==",
            audioFormat = "mp3",
        )
        val image = LlmAttachment(
            type = LlmAttachmentType.IMAGE,
            fileName = "cover.jpg",
            mimeType = "image/jpeg",
            base64Data = "/9j/4AAQ",
        )
        val result = ToolCallingOrchestrator(gateway, env).runConversation(
            settings = settings,
            initialMessages = listOf(
                OpenAiChatMessage(role = "user", content = "Listen and check memory", attachments = listOf(audio, image))
            ),
        )
        assertTrue(result.isSuccess)
        assertEquals(0, env.transcribeAudioCalls)
        assertFalse(env.diagnostics.any { it.first == DiagnosticAction.AUDIO_TRANSCRIPTION_FALLBACK })
        assertEquals(2, roundAttachments.size)
        assertEquals(listOf(LlmAttachmentType.AUDIO, LlmAttachmentType.IMAGE), roundAttachments[0])
        assertEquals(listOf(LlmAttachmentType.IMAGE), roundAttachments[1])
    }

    @Test
    fun audioFallsBackToTranscriptionOnlyWhenNativeRejectedAndNotOnAuthError() = runTest {
        val env = RecordingEnv().apply {
            transcribeAudioResult = Result.success("Testing one two three from Wetsuit Protocol.")
        }
        val settings = AppSettings(
            llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
            llmModelId = "text-only/model",
            llmFallbackModels = "",
            llmApiKey = "sk-test",
            includeMemoryContext = false,
            includeJournalContext = false,
        )
        val seenMessages = mutableListOf<OpenAiChatMessage>()
        val gateway = object : ChatCompletionGateway {
            override suspend fun sendChatCompletionTurn(
                endpointUrl: String,
                modelId: String,
                apiKey: String,
                messages: List<OpenAiChatMessage>,
                tools: List<OpenAiToolDefinition>,
                attachedImageJpeg: ByteArray?,
            ): Result<LlmTurnResponse> {
                val userMsg = messages.last { it.role == "user" }
                seenMessages += userMsg
                return if (userMsg.attachments.any { it.type == LlmAttachmentType.AUDIO }) {
                    Result.failure(LlmHttpException(400, "Audio input not supported", forceRetryable = true))
                } else {
                    Result.success(LlmTurnResponse(content = "Read fallback transcript cleanly."))
                }
            }
        }
        val audio = LlmAttachment(
            type = LlmAttachmentType.AUDIO,
            fileName = "clip.mp3",
            mimeType = "audio/mpeg",
            base64Data = "SUQzAw==",
            audioFormat = "mp3",
        )
        val image = LlmAttachment(
            type = LlmAttachmentType.IMAGE,
            fileName = "frame.jpg",
            mimeType = "image/jpeg",
            base64Data = "/9j/4AAQ",
        )
        val res = ToolCallingOrchestrator(gateway, env).runConversation(
            settings = settings,
            initialMessages = listOf(
                OpenAiChatMessage(role = "user", content = "Summarize this", attachments = listOf(audio, image))
            ),
        )
        assertTrue(res.isSuccess)
        assertEquals(1, env.transcribeAudioCalls)
        assertTrue(env.diagnostics.contains(DiagnosticAction.AUDIO_TRANSCRIPTION_FALLBACK to true))
        assertEquals(2, seenMessages.size)
        // Attempt 1 had native audio + image; attempt 2 replaced audio with transcript while keeping image
        assertTrue(seenMessages[0].attachments.any { it.type == LlmAttachmentType.AUDIO })
        assertFalse(seenMessages[1].attachments.any { it.type == LlmAttachmentType.AUDIO })
        assertEquals(listOf(LlmAttachmentType.IMAGE), seenMessages[1].attachments.map { it.type })
        assertTrue(seenMessages[1].content.orEmpty().contains("Testing one two three from Wetsuit Protocol."))

        // 401 auth errors must NEVER trigger transcription fallback
        val authEnv = RecordingEnv().apply {
            transcribeAudioResult = Result.success("should not transcribe on 401")
        }
        val authGateway = object : ChatCompletionGateway {
            override suspend fun sendChatCompletionTurn(
                endpointUrl: String,
                modelId: String,
                apiKey: String,
                messages: List<OpenAiChatMessage>,
                tools: List<OpenAiToolDefinition>,
                attachedImageJpeg: ByteArray?,
            ): Result<LlmTurnResponse> = Result.failure(LlmHttpException(401, "Unauthorized"))
        }
        val authRes = ToolCallingOrchestrator(authGateway, authEnv).runConversation(
            settings = settings,
            initialMessages = listOf(
                OpenAiChatMessage(role = "user", content = "Listen", attachments = listOf(audio))
            ),
        )
        assertTrue(authRes.isFailure)
        assertEquals(0, authEnv.transcribeAudioCalls)
        assertFalse(authEnv.diagnostics.any { it.first == DiagnosticAction.AUDIO_TRANSCRIPTION_FALLBACK })
    }
}
