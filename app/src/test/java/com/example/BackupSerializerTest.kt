package com.example

import com.example.data.backup.BackupSerializer
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupSerializerTest {

    @Test
    fun exportAndImportRoundTripPreservesCountsAndFields() {
        val originalMemories = listOf(
            MemoryEntity(
                id = "mem-1",
                title = "Routine note",
                body = "Morning hydration and checklist.",
                tags = "routine, health",
                pinned = true,
                createdAt = 1_700_000_000_000L,
                updatedAt = 1_700_000_100_000L,
            ),
            MemoryEntity(
                id = "mem-2",
                title = "Project milestone",
                body = "Completed offline backup pipeline.",
                tags = "work",
                pinned = false,
                createdAt = 1_700_000_200_000L,
                updatedAt = 1_700_000_300_000L,
            ),
        )
        val originalJournals = listOf(
            JournalEntryEntity(
                date = "2026-12-09",
                title = "Quiet focus",
                body = "## Highlights\n- Shipped clean backup format.",
                updatedAt = 1_700_000_400_000L,
            ),
            JournalEntryEntity(
                date = "2026-12-10",
                title = "Local verification",
                body = "All tests green on JVM.",
                updatedAt = 1_700_000_500_000L,
            ),
        )

        val json = BackupSerializer.exportToJson(
            memories = originalMemories,
            journalEntries = originalJournals,
            exportedAtIso = "2026-12-10T12:00:00Z",
        )

        // Ensure human-readable pretty formatting & metadata counts
        assertTrue(json.contains("\"schemaVersion\": 1"))
        assertTrue(json.contains("\"memories\": 2"))
        assertTrue(json.contains("\"pinnedMemories\": 1"))
        assertTrue(json.contains("\"journalEntries\": 2"))

        val parsedResult = BackupSerializer.importFromJson(json)
        assertTrue(parsedResult.isSuccess)
        val parsed = parsedResult.getOrThrow()

        assertEquals(originalMemories.size, parsed.memories.size)
        assertEquals(originalJournals.size, parsed.journalEntries.size)
        assertEquals(originalMemories[0], parsed.memories[0])
        assertEquals(originalMemories[1], parsed.memories[1])
        assertEquals(originalJournals[0], parsed.journalEntries[0])
        assertEquals(originalJournals[1], parsed.journalEntries[1])
    }

    @Test
    fun importRejectsBlankOrInvalidJson() {
        assertTrue(BackupSerializer.importFromJson("").isFailure)
        assertTrue(BackupSerializer.importFromJson("{not valid json").isFailure)
        assertTrue(BackupSerializer.importFromJson("""{"schemaVersion":99,"counts":{"memories":0,"pinnedMemories":0,"journalEntries":0},"memories":[],"journalEntries":[]}""").isFailure)
    }
}
