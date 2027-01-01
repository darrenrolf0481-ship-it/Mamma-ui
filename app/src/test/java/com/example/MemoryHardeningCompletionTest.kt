package com.example

import com.example.data.backup.BackupDocumentPayload
import com.example.data.backup.BackupSerializer
import com.example.data.backup.planRestore
import com.example.data.local.AppDatabase
import com.example.data.local.AtomicGzipArchiveWriter
import com.example.data.local.DocumentEntity
import com.example.data.local.FibonacciMemoryScheduler
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity
import com.example.data.local.MemoryReviewEngine
import com.example.data.local.Provenance
import com.example.data.local.RetrievalPolicy
import com.example.data.local.RetrievalState
import com.example.data.local.SecurityContextPolicy
import com.example.tools.SupermemoryClient
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MemoryHardeningCompletionTest {

    @Test
    fun pinnedMemoriesDoNotStarveRelevantUnpinnedMatches() {
        val pinned = (1..10).map { i ->
            MemoryEntity(
                id = "pin-$i",
                title = "Core Pin $i",
                body = "Routine anchor $i",
                tags = if (i == 1) "core-identity" else "routine",
                pinned = true,
                createdAt = i.toLong(),
                updatedAt = i.toLong(),
                provenance = Provenance.VERIFIED.name,
            )
        }
        val relevant = MemoryEntity(
            id = "rel-1",
            title = "Hydraulic Valve Spec",
            body = "Replace the brass check valve on pump B.",
            tags = "engineering",
            pinned = false,
            createdAt = 100L,
            updatedAt = 100L,
            provenance = Provenance.VERIFIED.name,
        )
        val selection = RetrievalPolicy.selectContextMemories(
            eligibleMemories = pinned + relevant,
            userPrompt = "hydraulic valve pump",
            maxMemories = 6,
            state = RetrievalState.SENTINEL,
            useFibonacci = false,
            isCoreIdentity = { "core-identity" in it.tags },
        )
        assertTrue(
            "Relevant unpinned memory must not be starved by 10 pinned items",
            selection.selectedAll.any { it.id == "rel-1" },
        )
        assertTrue(selection.selectedAll.size <= 6)
    }

    @Test
    fun stateTriggersAreExplicitAndNeverInferredFromEmotion() {
        assertEquals(RetrievalState.SPARK, RetrievalState.parseExplicitTrigger("Paws Down, let's brainstorm"))
        assertEquals(RetrievalState.SENTINEL, RetrievalState.parseExplicitTrigger("System Check on the gateway"))
        assertEquals(RetrievalState.INVESTIGATOR, RetrievalState.parseExplicitTrigger("Goggles On: check the logs"))
        assertNull(RetrievalState.parseExplicitTrigger("I feel so anxious and overwhelmed right now!"))
    }

    @Test
    fun sentinelAndInvestigatorExcludeObserverLogsUnlessExplicitlyRequested() {
        val observer = MemoryEntity(
            id = "discord-obs-123-2026-12-31",
            title = "[SAGE-MAMA:SPIRITUAL-SOCIETY] Discord Observer Log — 2026-12-31 (#general)",
            body = "[id:1] hydraulic valve chat",
            tags = "discord-observer, sage-mama",
            pinned = false,
            createdAt = 50L,
            updatedAt = 50L,
            provenance = Provenance.TRANSCRIPT.name,
        )
        val verified = MemoryEntity(
            id = "ver-1",
            title = "Valve Spec",
            body = "hydraulic valve tolerance 0.2mm",
            tags = "engineering",
            pinned = false,
            createdAt = 60L,
            updatedAt = 60L,
            provenance = Provenance.VERIFIED.name,
        )

        val sentinel = RetrievalPolicy.selectContextMemories(
            eligibleMemories = listOf(observer, verified),
            userPrompt = "hydraulic valve",
            maxMemories = 5,
            state = RetrievalState.SENTINEL,
            useFibonacci = false,
        )
        assertFalse(sentinel.selectedAll.any { it.id == observer.id })
        assertTrue(sentinel.counts.excludedByState >= 1)

        val explicit = RetrievalPolicy.selectContextMemories(
            eligibleMemories = listOf(observer, verified),
            userPrompt = "Check discord observer for hydraulic valve",
            maxMemories = 5,
            state = RetrievalState.SENTINEL,
            useFibonacci = false,
        )
        assertTrue(explicit.selectedAll.any { it.id == observer.id })
    }

    @Test
    fun linearQuarantineQueueSurfacesReasonAndNeverAutoReleases() {
        val q1 = MemoryEntity(
            id = "q-1",
            title = "Quarantined item",
            body = "Unverified claim",
            tags = "",
            pinned = false,
            createdAt = 10L,
            updatedAt = 20L,
            provenance = Provenance.PRESENTED_UNVERIFIED.name,
            isQuarantined = true,
            quarantinedAt = 20L,
            quarantineReason = "Unverified third-party claim",
        )
        val q2 = q1.copy(id = "q-2", updatedAt = 30L, quarantineReason = null)
        val state = MemoryReviewEngine.buildLinearQueueState(
            filteredRows = listOf(q1, q2),
            currentId = null,
        )
        assertEquals("q-1", state.current?.id)
        assertEquals(2, state.total)
        assertEquals("Quarantined (Hold)", state.reviewStatusLabel)
        assertEquals("Unverified third-party claim", state.quarantineReasonDisplay)

        val state2 = MemoryReviewEngine.buildLinearQueueState(
            filteredRows = listOf(q1, q2),
            currentId = "q-2",
        )
        assertEquals("Unavailable / Unknown", state2.quarantineReasonDisplay)
    }

    @Test
    fun archiveWriterVerifiesGzipContentsAndRejectsCorruptFiles() {
        val dir = Files.createTempDirectory("mama_archive_test").toFile()
        try {
            val lines = listOf("""{"id":1}""", """{"id":2}""", """{"id":3}""")
            assertTrue(AtomicGzipArchiveWriter.writeCompressedJsonl(dir, "manifests.jsonl.gz", lines))
            val archive = File(dir, "manifests.jsonl.gz")
            assertTrue(AtomicGzipArchiveWriter.verifyGzipLineCount(archive, 3))
            assertFalse(AtomicGzipArchiveWriter.verifyGzipLineCount(archive, 4))

            val corrupt = File(dir, "corrupt.jsonl.gz")
            corrupt.writeBytes(byteArrayOf(0x1f, 0x8b.toByte(), 0x00, 0x01))
            assertFalse(AtomicGzipArchiveWriter.verifyGzipLineCount(corrupt, 1))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun backupRoundTripAndRestoreCollisionPreserveProvenanceAndQuarantine() {
        val mem = MemoryEntity(
            id = "m-q",
            title = "Held note",
            body = "Sensitive body",
            tags = "tag1",
            pinned = true,
            createdAt = 100L,
            updatedAt = 200L,
            provenance = Provenance.LORE.name,
            isQuarantined = true,
            quarantinedAt = 150L,
            quarantineReason = "Owner hold",
            supermemoryId = "mama-mem-m-q",
        )
        val journal = JournalEntryEntity(
            date = "2026-12-30",
            title = "Journal",
            body = "Entry body",
            updatedAt = 250L,
            provenance = Provenance.VERIFIED.name,
            isQuarantined = false,
            supermemoryId = "mama-journal-2026-12-30",
        )
        val doc = DocumentEntity(
            id = "doc-1",
            fileName = "spec.txt",
            mimeType = "text/plain",
            category = "TEXT",
            byteSize = 4L,
            storageFileName = "doc-1.txt",
            createdAt = 100L,
            updatedAt = 300L,
            provenance = Provenance.VERIFIED.name,
            isQuarantined = false,
        )
        val json = BackupSerializer.exportToJson(
            memories = listOf(mem),
            journalEntries = listOf(journal),
            documents = listOf(BackupDocumentPayload(doc, "test".toByteArray())),
        )
        val parsed = BackupSerializer.importFromJson(json).getOrThrow()
        assertEquals(mem, parsed.memories.single())
        assertEquals(journal, parsed.journalEntries.single())
        val parsedDoc = parsed.documents.single().entity
        assertEquals(doc.copy(storageFileName = parsedDoc.storageFileName), parsedDoc)

        // Older backup cannot overwrite newer local record
        val newerLocalMem = mem.copy(updatedAt = 999L, provenance = Provenance.VERIFIED.name, isQuarantined = false)
        val olderPlan = parsed.planRestore(localMemories = listOf(newerLocalMem), localJournals = emptyList())
        assertTrue(olderPlan.memories.isEmpty())

        // Unquarantined backup record cannot silently clear local quarantine even with newer timestamp
        val unquarantinedBackup = parsed.copy(
            memories = listOf(mem.copy(updatedAt = 500L, isQuarantined = false, quarantinedAt = null, quarantineReason = null)),
        )
        val localQuarantined = mem.copy(updatedAt = 200L, isQuarantined = true)
        val quarantinePlan = unquarantinedBackup.planRestore(localMemories = listOf(localQuarantined), localJournals = emptyList())
        assertTrue(quarantinePlan.memories.isEmpty())
    }

    @Test
    fun fibonacciRankingNeverBypassesEligibilityOrCrowdsOutRelevantMatches() {
        val dueIrrelevant = MemoryEntity(
            id = "fib-due",
            title = "Gardening",
            body = "Water tomatoes",
            tags = "",
            pinned = false,
            createdAt = 1L,
            updatedAt = 1L,
            provenance = Provenance.VERIFIED.name,
        )
        val quarantinedMatch = MemoryEntity(
            id = "fib-quar",
            title = "Compiler",
            body = "kotlin compiler flags",
            tags = "",
            pinned = false,
            createdAt = 2L,
            updatedAt = 2L,
            provenance = Provenance.VERIFIED.name,
            isQuarantined = true,
        )
        val relevant = MemoryEntity(
            id = "fib-rel",
            title = "Compiler",
            body = "kotlin compiler flags",
            tags = "",
            pinned = false,
            createdAt = 3L,
            updatedAt = 3L,
            provenance = Provenance.VERIFIED.name,
        )
        val states = mapOf(
            "fib-due" to FibonacciMemoryScheduler.initialState("fib-due", 0L),
            "fib-rel" to FibonacciMemoryScheduler.initialState("fib-rel", 10_000L),
        )
        val eligibleOnly = listOf(dueIrrelevant, quarantinedMatch, relevant).filter {
            SecurityContextPolicy.evaluateEligibility(it.id, it.provenance, it.isQuarantined) !is
                com.example.data.local.EligibilityDecision.Exclude
        }
        val selection = RetrievalPolicy.selectContextMemories(
            eligibleMemories = eligibleOnly,
            userPrompt = "kotlin compiler",
            maxMemories = 4,
            state = RetrievalState.SENTINEL,
            useFibonacci = true,
            fibStates = states,
            nowMs = 1_000_000_000L,
        )
        assertFalse(selection.selectedAll.any { it.id == "fib-quar" })
        assertTrue(selection.selectedAll.any { it.id == "fib-rel" })
    }

    @Test
    fun supermemoryPartialDeleteFailureIsNotRecordedAsSuccess() = runTest {
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        """{"count":1,"errors":[{"id":"doc-2","error":"not_found"}]}"""
                            .toResponseBody("application/json".toMediaType()),
                    )
                    .build()
            }
            .build()
        val client = SupermemoryClient(clientOverride = fakeClient)
        val detailed = client.deleteDocumentsDetailed(
            documentIds = listOf("doc-1", "doc-2"),
            apiKey = "sm_test_key_123456",
            containerTag = "darren-sage",
        ).getOrThrow()
        assertTrue(detailed.hasFailures)
        assertEquals(setOf("doc-1"), detailed.confirmedIds)
        assertEquals("not_found", detailed.failedIds["doc-2"])

        val simple = client.deleteDocuments(
            documentIds = listOf("doc-1", "doc-2"),
            apiKey = "sm_test_key_123456",
            containerTag = "darren-sage",
        )
        assertTrue("Partial delete failure must return Result.failure", simple.isFailure)
    }

    @Test
    fun promptBudgetEnforcementTrimsOptionalSectionsNonDestructively() {
        val core = "Core Identity: Mama Sage."
        val docs = "\nUploaded Documents:\n" + "D".repeat(6_000)
        val journals = "\nRecent Journals:\n" + "J".repeat(6_000)
        val supermemory = "\nSupermemory Hits:\n" + "S".repeat(3_000)
        val full = core + docs + journals + supermemory

        val result = RetrievalPolicy.enforcePromptBudget(full, budgetChars = 12_000)
        assertTrue(result.budgetExceeded)
        assertTrue(result.finalChars <= 12_000)
        assertTrue(result.text.contains(core))
        assertTrue(result.trimmedSections.isNotEmpty())
    }

    @Test
    fun migration7To8MetadataIsValid() {
        assertEquals(7, AppDatabase.MIGRATION_7_8_SUPERMEMORY_SYNC_OPS.startVersion)
        assertEquals(8, AppDatabase.MIGRATION_7_8_SUPERMEMORY_SYNC_OPS.endVersion)
    }
}
