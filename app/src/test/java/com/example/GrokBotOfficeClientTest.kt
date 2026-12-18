package com.example

import com.example.agent.AgentJson
import com.example.agent.GrokBotOfficeClient
import com.example.agent.GrokBotOfficeParser
import com.example.agent.GrokBotOfficeSession
import com.example.data.network.ChatCompletionGateway
import com.example.data.network.OpenAiChatMessage
import com.example.data.network.OpenAiToolCall
import com.example.data.network.OpenAiToolCallFunction
import com.example.data.network.OpenAiToolDefinition
import com.example.data.network.LlmTurnResponse
import com.example.security.AppSettings
import com.example.security.DiagnosticAction
import com.example.tools.McpDiscoveredTool
import com.example.tools.ToolCallingOrchestrator
import com.example.tools.ToolExecutionEnvironment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class GrokBotOfficeClientTest {

    private class FakeGrokBotServer(
        private val tamperServerProof: Boolean = false,
        private val handler: (String, Map<String, Any?>) -> Map<String, Any?>,
    ) : Closeable {
        private val random = SecureRandom()
        val keyBytes = ByteArray(32).also(random::nextBytes)
        val tokenHex = keyBytes.joinToString("") { "%02x".format(it) }
        private val serverSocket = ServerSocket(0, 8, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        val port = serverSocket.localPort
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        init {
            scope.launch {
                while (!serverSocket.isClosed) {
                    val sock = try {
                        serverSocket.accept()
                    } catch (_: Exception) {
                        break
                    }
                    launch {
                        sock.use { s ->
                            try {
                                val input = DataInputStream(s.getInputStream())
                                val output = DataOutputStream(s.getOutputStream())
                                val clientNonce = ByteArray(32).also(input::readFully)
                                val serverNonce = ByteArray(32).also(random::nextBytes)
                                val challenge = clientNonce + serverNonce
                                val proof = hmac("server", challenge).also {
                                    if (tamperServerProof) it[0] = (it[0].toInt() xor 0xFF).toByte()
                                }
                                output.write(serverNonce + proof)
                                output.flush()
                                val clientAnswer = ByteArray(32).also(input::readFully)
                                if (!MessageDigest.isEqual(clientAnswer, hmac("client", challenge))) return@use
                                val size = input.readInt()
                                val reqBytes = ByteArray(size).also(input::readFully)
                                val req = AgentJson.parseObject(reqBytes.toString(Charsets.UTF_8))
                                val name = req["name"]?.toString().orEmpty()
                                @Suppress("UNCHECKED_CAST")
                                val args = req["arguments"] as? Map<String, Any?> ?: emptyMap()
                                val result = handler(name, args)
                                val body = AgentJson.encode(mapOf("ok" to true, "result" to result))
                                output.write(body.toByteArray(Charsets.UTF_8))
                                output.flush()
                            } catch (_: Exception) {
                                // Closed or rejected by client
                            }
                        }
                    }
                }
            }
        }

        private fun hmac(role: String, challenge: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").run {
                init(SecretKeySpec(keyBytes, "HmacSHA256"))
                update(role.toByteArray(Charsets.UTF_8))
                doFinal(challenge)
            }

        override fun close() {
            scope.cancel()
            runCatching { serverSocket.close() }
        }
    }

    private val sampleHex = "a".repeat(64)

    @Test
    fun parserAcceptsCanonicalUriExportAndPair() {
        val uriRes = GrokBotOfficeParser.parse(
            "grokbot-office://mama_office@127.0.0.1:41234?token=$sampleHex",
            expectedLane = "mama_office",
        )
        assertTrue(uriRes.isSuccess)
        assertEquals(41234, uriRes.getOrThrow().port)
        assertEquals(32, uriRes.getOrThrow().keyBytes.size)

        val exportRes = GrokBotOfficeParser.parse(
            "export GROKBOT_PORT=45678 GROKBOT_TOKEN=$sampleHex",
            expectedLane = "mama_office",
        )
        assertTrue(exportRes.isSuccess)
        assertEquals(45678, exportRes.getOrThrow().port)

        val pairRes = GrokBotOfficeParser.parse("48888:$sampleHex", expectedLane = "mama_office")
        assertTrue(pairRes.isSuccess)
        assertEquals(48888, pairRes.getOrThrow().port)
    }

    @Test
    fun parserBlocksWrongLaneAndNonLoopbackSsrf() {
        val wrongLane = GrokBotOfficeParser.parse(
            "grokbot-office://seven_office@127.0.0.1:41234?token=$sampleHex",
            expectedLane = "mama_office",
        )
        assertTrue(wrongLane.isFailure)
        assertTrue(wrongLane.exceptionOrNull()!!.message!!.contains("Wrong Office lane"))

        val ssrf = GrokBotOfficeParser.parse(
            "grokbot-office://mama_office@192.168.1.50:41234?token=$sampleHex",
            expectedLane = "mama_office",
        )
        assertTrue(ssrf.isFailure)
        assertTrue(ssrf.exceptionOrNull()!!.message!!.contains("non-loopback"))

        val badToken = GrokBotOfficeParser.parse("41234:deadbeef", expectedLane = "mama_office")
        assertTrue(badToken.isFailure)
    }

    @Test
    fun connectAndVerifyChecksMutualHmacAndRejectsWrongLane() = runBlocking {
        FakeGrokBotServer { name, _ ->
            assertEquals("status", name)
            mapOf(
                "lane" to "seven_office",
                "workspace" to "seven-office",
                "draftOnly" to true,
                "provider" to "OPENROUTER",
            )
        }.use { server ->
            val session = GrokBotOfficeSession(
                expectedLane = "mama_office",
                expectedWorkspace = "mama-office",
                displayName = "Mama Office",
                client = GrokBotOfficeClient(),
                pollIntervalMs = 10L,
            )
            val res = session.connectAndVerify("export GROKBOT_PORT=${server.port} GROKBOT_TOKEN=${server.tokenHex}")
            assertTrue(res.isFailure)
            assertFalse(session.isConnected)
            assertTrue(res.exceptionOrNull()!!.message!!.contains("Lane mismatch"))
        }
    }

    @Test
    fun connectRejectsTamperedServerHmac() = runBlocking {
        FakeGrokBotServer(tamperServerProof = true) { _, _ ->
            mapOf("lane" to "mama_office", "draftOnly" to true)
        }.use { server ->
            val session = GrokBotOfficeSession(
                expectedLane = "mama_office",
                expectedWorkspace = "mama-office",
                displayName = "Mama Office",
                client = GrokBotOfficeClient(),
            )
            val res = session.connectAndVerify("grokbot-office://mama_office@127.0.0.1:${server.port}?token=${server.tokenHex}")
            assertTrue(res.isFailure)
            assertFalse(session.isConnected)
            assertTrue(res.exceptionOrNull()!!.message!!.contains("authentication failed"))
        }
    }

    @Test
    fun liveAskPollsToCompletionAndFlushWipesSession() = runBlocking {
        val statusPollCount = AtomicInteger(0)
        val flushed = AtomicInteger(0)
        FakeGrokBotServer { name, args ->
            when (name) {
                "status" -> {
                    val count = statusPollCount.incrementAndGet()
                    mapOf(
                        "lane" to "mama_office",
                        "workspace" to "mama-office",
                        "draftOnly" to true,
                        "provider" to "OPENROUTER",
                        "threadId" to "t-mama-1",
                        "turnId" to 7L,
                        "turnStatus" to if (count >= 3) "completed" else "running",
                        "replyId" to "m-2",
                        "streamingText" to if (count >= 3) "Draft ready." else "Working...",
                        "budget" to mapOf("turnsUsed" to 1, "maxTurns" to 8, "tripped" to false, "tripReason" to ""),
                    )
                }
                "send" -> {
                    assertEquals("Draft a weekly plan", args["prompt"])
                    mapOf(
                        "lane" to "mama_office",
                        "workspace" to "mama-office",
                        "draftOnly" to true,
                        "threadId" to "t-mama-1",
                        "turnId" to 7L,
                        "turnStatus" to "running",
                    )
                }
                "messages" -> mapOf(
                    "total" to 2,
                    "messages" to listOf(
                        mapOf("id" to "m-1", "role" to "USER", "content" to "Draft a weekly plan"),
                        mapOf("id" to "m-2", "role" to "ASSISTANT", "content" to "Here is your drafted weekly plan."),
                    ),
                )
                "flush_session" -> {
                    flushed.incrementAndGet()
                    mapOf("flushedThreads" to 1, "activeSkillsCleared" to true)
                }
                else -> emptyMap()
            }
        }.use { server ->
            val session = GrokBotOfficeSession(
                expectedLane = "mama_office",
                expectedWorkspace = "mama-office",
                displayName = "Mama Office",
                client = GrokBotOfficeClient(),
                pollIntervalMs = 10L,
                maxAskPolls = 10,
            )

            val connectRes = session.connectAndVerify(
                "grokbot-office://mama_office@127.0.0.1:${server.port}?token=${server.tokenHex}",
            )
            assertTrue(connectRes.isSuccess)
            assertTrue(session.isConnected)

            // Mutating action must be blocked client-side
            val blockedMutate = session.executeToolAction("delete", mapOf("thread_id" to "t-mama-1"))
            assertTrue(blockedMutate.isFailure)

            // Ask runs send -> poll -> messages
            val askRes = session.executeToolAction("ask", mapOf("prompt" to "Draft a weekly plan"))
            assertTrue(askRes.isSuccess)
            val reply = askRes.getOrThrow()
            assertTrue(reply.contains("Here is your drafted weekly plan."))
            assertTrue(reply.contains("t-mama-1"))
            assertFalse(reply.contains(server.tokenHex))

            // Flush & disconnect wipes local RAM key
            val flushRes = session.flushAndDisconnect()
            assertTrue(flushRes.isSuccess)
            assertEquals(1, flushed.get())
            assertFalse(session.isConnected)
            assertTrue(session.executeToolAction("status", emptyMap()).isFailure)
        }
    }

    @Test
    fun orchestratorOnlyExposesAndRunsGrokBotOfficeWhenConnected() = runBlocking {
        var officeConnected = false
        val diagnostics = mutableListOf<Pair<DiagnosticAction, Boolean>>()
        val env = object : ToolExecutionEnvironment {
            override suspend fun recordDiagnostic(action: DiagnosticAction, ok: Boolean) {
                diagnostics += action to ok
            }
            override suspend fun memorySearch(query: String, limit: Int) = ""
            override suspend fun memorySave(title: String, body: String, tags: String, pinned: Boolean) = ""
            override suspend fun journalRead(date: String?, limit: Int) = ""
            override suspend fun journalWrite(date: String, title: String, body: String) = ""
            override suspend fun readDeviceStatus() = Result.success("")
            override suspend fun readCoarseLocation() = Result.success("")
            override suspend fun speakText(text: String) = Result.success(Unit)
            override suspend fun perplexitySearch(query: String, apiKey: String, model: String) = Result.success("")
            override suspend fun githubListFiles(ownerRepo: String, path: String, ref: String?, pat: String) = Result.success("")
            override suspend fun githubGetFile(ownerRepo: String, path: String, ref: String?, pat: String) = Result.success("")
            override suspend fun mcpListTools(serverUrl: String, bearerToken: String) = Result.success(emptyList<McpDiscoveredTool>())
            override suspend fun mcpCallTool(serverUrl: String, bearerToken: String, toolName: String, arguments: Map<String, Any?>) = Result.success("")
            override suspend fun supermemorySearch(query: String, apiKey: String, containerTag: String, limit: Int) = Result.success("")
            override suspend fun supermemoryAdd(content: String, apiKey: String, containerTag: String) = Result.success("")
            override fun isGrokBotOfficeConnected(): Boolean = officeConnected
            override suspend fun callGrokBotOffice(action: String, args: Map<String, Any?>): Result<String> =
                Result.success("OFFICE_OK:$action")
        }

        val dummyGateway = object : ChatCompletionGateway {
            private var turn = 0
            override suspend fun sendChatCompletionTurn(
                endpointUrl: String,
                modelId: String,
                apiKey: String,
                messages: List<OpenAiChatMessage>,
                tools: List<OpenAiToolDefinition>,
                attachedImageJpeg: ByteArray?,
            ): Result<LlmTurnResponse> {
                turn++
                return if (turn == 1) {
                    Result.success(
                        LlmTurnResponse(
                            content = "",
                            toolCalls = listOf(
                                OpenAiToolCall(
                                    id = "call_1",
                                    function = OpenAiToolCallFunction(
                                        name = ToolCallingOrchestrator.TOOL_GROKBOT_OFFICE,
                                        arguments = """{"action":"status"}""",
                                    ),
                                ),
                            ),
                        ),
                    )
                } else {
                    val toolMsg = messages.lastOrNull { it.role == "tool" }?.content.orEmpty()
                    Result.success(LlmTurnResponse(content = "FINAL:$toolMsg"))
                }
            }
        }

        val orchestrator = ToolCallingOrchestrator(dummyGateway, env)
        val settings = AppSettings(llmEndpointUrl = "https://example.com/v1/chat/completions", llmModelId = "test")

        // Disconnected: tool must NOT be offered
        val (toolsOff, _) = orchestrator.buildAvailableTools(settings)
        assertFalse(toolsOff.any { it.function.name == ToolCallingOrchestrator.TOOL_GROKBOT_OFFICE })

        // Connected: tool IS offered and executes cleanly
        officeConnected = true
        val (toolsOn, _) = orchestrator.buildAvailableTools(settings)
        assertTrue(toolsOn.any { it.function.name == ToolCallingOrchestrator.TOOL_GROKBOT_OFFICE })

        val convo = orchestrator.runConversation(
            settings = settings,
            initialMessages = listOf(OpenAiChatMessage(role = "user", content = "Check office")),
        )
        assertTrue(convo.isSuccess)
        assertTrue(convo.getOrThrow().contains("OFFICE_OK:status"))
        assertTrue(diagnostics.any { it.first == DiagnosticAction.GROKBOT_OFFICE && it.second })
    }
}
