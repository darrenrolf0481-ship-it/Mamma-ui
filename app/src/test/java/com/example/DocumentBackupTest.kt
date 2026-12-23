package com.example

import com.example.data.DocumentStorageManager
import com.example.data.backup.BackupDocumentPayload
import com.example.data.backup.BackupSerializer
import com.example.data.backup.planRestore
import com.example.data.local.DocumentEntity
import com.example.data.local.MemoryEntity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentBackupTest {

    @Test
    fun classifiesTextPdfImageAudioVideoAndGeneralFiles() {
        assertEquals(DocumentStorageManager.CATEGORY_TEXT, DocumentStorageManager.classifyCategory("text/markdown", "notes.md"))
        assertEquals(DocumentStorageManager.CATEGORY_PDF, DocumentStorageManager.classifyCategory("application/pdf", "manual.pdf"))
        assertEquals(DocumentStorageManager.CATEGORY_IMAGE, DocumentStorageManager.classifyCategory("image/png", "sketch.png"))
        assertEquals(DocumentStorageManager.CATEGORY_AUDIO, DocumentStorageManager.classifyCategory("audio/mpeg", "voice.mp3"))
        assertEquals(DocumentStorageManager.CATEGORY_VIDEO, DocumentStorageManager.classifyCategory("video/mp4", "clip.mp4"))
        assertEquals(DocumentStorageManager.CATEGORY_FILE, DocumentStorageManager.classifyCategory("application/octet-stream", "archive.bin"))
    }

    @Test
    fun boundedReaderRejectsFilesAboveLimit() {
        val data = ByteArray(1024) { 0x2A }
        val ok = DocumentStorageManager.readBytesBounded(ByteArrayInputStream(data), maxBytes = 1024)
        assertEquals(1024, ok.size)

        try {
            DocumentStorageManager.readBytesBounded(ByteArrayInputStream(data), maxBytes = 512)
            fail("Expected IOException when document exceeds limit")
        } catch (e: IOException) {
            assertEquals(DocumentStorageManager.OVERSIZE_MESSAGE, e.message)
        }
    }

    @Test
    fun backupRoundTripPreservesDocumentMetadataAndBinaryBytes() {
        val rawBytes = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D, 0x31, 0x2E, 0x37)
        val doc = DocumentEntity(
            id = "doc-12345678",
            fileName = "Blueprint.pdf",
            mimeType = "application/pdf",
            category = DocumentStorageManager.CATEGORY_PDF,
            byteSize = rawBytes.size.toLong(),
            notes = "Reference PDF for Mama",
            tags = "reference, pdf",
            extractedText = "PDF document (2 pages, 8 B)",
            storageFileName = DocumentStorageManager.safeStorageFileName("doc-12345678"),
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_100_000L,
        )
        val payload = BackupDocumentPayload(entity = doc, bytes = rawBytes)

        val json = BackupSerializer.exportToJson(
            memories = emptyList(),
            journalEntries = emptyList(),
            exportedAtIso = "2026-12-13T17:30:00Z",
            documents = listOf(payload),
        )
        assertTrue(json.contains("\"documents\": 1"))

        val parsed = BackupSerializer.importFromJson(json).getOrThrow()
        assertEquals(1, parsed.documents.size)
        assertEquals(doc, parsed.documents.single().entity)
        assertArrayEquals(rawBytes, parsed.documents.single().bytes)

        val plan = parsed.planRestore(emptyList(), emptyList(), emptyList())
        assertEquals(1, plan.documents.size)
        assertEquals(0, plan.replacements)

        val obsidian = BackupSerializer.buildObsidianMarkdownFiles(
            memories = emptyList(),
            journalEntries = emptyList(),
            documents = listOf(doc),
        )
        assertTrue(obsidian.any { it.folder == "Documents" && it.fileName == "Documents Index.md" })
        assertEquals("Blueprint-doc-1234.pdf", BackupSerializer.externalDocumentFileName(doc))
    }
    @Test
    fun importSkipsDocumentsWithoutPayloadAndFallsBackCreatedAtToUpdatedAt() {
        val missingPayloadDoc = DocumentEntity(
            id = "doc-missing1",
            fileName = "Lost.pdf",
            mimeType = "application/pdf",
            category = DocumentStorageManager.CATEGORY_PDF,
            byteSize = 123L,
            notes = "",
            tags = "",
            extractedText = "old text",
            storageFileName = DocumentStorageManager.safeStorageFileName("doc-missing1"),
            createdAt = 0L,
            updatedAt = 1_700_000_100_000L,
        )
        val memory = MemoryEntity(
            id = "mem-1",
            title = "Kept",
            body = "body",
            tags = "",
            pinned = false,
            createdAt = 0L,
            updatedAt = 1_700_000_050_000L,
        )
        // bytes = null exports contentBase64 = null, simulating a backup made while the
        // stored file was already missing.
        val json = BackupSerializer.exportToJson(
            memories = listOf(memory),
            journalEntries = emptyList(),
            exportedAtIso = "2026-12-13T17:30:00Z",
            documents = listOf(BackupDocumentPayload(entity = missingPayloadDoc, bytes = null)),
        )
        val parsed = BackupSerializer.importFromJson(json).getOrThrow()
        assertEquals(1, parsed.memories.size)
        assertEquals(1_700_000_050_000L, parsed.memories.single().createdAt)
        assertTrue(parsed.documents.isEmpty())

        val plan = parsed.planRestore(emptyList(), emptyList(), listOf(missingPayloadDoc))
        assertTrue(plan.documents.isEmpty())
        assertEquals(1, plan.documentsWithoutData)
        assertEquals(0, plan.olderOrDuplicate)
        assertEquals(1, plan.skipped)
    }

    @Test
    fun missingFileDataAndDuplicatesAreCountedSeparately() {
        val doc = DocumentEntity(
            id = "doc-12345678", fileName = "Notes.txt", mimeType = "text/plain",
            category = DocumentStorageManager.CATEGORY_TEXT, byteSize = 1L,
            notes = "", tags = "", extractedText = "",
            storageFileName = DocumentStorageManager.safeStorageFileName("doc-12345678"),
            createdAt = 1L, updatedAt = 2L,
        )
        val valid = BackupDocumentPayload(doc, byteArrayOf(42))
        val json = BackupSerializer.exportToJson(
            memories = emptyList(),
            journalEntries = emptyList(),
            documents = listOf(
                valid, valid,
                BackupDocumentPayload(doc.copy(updatedAt = 3L)),
                BackupDocumentPayload(doc.copy(updatedAt = 4L), byteArrayOf()),
            ),
        )
        val parsed = BackupSerializer.importFromJson(json).getOrThrow()
        val plan = parsed.planRestore(emptyList(), emptyList())
        assertEquals(listOf(valid), plan.documents)
        assertEquals(2, plan.documentsWithoutData)
        assertEquals(1, plan.olderOrDuplicate)
        assertEquals(3, plan.skipped)
    }

    @Test
    fun infersAudioFormatsAndExtractsDocxText() {
        assertEquals("ogg", DocumentStorageManager.inferAudioFormat("audio/opus", "clip.opus"))
        assertEquals("m4a", DocumentStorageManager.inferAudioFormat("audio/mp4", "memo.m4a"))
        assertEquals("wav", DocumentStorageManager.inferAudioFormat("audio/wav", "sample"))
        assertEquals("mp3", DocumentStorageManager.inferAudioFormat("audio/mpeg", "song.mp3"))
        assertEquals("mp3", DocumentStorageManager.inferOpenRouterAudioFormat("audio/mpeg", "song.mp3"))
        assertEquals("wav", DocumentStorageManager.inferOpenRouterAudioFormat("audio/wav", "clip.wav"))
        assertEquals("m4a", DocumentStorageManager.inferOpenRouterAudioFormat("audio/mp4", "memo.m4a"))
        assertEquals(null, DocumentStorageManager.inferOpenRouterAudioFormat("audio/amr", "voice.amr"))
        assertEquals(null, DocumentStorageManager.inferOpenRouterAudioFormat("audio/3gpp", "voice.3ga"))
        assertEquals(null, DocumentStorageManager.inferOpenRouterAudioFormat("audio/x-ms-wma", "voice.wma"))
        assertEquals("audio/amr", DocumentStorageManager.inferMimeFromFileName("voice.amr"))
        assertEquals("audio/3gpp", DocumentStorageManager.inferMimeFromFileName("voice.3ga"))
        assertEquals("audio/x-ms-wma", DocumentStorageManager.inferMimeFromFileName("voice.wma"))
        assertEquals(
            DocumentStorageManager.CATEGORY_TEXT,
            DocumentStorageManager.classifyCategory("application/octet-stream", "brief.docx"),
        )

        val zipOut = ByteArrayOutputStream()
        ZipOutputStream(zipOut).use { zos ->
            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write(
                "<w:document><w:body><w:p><w:r><w:t>Hello &amp; welcome</w:t></w:r></w:p><w:p><w:r><w:t>Second line</w:t></w:r></w:p></w:body></w:document>"
                    .toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
        }
        assertEquals("Hello & welcome\nSecond line", DocumentStorageManager.extractDocxText(zipOut.toByteArray()))
    }

    @Test
    fun largeDocumentsExceedingTenKbAreNotTruncatedAndSupportPagination() {
        val sixtyKb = "A".repeat(60_000)
        assertEquals(sixtyKb, DocumentStorageManager.formatChatAttachmentText(sixtyKb))
        assertEquals(sixtyKb, DocumentStorageManager.sliceDocumentText(sixtyKb))

        val largeDoc = buildString {
            repeat(25_000) { append("0123456789") } // 250,000 chars
        }
        val firstChunk = DocumentStorageManager.sliceDocumentText(largeDoc, offset = 0)
        assertTrue(firstChunk.startsWith("0123456789"))
        assertTrue(firstChunk.contains("offset=120000"))

        val secondChunk = DocumentStorageManager.sliceDocumentText(largeDoc, offset = 120_000)
        assertTrue(secondChunk.contains("offset=240000"))

        val finalChunk = DocumentStorageManager.sliceDocumentText(largeDoc, offset = 240_000)
        assertTrue(finalChunk.contains("End of document"))
        assertTrue(finalChunk.startsWith("0123456789"))
    }
}

