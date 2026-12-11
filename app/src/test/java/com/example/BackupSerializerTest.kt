package com.example

import com.example.data.backup.BackupSerializer
import com.example.data.backup.BackupTooLargeException
import com.example.data.backup.SafBackupManager
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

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

    @Test
    fun obsidianMarkdownExportBuildsJournalMemoryAndIndexFiles() {
        val memories = listOf(
            MemoryEntity(
                id = "abcd1234-5678",
                title = "Porch Light / Notes",
                body = "Local memory body.",
                tags = "home, family",
                pinned = true,
                createdAt = 1_700_000_000_000L,
                updatedAt = 1_700_000_100_000L,
            )
        )
        val journals = listOf(
            JournalEntryEntity(
                date = "2026-12-11",
                title = "Staged Go-Live",
                body = "Checked counts before moving.",
                updatedAt = 1_700_000_200_000L,
            )
        )

        val mdFiles = BackupSerializer.buildObsidianMarkdownFiles(
            memories = memories,
            journalEntries = journals,
            exportedAtIso = "2026-12-11T00:50:00Z",
        )

        // 1 journal file + 1 memory note + 1 Memories Index.md
        assertEquals(3, mdFiles.size)
        val journalMd = mdFiles.first { it.folder == "Journals" }
        assertEquals("Mama 2026-12-11.md", journalMd.fileName)
        assertTrue(journalMd.content.contains("date: \"2026-12-11\""))
        assertTrue(journalMd.content.contains("Checked counts before moving."))

        val indexMd = mdFiles.first { it.fileName == "Memories Index.md" }
        assertEquals("Memories", indexMd.folder)
        assertTrue(indexMd.content.contains("- Memories: 1 (1 pinned)"))
        assertTrue(indexMd.content.contains("- Journal days: 1"))

        val memMd = mdFiles.first { it.folder == "Memories" && it.fileName != "Memories Index.md" }
        assertTrue(memMd.fileName.endsWith("-abcd1234.md"))
        assertTrue(memMd.content.contains("pinned: true"))
        assertTrue(memMd.content.contains("Local memory body."))
    }

    @Test
    fun boundedStreamReadDecodesWithinLimitAndFailsFastAboveLimit() {
        val validText = """{"schemaVersion":1,"memories":[],"journalEntries":[]}"""
        val decoded = SafBackupManager.readStreamBounded(
            ByteArrayInputStream(validText.toByteArray(Charsets.UTF_8)),
            maxBytes = 1024,
        )
        assertEquals(validText, decoded)

        var bytesConsumed = 0
        val infiniteStream = object : InputStream() {
            override fun read(): Int {
                bytesConsumed++
                return 'x'.code
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                for (i in 0 until len) b[off + i] = 'x'.code.toByte()
                bytesConsumed += len
                return len
            }
        }

        try {
            SafBackupManager.readStreamBounded(infiniteStream, maxBytes = 64)
            fail("Expected BackupTooLargeException for oversized stream")
        } catch (e: BackupTooLargeException) {
            assertEquals(SafBackupManager.SIZE_LIMIT_ERROR_MESSAGE, e.message)
            assertTrue("Expected fast stop at <= 65 bytes, read $bytesConsumed", bytesConsumed <= 65)
        }
    }
}
