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
    fun readStreamBoundedDecodesUtf8WithinLimit() {
        val text = "Local-first backup payload — café 🚀\n".repeat(400)
        val bytes = text.toByteArray(Charsets.UTF_8)
        val decoded = SafBackupManager.readStreamBounded(
            stream = ByteArrayInputStream(bytes),
            maxBytes = bytes.size, // Exact boundary must succeed
        )
        assertEquals(text, decoded)
    }

    @Test
    fun readStreamBoundedFailsImmediatelyWithoutReadingPastMaxBytesPlusOne() {
        val maxBytes = 10_000
        var totalBytesRead = 0
        val infiniteStream = object : InputStream() {
            override fun read(): Int {
                totalBytesRead++
                return 'x'.code
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                b.fill('x'.code.toByte(), off, off + len)
                totalBytesRead += len
                return len
            }
        }

        try {
            SafBackupManager.readStreamBounded(stream = infiniteStream, maxBytes = maxBytes)
            fail("Expected BackupTooLargeException when stream exceeds maxBytes")
        } catch (e: BackupTooLargeException) {
            assertEquals(SafBackupManager.SIZE_LIMIT_ERROR_MESSAGE, e.message)
            assertTrue(
                "Read $totalBytesRead bytes, expected at most ${maxBytes + 1}",
                totalBytesRead <= maxBytes + 1,
            )
            assertEquals(maxBytes + 1, totalBytesRead)
        }
    }

    @Test
    fun obsidianMarkdownExportBuildsJournalMemoryAndIndexFiles() {
        val memories = listOf(
            MemoryEntity(
                id = "mem-abcd1234",
                title = "Morning: Focus / Checklist",
                body = "Drink water and review top 3 priorities.",
                tags = "routine, adhd",
                pinned = true,
                createdAt = 1_700_000_000_000L,
                updatedAt = 1_700_000_100_000L,
            ),
        )
        val journals = listOf(
            JournalEntryEntity(
                date = "2026-12-11",
                title = "Steady progress",
                body = "Wrapped up Obsidian Markdown mirror.",
                updatedAt = 1_700_000_400_000L,
            ),
        )

        val files = BackupSerializer.buildObsidianMarkdownFiles(
            memories = memories,
            journalEntries = journals,
            exportedAtIso = "2026-12-11T12:00:00Z",
        )

        assertEquals(3, files.size)

        val journalFile = files.first { it.folder == "Journals" }
        assertEquals("Mama 2026-12-11.md", journalFile.fileName)
        assertTrue(journalFile.content.contains("date: \"2026-12-11\""))
        assertTrue(journalFile.content.contains("# Steady progress"))
        assertTrue(journalFile.content.contains("Wrapped up Obsidian Markdown mirror."))

        val indexFile = files.first { it.folder == "Memories" && it.fileName == "Memories Index.md" }
        assertTrue(indexFile.content.contains("# Memories Index"))
        assertTrue(indexFile.content.contains("Memories: 1 (1 pinned)"))
        assertTrue(indexFile.content.contains("Journal days: 1"))

        val memoryFile = files.first { it.folder == "Memories" && it.fileName != "Memories Index.md" }
        assertTrue(memoryFile.fileName.endsWith("-mem-abcd.md"))
        assertTrue(memoryFile.content.startsWith("---"))
        assertTrue(memoryFile.content.contains("id: \"mem-abcd1234\""))
        assertTrue(memoryFile.content.contains("pinned: true"))
        assertTrue(memoryFile.content.contains("  - \"routine\""))
        assertTrue(memoryFile.content.contains("  - \"adhd\""))
        assertTrue(memoryFile.content.contains("Drink water and review top 3 priorities."))
    }
}

