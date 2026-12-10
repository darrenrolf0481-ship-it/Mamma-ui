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
    fun redactSecretsScrubsPerplexityAndGithubTokensAndClosedV4ActionCodesExist() {
        val leaked = "Perplexity pplx-abc123456789 failed and GitHub ghp_0123456789abcdef failed"
        val redacted = DiagnosticRedactor.redactSecrets(leaked)

        assertFalse(redacted.contains("pplx-abc123456789"))
        assertFalse(redacted.contains("ghp_0123456789abcdef"))
        assertEquals(DiagnosticAction.TOOL_CALL, DiagnosticAction.fromCodeOrNull("tool_call"))
        assertEquals(DiagnosticAction.PERPLEXITY_SEARCH, DiagnosticAction.fromCodeOrNull("perplexity_search"))
        assertEquals(DiagnosticAction.GITHUB_READ, DiagnosticAction.fromCodeOrNull("github_read"))
        assertEquals(DiagnosticAction.MCP_CALL, DiagnosticAction.fromCodeOrNull("mcp_call"))
    }
}
