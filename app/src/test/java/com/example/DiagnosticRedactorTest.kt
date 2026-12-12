package com.example

import com.example.security.DiagnosticAction
import com.example.security.DiagnosticRedactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticRedactorTest {

    @Test
    fun safeDiagnosticRecordContainsOnlyTimestampActionAndStatus() {
        val record = DiagnosticRedactor.createSafeRecord(
            action = DiagnosticAction.CHAT_SEND,
            ok = true,
            timestampMs = 1_700_000_000_000L,
        )
        val line = record.toLogLine()
        assertTrue(line.contains("chat_send"))
        assertTrue(line.endsWith("| OK"))
        assertEquals(3, line.split("|").size)
    }

    @Test
    fun redactSecretsScrubsBearerAndApiKeyPatterns() {
        val leaked = "Authorization: Bearer abc123.def456_ghi failed for key sk-or-v1-9876543210abcdef"
        val redacted = DiagnosticRedactor.redactSecrets(leaked)

        assertFalse(redacted.contains("abc123.def456_ghi"))
        assertFalse(redacted.contains("sk-or-v1-9876543210abcdef"))
        assertTrue(redacted.contains("[REDACTED]"))
    }

    @Test
    fun maskSecretHidesKeyMaterial() {
        assertEquals("Not set", DiagnosticRedactor.maskSecret(""))
        assertEquals("••••••", DiagnosticRedactor.maskSecret("12345"))
        val masked = DiagnosticRedactor.maskSecret("sk-or-v1-abcdef1234567890")
        assertEquals("••••••7890", masked)
        assertFalse(masked.contains("sk-or-v1"))
    }

    @Test
    fun redactSecretsScrubsPerplexitySupermemoryGithubAndDiscordTokensAndClosedActionCodesExist() {
        val leaked = "Perplexity pplx-abc123456789 Supermemory sm_abcdef1234567890 GitHub ghp_0123456789abcdef Discord Bot MTIzNDU2Nzg5MDEyMzQ1Njc4OTAxMjM0.AbCdEf.0123456789abcdef0123456789abcde"
        val redacted = DiagnosticRedactor.redactSecrets(leaked)

        assertFalse(redacted.contains("pplx-abc123456789"))
        assertFalse(redacted.contains("sm_abcdef1234567890"))
        assertFalse(redacted.contains("ghp_0123456789abcdef"))
        assertFalse(redacted.contains("MTIzNDU2Nzg5MDEyMzQ1Njc4OTAxMjM0"))
        assertEquals(DiagnosticAction.TOOL_CALL, DiagnosticAction.fromCodeOrNull("tool_call"))
        assertEquals(DiagnosticAction.PERPLEXITY_SEARCH, DiagnosticAction.fromCodeOrNull("perplexity_search"))
        assertEquals(DiagnosticAction.GITHUB_READ, DiagnosticAction.fromCodeOrNull("github_read"))
        assertEquals(DiagnosticAction.MCP_CALL, DiagnosticAction.fromCodeOrNull("mcp_call"))
        assertEquals(DiagnosticAction.SUPERMEMORY_CALL, DiagnosticAction.fromCodeOrNull("supermemory_call"))
        assertEquals(DiagnosticAction.DISCORD_CONNECT, DiagnosticAction.fromCodeOrNull("discord_connect"))
        assertEquals(DiagnosticAction.DISCORD_DISCONNECT, DiagnosticAction.fromCodeOrNull("discord_disconnect"))
        assertEquals(DiagnosticAction.DISCORD_REPLY, DiagnosticAction.fromCodeOrNull("discord_reply"))
    }
}
