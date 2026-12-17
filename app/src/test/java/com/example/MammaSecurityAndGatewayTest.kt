package com.example

import com.example.agent.AgentCircuitBreaker
import com.example.agent.AgentError
import com.example.agent.AgentWorkspace
import com.example.agent.LocalAgentServer
import com.example.agent.MamaGatewayBackend
import com.example.agent.json
import com.example.data.local.ChatMessageEntity
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity
import com.example.data.network.MAX_API_RESPONSE_BYTES
import com.example.data.network.readStringBounded
import com.example.security.AppSettings
import com.example.security.EndpointValidator
import com.example.security.WebSearchProvider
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
        override fun messages(): List<ChatMessageEntity> = emptyList()
        override fun memories(): List<MemoryEntity> = emptyList()
        override fun journals(): List<JournalEntryEntity> = emptyList()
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
            assertTrue(runCatching { Socket("127.0.0.1", port).close() }.isFailure)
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
}
