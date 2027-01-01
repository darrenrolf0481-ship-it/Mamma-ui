package com.example

import com.example.agent.AgentCircuitBreaker
import com.example.agent.AgentError
import com.example.agent.AgentWorkspace
import com.example.agent.LocalAgentServer
import com.example.agent.MamaGatewayBackend
import com.example.alarm.MamaAlarmId
import com.example.alarm.MamaAlarmPolicy
import com.example.alarm.MamaAlarmSnapshot
import com.example.agent.json
import com.example.data.local.ChatMessageEntity
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity
import com.example.data.network.MAX_API_RESPONSE_BYTES
import com.example.data.network.readStringBounded
import com.example.security.AppSettings
import com.example.security.EndpointValidator
import com.example.security.WebSearchProvider
import com.example.tools.ToolCallingOrchestrator
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MammaSecurityAndGatewayTest {

    private class FakeBackend : MamaGatewayBackend {
        override fun isSending(): Boolean = false
        override suspend fun messages(limit: Int): List<ChatMessageEntity> = emptyList()
        override suspend fun memories(): List<MemoryEntity> = emptyList()
        override suspend fun journals(): List<JournalEntryEntity> = emptyList()
        override fun cancelActiveChat() = Unit
        override suspend fun sendChat(prompt: String): Result<String> = Result.success("Mama reply to: $prompt")
    }

    private fun resolveTool(name: String): File {
        val candidates = listOf(File("../tools/$name"), File("tools/$name"))
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate tools/$name from ${File(".").absolutePath}")
    }

    @Test
    fun openRouterSearchNeverLeaksNonOpenRouterLlmKey() {
        val nonOrEndpoint = AppSettings(
            llmEndpointUrl = "https://api.openai.com/v1/chat/completions",
            llmApiKey = "sk-proj-not-openrouter",
            webSearchProvider = WebSearchProvider.OPENROUTER_SONAR,
            perplexityApiKey = ""
        )
        assertEquals("", nonOrEndpoint.resolveWebSearchApiKey())

        val nonOrKeyOnOrEndpoint = AppSettings(
            llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
            llmApiKey = "sk-ant-not-openrouter",
            webSearchProvider = WebSearchProvider.OPENROUTER_SONAR,
            perplexityApiKey = ""
        )
        assertEquals("", nonOrKeyOnOrEndpoint.resolveWebSearchApiKey())

        val validOrReuse = AppSettings(
            llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
            llmApiKey = "sk-or-v1-valid-openrouter-key",
            webSearchProvider = WebSearchProvider.OPENROUTER_SONAR,
            perplexityApiKey = ""
        )
        assertEquals("sk-or-v1-valid-openrouter-key", validOrReuse.resolveWebSearchApiKey())
    }

    @Test
    fun endpointValidatorBlocksIpv4MappedIpv6AndNonStandardPrivateIps() {
        assertTrue(EndpointValidator.isPrivateOrLocalHost("::ffff:127.0.0.1"))
        assertTrue(EndpointValidator.isPrivateOrLocalHost("::ffff:169.254.169.254"))
        assertTrue(EndpointValidator.isPrivateOrLocalHost("2130706433"))
        assertTrue(EndpointValidator.isPrivateOrLocalHost("0x7f000001"))
        assertTrue(EndpointValidator.isPrivateOrLocalHost("0177.0.0.1"))
        assertFalse(EndpointValidator.isPrivateOrLocalHost("example.com"))
    }

    @Test
    fun boundedResponseReaderRejectsOversizedPayload() {
        val small = "hello".toResponseBody()
        assertEquals("hello", small.readStringBounded(16, "Test"))

        val oversized = ByteArray(64) { 'a'.code.toByte() }.toResponseBody()
        try {
            oversized.readStringBounded(32, "Test")
            fail("Expected IOException for oversized response")
        } catch (_: IOException) {
            // expected
        }
        assertEquals(2 * 1024 * 1024, MAX_API_RESPONSE_BYTES)
    }

    @Test
    fun circuitBreakerStopsRunawayBurst() {
        val breaker = AgentCircuitBreaker(maxTurns = 10, burstLimit = 2, burstWindowSec = 15, failureLimit = 2)
        breaker.acquireTurn()
        breaker.acquireTurn()
        try {
            breaker.acquireTurn()
            fail("Expected burst trip")
        } catch (e: AgentError) {
            assertEquals("circuit_breaker_tripped", e.code)
            assertEquals(429, e.httpStatus)
        }
    }

    @Test
    fun localAgentServerScopesHard401AndMcpCliEndToEnd() = runBlocking {
        val incidentDir = Files.createTempDirectory("mama_gw_incidents_").toFile()
        try {
            val port = LocalAgentServer(incidentDir = incidentDir).use { server ->
                val ws = AgentWorkspace(
                    backend = FakeBackend(),
                    onRevokeChatToken = { reason -> server.revokeChatToken(reason) },
                    ttlRemainingProvider = { server.ttlRemainingSeconds() },
                    lastIncidentLogProvider = { server.lastIncidentLog.value }
                )
                server.start(ws::dispatch)
                val script = resolveTool("check_gateway.py")
                val proc = ProcessBuilder("python3", script.absolutePath)
                    .redirectErrorStream(true)
                    .apply {
                        environment()["MAMA_PORT"] = server.port.toString()
                        environment()["MAMA_TOKEN"] = server.adminToken
                        environment()["MAMA_CHAT_TOKEN"] = server.chatToken
                    }
                    .start()
                if (!proc.waitFor(45, TimeUnit.SECONDS)) {
                    proc.destroyForcibly()
                    fail("check_gateway.py timed out")
                }
                assertEquals(proc.inputStream.bufferedReader().readText(), 0, proc.exitValue())
                server.port
            }
            val deadlineMs = System.currentTimeMillis() + 1_000L
            var portClosed = false
            while (System.currentTimeMillis() < deadlineMs) {
                if (runCatching { Socket("127.0.0.1", port).close() }.isFailure) {
                    portClosed = true
                    break
                }
                Thread.sleep(20L)
            }
            assertTrue("Expected LocalAgentServer port $port to stop accepting connections within 1s of close()", portClosed)
        } finally {
            incidentDir.deleteRecursively()
        }
    }

    @Test
    fun localAgentServerDeadManTtlAutoExpiresAndDumpsSanitizedLog() = runBlocking {
        val incidentDir = Files.createTempDirectory("mama_ttl_incidents_").toFile()
        val latch = CountDownLatch(1)
        var logPath = ""
        val server = LocalAgentServer(
            ttlSeconds = 2,
            incidentDir = incidentDir,
            onAutoShutdown = { _, path ->
                logPath = path
                latch.countDown()
            }
        )
        try {
            val adminHex = server.adminToken
            val chatHex = server.chatToken
            server.start { _, _ -> json("ok" to true) }
            assertTrue("Expected TTL auto-shutdown", latch.await(6, TimeUnit.SECONDS))
            assertTrue(server.sessionExpired)
            assertTrue(File(logPath).isFile)
            val txt = File(logPath).readText()
            assertTrue(txt.contains("ttl_expired"))
            assertFalse(txt.contains(adminHex))
            assertFalse(txt.contains(chatHex))
        } finally {
            server.close()
            incidentDir.deleteRecursively()
        }
    }

    @Test
    fun mamaHomeAlarmClockEnforcesQuietHoursTimeoutAndJournalWrites() = runBlocking {
        val logDir = Files.createTempDirectory("mama_alarm_logs_").toFile()
        try {
            // 1. Scheduling math: 07:00 -> 08:00 is 1h; 08:00 -> next day 08:00 is 24h; weekly Sun 18:00
            val morningBefore = java.time.ZonedDateTime.of(2026, 12, 17, 7, 0, 0, 0, java.time.ZoneOffset.UTC)
            assertEquals(3_600_000L, MamaAlarmPolicy.computeNextDelayMillis(MamaAlarmId.MORNING_CHECK, morningBefore))
            val morningAt = java.time.ZonedDateTime.of(2026, 12, 17, 8, 0, 0, 0, java.time.ZoneOffset.UTC)
            assertEquals(24 * 3_600_000L, MamaAlarmPolicy.computeNextDelayMillis(MamaAlarmId.MORNING_CHECK, morningAt))
            assertTrue(MamaAlarmPolicy.computeNextDelayMillis(MamaAlarmId.WEEKLY_DIGEST, morningBefore) >= 3_600_000L)

            // 2. Quiet hours 23:00-07:00 skips wake unless overrideQuietHours=true
            val lateNight = java.time.ZonedDateTime.of(2026, 12, 17, 23, 30, 0, 0, java.time.ZoneOffset.UTC)
            var writes = 0
            val skipped = MamaAlarmPolicy.executeWake(
                alarm = MamaAlarmId.MORNING_CHECK,
                overrideQuietHours = false,
                useAiReflection = true,
                trigger = "scheduled_alarm",
                localNow = lateNight,
                logDir = logDir,
                readSnapshot = { MamaAlarmSnapshot(5, 2) },
                writeJournal = { _, _, _ -> writes++ },
                completeSingleTurnAi = { "should not run" }
            )
            assertEquals("skipped_quiet_hours", skipped.status)
            assertEquals(0, writes)

            // 3. Daytime wake with AI reflection writes to journal and logs dual JSONL receipts
            val eightAm = java.time.ZonedDateTime.of(2026, 12, 17, 8, 0, 0, 0, java.time.ZoneOffset.UTC)
            var savedTitle = ""
            var savedBody = ""
            val okAi = MamaAlarmPolicy.executeWake(
                alarm = MamaAlarmId.MORNING_CHECK,
                overrideQuietHours = false,
                useAiReflection = true,
                trigger = "scheduled_alarm",
                localNow = eightAm,
                logDir = logDir,
                readSnapshot = { MamaAlarmSnapshot(12, 4, listOf("Porch Light")) },
                writeJournal = { _, title, body ->
                    writes++
                    savedTitle = title
                    savedBody = body
                },
                completeSingleTurnAi = { "Good morning — resonance steady, porch light on." }
            )
            assertEquals("ok", okAi.status)
            assertTrue(okAi.usedAi)
            assertEquals(1, writes)
            assertTrue(savedTitle.contains("Morning Check"))
            assertTrue(savedBody.contains("porch light on"))

            // 4. Offline fallback still writes local check-in cleanly
            val okFallback = MamaAlarmPolicy.executeWake(
                alarm = MamaAlarmId.NIGHTLY_CONSOLIDATION,
                overrideQuietHours = false,
                useAiReflection = true,
                trigger = "scheduled_alarm",
                localNow = java.time.ZonedDateTime.of(2026, 12, 17, 22, 0, 0, 0, java.time.ZoneOffset.UTC),
                logDir = logDir,
                readSnapshot = { MamaAlarmSnapshot(12, 5) },
                writeJournal = { _, _, body ->
                    writes++
                    savedBody = body
                },
                completeSingleTurnAi = { null }
            )
            assertEquals("ok", okFallback.status)
            assertFalse(okFallback.usedAi)
            assertEquals(2, writes)
            assertTrue(savedBody.contains("12 memories"))

            // 5. Hard wake timeout FREEZES (never writes a half-answer) and goes back to sleep
            var timeoutWrites = 0
            val timedOut = MamaAlarmPolicy.executeWake(
                alarm = MamaAlarmId.WEEKLY_DIGEST,
                overrideQuietHours = true,
                useAiReflection = true,
                trigger = "manual_ui",
                localNow = eightAm,
                logDir = logDir,
                timeoutMs = 1_000L,
                readSnapshot = { MamaAlarmSnapshot(1, 1) },
                writeJournal = { _, _, _ -> timeoutWrites++ },
                completeSingleTurnAi = {
                    kotlinx.coroutines.delay(5_000L)
                    "too late"
                }
            )
            assertEquals("timeout", timedOut.status)
            assertEquals("Timeout must FREEZE and never write a half-answer", 0, timeoutWrites)

            // 6. Missed-fire detection + honest receipt + continuity prompt recall
            val scheduledMs = 1_700_000_000_000L
            assertFalse(MamaAlarmPolicy.detectMissedFire(scheduledMs, lastRunMs = scheduledMs + 1000L, nowMs = scheduledMs + 3_600_000L))
            assertFalse(MamaAlarmPolicy.detectMissedFire(scheduledMs, lastRunMs = 0L, nowMs = scheduledMs + 5 * 60_000L))
            assertTrue(MamaAlarmPolicy.detectMissedFire(scheduledMs, lastRunMs = 0L, nowMs = scheduledMs + 20 * 60_000L))
            val missedReceipt = MamaAlarmPolicy.recordMissedFireReceipt(
                MamaAlarmId.MORNING_CHECK,
                scheduledMs,
                scheduledMs + 20 * 60_000L,
                logDir
            )
            assertEquals("missed_fire", missedReceipt.status)
            val promptWithRecall = MamaAlarmPolicy.buildWakePrompt(
                MamaAlarmId.MORNING_CHECK,
                "2026-12-17",
                MamaAlarmSnapshot(
                    memoryCount = 158,
                    journalCount = 99,
                    yesterdayJournalExcerpt = "Keep porch light warm and finish bridge audit",
                    missedAlarmNotices = listOf(missedReceipt.summary)
                )
            )
            assertTrue(promptWithRecall.contains("Keep porch light warm"))
            assertTrue(promptWithRecall.contains("Honest missed-fire log"))

            // 7. Journal write-through date extraction & strict Mama-only separation (blocks seven/titan)
            assertEquals(
                "2026-12-15",
                ToolCallingOrchestrator.extractJournalDate(title = "Journal — 2026-12-15 reflection")
            )
            val mamaMirror = ToolCallingOrchestrator.extractMcpJournalWriteThrough(
                remoteToolName = "add_episode",
                args = mapOf(
                    "group_id" to "mamma-shadow",
                    "name" to "Journal 2026-12-15",
                    "episode_body" to "Porch light steady on Dec 15.",
                    "tags" to "journal"
                )
            )
            assertTrue(mamaMirror != null && mamaMirror.first == "2026-12-15")
            val blockedSeven = ToolCallingOrchestrator.extractMcpJournalWriteThrough(
                remoteToolName = "add_episode",
                args = mapOf(
                    "group_id" to "seven-shadow",
                    "name" to "Journal 2026-12-15",
                    "episode_body" to "Seven's separate journal",
                    "tags" to "journal"
                )
            )
            assertEquals("Must never mirror Seven/Titan into Mama's Journal", null, blockedSeven)

            // 8. Dual metadata-only JSONL receipts written
            val loungeLog = File(logDir, "starcity_lounge_runs.jsonl")
            val shadowLog = File(logDir, "mamma_shadow_runs.jsonl")
            assertTrue(loungeLog.isFile)
            assertTrue(shadowLog.isFile)
            assertTrue(shadowLog.readText().contains("missed_fire"))
            assertTrue(shadowLog.readText().contains("mama_home_alarm"))
        } finally {
            logDir.deleteRecursively()
        }
    }

    @Test
    fun supermemoryDualWriteAndUnifiedJournalRecall() {
        // 1. Dated Supermemory note under Mama's tag mirrors into visible Journal
        val dated = ToolCallingOrchestrator.extractSupermemoryJournalWriteThrough(
            content = "2026-12-17 live test note: Live bridge test confirmed — Darren installed 5e838ad",
            containerTag = "darren-sage",
        )
        assertTrue(dated != null && dated.first == "2026-12-17")

        // 2. Undated journal reflection mirrors to fallback date
        val fallback = java.time.LocalDate.of(2026, 12, 17)
        val journalHint = ToolCallingOrchestrator.extractSupermemoryJournalWriteThrough(
            content = "Morning check reflection: kettle on, steady resonance.",
            containerTag = "darren-sage",
            fallbackDate = fallback,
        )
        assertTrue(journalHint != null && journalHint.first == "2026-12-17")

        // 3. Plain non-dated fact does NOT pollute Journal (still mirrors to local Memory Vault)
        val plainFact = ToolCallingOrchestrator.extractSupermemoryJournalWriteThrough(
            content = "Darren prefers dark roast coffee in the morning.",
            containerTag = "darren-sage",
        )
        assertEquals(null, plainFact)

        // 4. Strictly blocks Seven (sage-7 / seven) and Titan container tags
        assertEquals(
            null,
            ToolCallingOrchestrator.extractSupermemoryJournalWriteThrough(
                content = "2026-12-17 journal entry for Seven",
                containerTag = "sage-7",
            ),
        )
        assertEquals(
            null,
            ToolCallingOrchestrator.extractSupermemoryJournalWriteThrough(
                content = "2026-12-17 journal entry for Titan",
                containerTag = "titan-main",
            ),
        )

        // 5. Unified memory_search / supermemory_search finds local Room Journal entries
        val journals = listOf(
            com.example.data.local.JournalEntryEntity(
                date = "2026-12-17",
                title = "Morning Check (2026-12-17)",
                body = "Morning, love — alarm's done, feet on the floor, kettle on.",
                updatedAt = 1_797_516_004_918L,
            ),
            com.example.data.local.JournalEntryEntity(
                date = "2026-12-13",
                title = "Mama Journal — 2026-12-13",
                body = "Pulse Ring avatar saved.",
                updatedAt = 1_797_127_006_861L,
            ),
        )
        val matched = com.example.data.CompanionRepository.matchLocalJournals(
            allJournals = journals,
            tokens = setOf("2026", "12", "17", "morning", "check"),
            limit = 3,
        )
        assertTrue(matched.isNotEmpty())
        assertEquals("2026-12-17", matched.first().date)

        val exactOnly = com.example.data.CompanionRepository.matchLocalJournals(
            allJournals = journals,
            tokens = setOf("morning", "kettle"),
            limit = 3,
        )
        assertEquals(1, exactOnly.size)
        assertEquals("2026-12-17", exactOnly.first().date)

        val formatted = com.example.data.CompanionRepository.formatUnifiedMemorySearchResults(
            localMatches = emptyList(),
            supermemoryHits = emptyList(),
            hasAnyLocalMemories = true,
            supermemoryReady = true,
            journalMatches = matched,
        )
        assertTrue(formatted.contains("[Journal 2026-12-17]"))
        assertTrue(formatted.contains("kettle on"))
    }

    @Test
    fun recoversCleanlyWhenModelExhaustsToolRoundsWithEmptyFinalReply() = runBlocking {
        var gatewayCalls = 0
        var sawRecoveryDigest = false
        val gateway = object : com.example.data.network.ChatCompletionGateway {
            override suspend fun sendChatCompletionTurn(
                endpointUrl: String,
                modelId: String,
                apiKey: String,
                messages: List<com.example.data.network.OpenAiChatMessage>,
                tools: List<com.example.data.network.OpenAiToolDefinition>,
                attachedImageJpeg: ByteArray?,
            ): Result<com.example.data.network.LlmTurnResponse> {
                gatewayCalls++
                // If this is the tool-free recovery digest call (no role=="tool" messages), synthesize reply!
                val hasRawToolMessages = messages.any { it.role == "tool" }
                val lastUser = messages.lastOrNull { it.role == "user" }?.content.orEmpty()
                if (tools.isEmpty() && !hasRawToolMessages && lastUser.contains("Summary of tool results")) {
                    sawRecoveryDigest = true
                    return Result.success(
                        com.example.data.network.LlmTurnResponse(
                            content = "Recovered summary from inspected files.",
                            toolCalls = emptyList(),
                        )
                    )
                }
                // Otherwise simulate a model that keeps trying to emit tool_calls with null content
                // even on the final forced round!
                return Result.success(
                    com.example.data.network.LlmTurnResponse(
                        content = null,
                        toolCalls = listOf(
                            com.example.data.network.OpenAiToolCall(
                                id = "call_$gatewayCalls",
                                function = com.example.data.network.OpenAiToolCallFunction(
                                    name = "memory_search",
                                    arguments = """{"query":"4d8e4f0"}""",
                                ),
                            )
                        ),
                    )
                )
            }
        }
        val env = object : com.example.tools.ToolExecutionEnvironment {
            override suspend fun recordDiagnostic(action: com.example.security.DiagnosticAction, ok: Boolean) = Unit
            override suspend fun memorySearch(query: String, limit: Int): String = "Found commit 4d8e4f0 notes."
            override suspend fun memorySave(title: String, body: String, tags: String, pinned: Boolean): String = "ok"
            override suspend fun journalRead(date: String?, limit: Int): String = "ok"
            override suspend fun journalWrite(date: String, title: String, body: String): String = "ok"
            override suspend fun readDeviceStatus(): Result<String> = Result.success("ok")
            override suspend fun readCoarseLocation(): Result<String> = Result.success("ok")
            override suspend fun speakText(text: String): Result<Unit> = Result.success(Unit)
            override suspend fun perplexitySearch(query: String, apiKey: String, model: String): Result<String> = Result.success("ok")
            override suspend fun githubListFiles(ownerRepo: String, path: String, ref: String?, pat: String): Result<String> = Result.success("ok")
            override suspend fun githubGetFile(ownerRepo: String, path: String, ref: String?, pat: String): Result<String> = Result.success("ok")
            override suspend fun mcpListTools(serverUrl: String, bearerToken: String): Result<List<com.example.tools.McpDiscoveredTool>> = Result.success(emptyList())
            override suspend fun mcpCallTool(serverUrl: String, bearerToken: String, toolName: String, arguments: Map<String, Any?>): Result<String> = Result.success("ok")
            override suspend fun supermemorySearch(query: String, apiKey: String, containerTag: String, limit: Int): Result<String> = Result.success("ok")
            override suspend fun supermemoryAdd(content: String, apiKey: String, containerTag: String): Result<String> = Result.success("ok")
        }
        val orchestrator = ToolCallingOrchestrator(gateway, env)
        val res = orchestrator.runConversation(
            settings = AppSettings(
                llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
                llmModelId = "test-model",
                llmApiKey = "sk-test-12345678",
                llmFallbackModels = "",
            ),
            initialMessages = listOf(
                com.example.data.network.OpenAiChatMessage(role = "system", content = "You are Mama."),
                com.example.data.network.OpenAiChatMessage(role = "user", content = "Review 4d8e4f0"),
            ),
        )
        assertTrue("Expected recovery to succeed instead of empty final reply: ${res.exceptionOrNull()}", res.isSuccess)
        assertTrue("Expected tool-free synthesis recovery path to run", sawRecoveryDigest)
        assertEquals("Recovered summary from inspected files.", res.getOrNull())
    }

    @Test
    fun sanitizesLeakedToolCallTagsAndFallsBackOnBareToolCallReply() = runBlocking {
        // 1. Bare / dangling <tool_call> returns null so fallback triggers
        assertEquals(null, ToolCallingOrchestrator.sanitizeAssistantReply("<tool_call>"))
        assertEquals(null, ToolCallingOrchestrator.sanitizeAssistantReply("<tool_call>{\"name\":\"memory_search\"}</tool_call>"))
        // 2. Strips leaked <tool_call> / <think> while keeping real human reply
        assertEquals(
            "Porch light on.",
            ToolCallingOrchestrator.sanitizeAssistantReply("<think>checking</think><tool_call>{\"name\":\"x\"}</tool_call>\nPorch light on."),
        )

        // 3. End-to-end: primary model emits literal "<tool_call>", fallback model answers cleanly
        val modelsCalled = mutableListOf<String>()
        val gateway = object : com.example.data.network.ChatCompletionGateway {
            override suspend fun sendChatCompletionTurn(
                endpointUrl: String,
                modelId: String,
                apiKey: String,
                messages: List<com.example.data.network.OpenAiChatMessage>,
                tools: List<com.example.data.network.OpenAiToolDefinition>,
                attachedImageJpeg: ByteArray?,
            ): Result<com.example.data.network.LlmTurnResponse> {
                modelsCalled += modelId
                return if (modelId == "primary-leaky") {
                    Result.success(com.example.data.network.LlmTurnResponse(content = "<tool_call>", toolCalls = emptyList()))
                } else {
                    Result.success(com.example.data.network.LlmTurnResponse(content = "Clean reply from fallback.", toolCalls = emptyList()))
                }
            }
        }
        val env = object : com.example.tools.ToolExecutionEnvironment {
            override suspend fun recordDiagnostic(action: com.example.security.DiagnosticAction, ok: Boolean) = Unit
            override suspend fun memorySearch(query: String, limit: Int): String = "ok"
            override suspend fun memorySave(title: String, body: String, tags: String, pinned: Boolean): String = "ok"
            override suspend fun journalRead(date: String?, limit: Int): String = "ok"
            override suspend fun journalWrite(date: String, title: String, body: String): String = "ok"
            override suspend fun readDeviceStatus(): Result<String> = Result.success("ok")
            override suspend fun readCoarseLocation(): Result<String> = Result.success("ok")
            override suspend fun speakText(text: String): Result<Unit> = Result.success(Unit)
            override suspend fun perplexitySearch(query: String, apiKey: String, model: String): Result<String> = Result.success("ok")
            override suspend fun githubListFiles(ownerRepo: String, path: String, ref: String?, pat: String): Result<String> = Result.success("ok")
            override suspend fun githubGetFile(ownerRepo: String, path: String, ref: String?, pat: String): Result<String> = Result.success("ok")
            override suspend fun mcpListTools(serverUrl: String, bearerToken: String): Result<List<com.example.tools.McpDiscoveredTool>> = Result.success(emptyList())
            override suspend fun mcpCallTool(serverUrl: String, bearerToken: String, toolName: String, arguments: Map<String, Any?>): Result<String> = Result.success("ok")
            override suspend fun supermemorySearch(query: String, apiKey: String, containerTag: String, limit: Int): Result<String> = Result.success("ok")
            override suspend fun supermemoryAdd(content: String, apiKey: String, containerTag: String): Result<String> = Result.success("ok")
        }
        val orchestrator = ToolCallingOrchestrator(gateway, env)
        val res = orchestrator.runConversation(
            settings = AppSettings(
                llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
                llmModelId = "primary-leaky",
                llmFallbackModels = "fallback-clean",
                llmApiKey = "sk-test-12345678",
            ),
            initialMessages = listOf(
                com.example.data.network.OpenAiChatMessage(role = "user", content = "Check in"),
            ),
        )
        assertTrue(res.isSuccess)
        assertEquals("Clean reply from fallback.", res.getOrNull())
        assertEquals(listOf("primary-leaky", "fallback-clean"), modelsCalled)

        // 4. Qwen3/Nemotron inline XML <tool_call><function=github_get_file>...</tool_call> is EXECUTED cleanly!
        var fetchedRepo = ""
        var fetchedPath = ""
        var xmlRound = 0
        val xmlGateway = object : com.example.data.network.ChatCompletionGateway {
            override suspend fun sendChatCompletionTurn(
                endpointUrl: String,
                modelId: String,
                apiKey: String,
                messages: List<com.example.data.network.OpenAiChatMessage>,
                tools: List<com.example.data.network.OpenAiToolDefinition>,
                attachedImageJpeg: ByteArray?,
            ): Result<com.example.data.network.LlmTurnResponse> {
                return if (xmlRound++ == 0) {
                    Result.success(
                        com.example.data.network.LlmTurnResponse(
                            content = """
                                <tool_call>
                                <function=github_get_file>
                                <parameter=repo>
                                darrenrolf0481-ship-it/Bot
                                </parameter>
                                <parameter=path>
                                app/src/main/java/com/example/model/AgentSkills.kt
                                </parameter>
                                </function>
                                </tool_call>
                            """.trimIndent(),
                            toolCalls = emptyList(),
                        )
                    )
                } else {
                    val toolOut = messages.lastOrNull { it.role == "tool" }?.content.orEmpty()
                    Result.success(
                        com.example.data.network.LlmTurnResponse(
                            content = "Read AgentSkills.kt cleanly: $toolOut",
                            toolCalls = emptyList(),
                        )
                    )
                }
            }
        }
        val xmlEnv = object : com.example.tools.ToolExecutionEnvironment {
            override suspend fun recordDiagnostic(action: com.example.security.DiagnosticAction, ok: Boolean) = Unit
            override suspend fun memorySearch(query: String, limit: Int): String = "ok"
            override suspend fun memorySave(title: String, body: String, tags: String, pinned: Boolean): String = "ok"
            override suspend fun journalRead(date: String?, limit: Int): String = "ok"
            override suspend fun journalWrite(date: String, title: String, body: String): String = "ok"
            override suspend fun readDeviceStatus(): Result<String> = Result.success("ok")
            override suspend fun readCoarseLocation(): Result<String> = Result.success("ok")
            override suspend fun speakText(text: String): Result<Unit> = Result.success(Unit)
            override suspend fun perplexitySearch(query: String, apiKey: String, model: String): Result<String> = Result.success("ok")
            override suspend fun githubListFiles(ownerRepo: String, path: String, ref: String?, pat: String): Result<String> = Result.success("ok")
            override suspend fun githubGetFile(ownerRepo: String, path: String, ref: String?, pat: String): Result<String> {
                fetchedRepo = ownerRepo
                fetchedPath = path
                return Result.success("val BuiltInAgentSkills = listOf(10 skills)")
            }
            override suspend fun mcpListTools(serverUrl: String, bearerToken: String): Result<List<com.example.tools.McpDiscoveredTool>> = Result.success(emptyList())
            override suspend fun mcpCallTool(serverUrl: String, bearerToken: String, toolName: String, arguments: Map<String, Any?>): Result<String> = Result.success("ok")
            override suspend fun supermemorySearch(query: String, apiKey: String, containerTag: String, limit: Int): Result<String> = Result.success("ok")
            override suspend fun supermemoryAdd(content: String, apiKey: String, containerTag: String): Result<String> = Result.success("ok")
        }
        val xmlRes = ToolCallingOrchestrator(xmlGateway, xmlEnv).runConversation(
            settings = AppSettings(
                llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
                llmModelId = "qwen-xml-model",
                llmApiKey = "sk-test-12345678",
                githubEnabled = true,
            ),
            initialMessages = listOf(
                com.example.data.network.OpenAiChatMessage(role = "user", content = "Inspect AgentSkills.kt"),
            ),
        )
        assertTrue("Inline XML tool call should execute cleanly: ${xmlRes.exceptionOrNull()}", xmlRes.isSuccess)
        assertEquals("darrenrolf0481-ship-it/Bot", fetchedRepo)
        assertEquals("app/src/main/java/com/example/model/AgentSkills.kt", fetchedPath)
        assertTrue(xmlRes.getOrNull().orEmpty().contains("BuiltInAgentSkills"))
    }
}
