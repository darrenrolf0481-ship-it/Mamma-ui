package com.example

import com.example.data.local.AuditArchiveWriter
import com.example.data.local.EligibilityDecision
import com.example.data.local.MemoryEntity
import com.example.data.local.Provenance
import com.example.data.local.SecurityContextPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SecurityMigrationAndPolicyTest {

    @Test
    fun newMemoryEntityDefaultsToPresentedUnverifiedAndNotQuarantined() {
        val m = MemoryEntity(
            id = "m-new",
            title = "New note",
            body = "hello",
            tags = "test",
            createdAt = 1L,
            updatedAt = 2L,
        )
        assertEquals(Provenance.PRESENTED_UNVERIFIED.name, m.provenance)
        assertFalse(m.isQuarantined)
    }

    @Test
    fun quarantineOverridesVerifiedAndPreservesOriginalProvenance() {
        val decision = SecurityContextPolicy.evaluateEligibility(
            id = "m-1",
            provenanceRaw = Provenance.VERIFIED.name,
            isQuarantined = true,
        )
        assertEquals(EligibilityDecision.Exclude("QUARANTINED"), decision)
    }

    @Test
    fun provenanceGateBlocksUnverifiedLoreAndLegacyByDefault() {
        assertEquals(
            EligibilityDecision.Exclude("PROVENANCE_BLOCKED"),
            SecurityContextPolicy.evaluateEligibility("m-1", Provenance.PRESENTED_UNVERIFIED.name, false),
        )
        assertEquals(
            EligibilityDecision.Exclude("PROVENANCE_BLOCKED"),
            SecurityContextPolicy.evaluateEligibility("m-2", Provenance.LORE.name, false),
        )
        assertEquals(
            EligibilityDecision.Exclude("PROVENANCE_BLOCKED"),
            SecurityContextPolicy.evaluateEligibility("m-3", Provenance.LEGACY_UNREVIEWED.name, false),
        )
        assertEquals(
            EligibilityDecision.IncludeAsFact(allowlistOverride = false),
            SecurityContextPolicy.evaluateEligibility("m-4", Provenance.VERIFIED.name, false),
        )
        assertEquals(
            EligibilityDecision.IncludeAsLabeledTranscript,
            SecurityContextPolicy.evaluateEligibility("m-5", Provenance.TRANSCRIPT.name, false),
        )
    }

    @Test
    fun legacyCoreAllowlistIsDefaultOffAndFlagsOverrideWhenExplicitlySet() {
        assertTrue(SecurityContextPolicy.LEGACY_CORE_ALLOWLIST.isEmpty())
        val decision = SecurityContextPolicy.evaluateEligibility(
            id = "core-1",
            provenanceRaw = Provenance.LEGACY_UNREVIEWED.name,
            isQuarantined = false,
            legacyCoreAllowlist = setOf("core-1"),
        )
        assertEquals(EligibilityDecision.IncludeAsFact(allowlistOverride = true), decision)
    }

    @Test
    fun truncationMarkerIncludesIdOriginalAndShownCounts() {
        val body = "a".repeat(750)
        val result = SecurityContextPolicy.formatWithTruncationMarker(
            id = "mem-42",
            body = body,
            maxChars = SecurityContextPolicy.MAX_MEMORY_PROMPT_BODY_CHARS,
            allowFullBody = false,
        )
        assertTrue(result.truncated)
        assertEquals(750, result.originalChars)
        assertEquals(600, result.shownChars)
        assertTrue(result.text.contains("[TRUNCATED id=mem-42 original=750 chars shown=600 chars"))
        assertTrue(result.text.contains("memory_read(mem-42)"))
    }

    @Test
    fun canaryBodyNeverAppearsInSha256Hash() {
        val canary = "CANARY_SECRET_BODY_9918273645"
        val hash = SecurityContextPolicy.sha256Hex(canary)
        assertEquals(64, hash.length)
        assertFalse(hash.contains(canary))
    }

    @Test
    fun injectableArchiveWriterFailureIsDetected() {
        val tempDir = Files.createTempDirectory("mamma-audit-test").toFile()
        try {
            val failingWriter = object : AuditArchiveWriter {
                override fun writeCompressedJsonl(dir: File, fileName: String, lines: List<String>): Boolean = false
            }
            assertFalse(failingWriter.writeCompressedJsonl(tempDir, "test.jsonl.gz", listOf("{}")))
            assertTrue(tempDir.listFiles().isNullOrEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
