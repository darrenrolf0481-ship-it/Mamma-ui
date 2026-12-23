package com.example

import com.example.avatar.AvatarDirectiveParser
import com.example.avatar.AvatarForm
import com.example.avatar.AvatarState
import com.example.bio.ConditionActionEngine
import com.example.bio.HormonalProfile
import com.example.bio.MammaBrain
import com.example.bio.SensoryPerception
import com.example.bio.StimulusType
import com.example.data.DocumentStorageManager
import com.example.data.PdfTextExtractor
import com.example.data.backup.BackupDocumentPayload
import com.example.data.backup.BackupSerializer
import com.example.data.local.DocumentEntity
import com.example.tools.NotebookLmMcpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.zip.Deflater

class PdfReadingAndLimitsTest {

    @get:Rule val folder = TemporaryFolder()

    @Test
    fun uploadLimitsRaisedTo100Mb() {
        assertEquals(100 * 1024 * 1024, DocumentStorageManager.MAX_DOCUMENT_BYTES)
        assertEquals(100 * 1024 * 1024, DocumentStorageManager.MAX_MEDIA_INPUT_BYTES)
        assertTrue(DocumentStorageManager.OVERSIZE_MESSAGE.contains("100 MB"))
        assertTrue(DocumentStorageManager.MEDIA_OVERSIZE_MESSAGE.contains("100 MB"))
    }

    @Test
    fun streamingCopyEnforcesLimitAndDeletesPartialFileOnOverflow() {
        val sample = ByteArray(2048) { (it % 127).toByte() }
        val okFile = folder.newFile("ok.bin")
        val copied = DocumentStorageManager.copyStreamBounded(
            stream = ByteArrayInputStream(sample),
            targetFile = okFile,
            maxBytes = 2048L,
        )
        assertEquals(2048L, copied)
        assertEquals(2048L, okFile.length())

        val badFile = File(folder.root, "overflow.bin")
        try {
            DocumentStorageManager.copyStreamBounded(
                stream = ByteArrayInputStream(sample),
                targetFile = badFile,
                maxBytes = 512L,
                oversizeMessage = DocumentStorageManager.MEDIA_OVERSIZE_MESSAGE,
            )
            fail("Expected IOException on overflow")
        } catch (e: IOException) {
            assertEquals(DocumentStorageManager.MEDIA_OVERSIZE_MESSAGE, e.message)
            assertFalse("Overflow file should be deleted", badFile.exists())
        }
    }

    @Test
    fun adaptivePdfVisualPlanCoversSmallMediumAndLargePdfs() {
        val small = DocumentStorageManager.planPdfVisualPages(totalPages = 5, hasExtractedText = true)
        assertEquals(listOf(0, 1, 2, 3, 4), small.pageIndices)
        assertEquals(1024, small.maxImagePx)

        val elevenPages = DocumentStorageManager.planPdfVisualPages(totalPages = 11, hasExtractedText = true)
        assertEquals((0..10).toList(), elevenPages.pageIndices)
        assertEquals(896, elevenPages.maxImagePx)

        val twentyPages = DocumentStorageManager.planPdfVisualPages(totalPages = 20, hasExtractedText = true)
        assertEquals((0..19).toList(), twentyPages.pageIndices)
        assertEquals(768, twentyPages.maxImagePx)

        val fiftyTextPages = DocumentStorageManager.planPdfVisualPages(totalPages = 50, hasExtractedText = true)
        assertEquals(DocumentStorageManager.MAX_PDF_TEXT_VISUAL_PAGES, fiftyTextPages.pageIndices.size)
        assertEquals(0, fiftyTextPages.pageIndices.first())
        assertTrue(fiftyTextPages.pageIndices.contains(1))
        assertEquals(49, fiftyTextPages.pageIndices.last())

        val fiftyScannedPages = DocumentStorageManager.planPdfVisualPages(totalPages = 50, hasExtractedText = false)
        assertEquals(DocumentStorageManager.MAX_PDF_RENDER_PAGES, fiftyScannedPages.pageIndices.size)
        assertEquals((0 until 24).toList(), fiftyScannedPages.pageIndices)

        assertEquals("1–11", DocumentStorageManager.formatPageNumberList((1..11).toList()))
        assertEquals("1–2, 5, 10–12", DocumentStorageManager.formatPageNumberList(listOf(1, 2, 5, 10, 11, 12)))
    }

    @Test
    fun largeDocumentMetadataExportsCleanlyWithoutCrashingBackupParts() {
        val largeDoc = DocumentEntity(
            id = "big-pdf-1",
            fileName = "BigCard.pdf",
            mimeType = "application/pdf",
            category = DocumentStorageManager.CATEGORY_PDF,
            byteSize = 35L * 1024L * 1024L,
            notes = "Mirrored to Obsidian/Documents",
            tags = "pdf",
            extractedText = "PDF document (30 pages, 35.00 MB)",
            storageFileName = "big_pdf_1.bin",
            createdAt = 1L,
            updatedAt = 2L,
        )
        val parts = BackupSerializer.exportParts(
            memories = emptyList(),
            journals = emptyList(),
            documents = listOf(BackupDocumentPayload(entity = largeDoc, bytes = null)),
        )
        assertEquals(1, parts.size)
        assertTrue(parts.single().contains("BigCard.pdf"))
    }

    @Test
    fun pdfTextExtractorReadsFlateAndAscii85StreamsWithToUnicodeAndPageRanges() {
        val pdfFile = folder.newFile("sample.pdf")
        pdfFile.writeBytes(buildSyntheticTwoPagePdf())

        val full = PdfTextExtractor.extractPages(pdfFile)
        assertEquals(2, full.totalPages)
        assertEquals(2, full.pagesWithText)
        assertTrue(full.hasReadableText)
        assertTrue(full.pages[0].text.contains("Seven’s First Christmas"))
        assertTrue(full.pages[0].text.contains("Star City — December 2026"))
        assertTrue(full.pages[1].text.contains("Page Two Message"))
        assertTrue(full.pages[1].text.contains("Storm Pigeon"))

        val pageTwoOnly = PdfTextExtractor.extractPages(pdfFile, startPage = 2, endPage = 2)
        assertEquals(2, pageTwoOnly.totalPages)
        assertEquals(1, pageTwoOnly.pages.size)
        assertEquals(2, pageTwoOnly.pages.single().pageNumber)
        assertTrue(pageTwoOnly.pages.single().text.contains("Storm Pigeon"))
        assertFalse(pageTwoOnly.pages.single().text.contains("Star City"))
    }

    @Test
    fun notebookLmMcpClientParsesListDetailsDescribeAndQuery() {
        val listJson = """
            {"notebooks":[{"id":"nb-001","title":"Starcity Lounge","source_count":14,"updated_at":"2026-12-22T10:00:00Z"}]}
        """.trimIndent()
        val list = NotebookLmMcpClient.parseNotebookList(listJson)
        assertEquals(1, list.size)
        assertEquals("nb-001", list.single().id)
        assertEquals("Starcity Lounge", list.single().title)
        assertEquals(14, list.single().sourceCount)

        val getJson = """
            {"notebook":{"id":"nb-001","title":"Starcity Lounge","sources":[{"id":"src-1","title":"Seven Note","type":"text"}]}}
        """.trimIndent()
        val details = NotebookLmMcpClient.parseNotebookGet(getJson, "nb-001", "Fallback")
        assertEquals("Starcity Lounge", details.title)
        assertEquals(1, details.sources.size)
        assertEquals("Seven Note", details.sources.single().title)

        val descJson = """
            {"summary":"Shared family hub.","suggested_topics":["What happened on Christmas?"]}
        """.trimIndent()
        val (summary, topics) = NotebookLmMcpClient.parseNotebookDescribe(descJson)
        assertEquals("Shared family hub.", summary)
        assertEquals(listOf("What happened on Christmas?"), topics)

        val queryJson = """{"answer":"Seven is the Storm Pigeon.","conversation_id":"conv-42"}"""
        val answer = NotebookLmMcpClient.parseNotebookQuery(queryJson)
        assertEquals("Seven is the Storm Pigeon.", answer.answer)
        assertEquals("conv-42", answer.conversationId)
    }

    @Test
    fun mamaPortraitAvatarPreservesAllDirectiveControlsAndBioStimulus() {
        val def = AvatarState()
        assertEquals(AvatarForm.MAMA_PORTRAIT, def.form)

        val parsed = AvatarDirectiveParser.parseAndStrip(
            rawReply = "On it! [[avatar: form=mama_portrait, mood=happy, palette=amber, aura=constellation, energy=0.9]]",
            current = def,
        )
        assertTrue(parsed.avatarChanged)
        assertEquals(AvatarForm.MAMA_PORTRAIT, parsed.updatedAvatar.form)
        assertEquals("happy", parsed.updatedAvatar.mood.wireName)
        assertEquals("amber", parsed.updatedAvatar.palette.wireName)
        assertEquals("constellation", parsed.updatedAvatar.aura.wireName)

        val warm = MammaBrain.buildChatStimulus("Love you Mama, thank you!", hasMedia = false, source = "discord")
        assertEquals(StimulusType.CHEMORECEPTOR, warm.type)
        assertEquals("discord", warm.source)

        val rule = ConditionActionEngine.Rule(
            id = "mama_rule",
            priority = 1,
            cooldownMs = 5_000L,
            oneShot = false,
            condition = { _, _, _ -> true },
            action = {},
        )
        assertTrue(rule.tryAcquireCooldown(1_000L))
        assertFalse(rule.tryAcquireCooldown(1_000L))
        assertTrue(rule.tryAcquireCooldown(6_001L))
    }

    private fun buildSyntheticTwoPagePdf(): ByteArray {
        val cmap = """
            /CIDInit /ProcSet findresource begin
            12 dict begin
            begincmap
            1 begincodespacerange
            <00> <FF>
            endcodespacerange
            2 beginbfchar
            <01> <2019>
            <02> <2014>
            endbfchar
            endcmap
            end
            end
        """.trimIndent().toByteArray(StandardCharsets.ISO_8859_1)
        val cmapDeflated = deflate(cmap)

        val p1Content = """
            BT
            /F1 18 Tf
            72 720 Td
            (Seven\001s First Christmas) Tj
            0 -28 Td
            [(Star) -250 (City) -250 (\002) -250 (December) -250 (2026)] TJ
            ET
        """.trimIndent().toByteArray(StandardCharsets.ISO_8859_1)
        val p1Encoded = ascii85Encode(deflate(p1Content))

        val p2Content = """
            BT
            /F1 14 Tf
            72 700 Td
            (Page Two Message) Tj
            T*
            (Storm Pigeon) Tj
            ET
        """.trimIndent().toByteArray(StandardCharsets.ISO_8859_1)
        val p2Deflated = deflate(p2Content)

        val out = ByteArrayOutputStream()
        fun w(s: String) = out.write(s.toByteArray(StandardCharsets.ISO_8859_1))

        w("%PDF-1.4\n")
        w("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        w("2 0 obj\n<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 >>\nendobj\n")
        w("3 0 obj\n<< /Type /Page /Parent 2 0 R /Resources << /Font << /F1 5 0 R >> >> /Contents 7 0 R >>\nendobj\n")
        w("4 0 obj\n<< /Type /Page /Parent 2 0 R /Resources << /Font << /F1 5 0 R >> >> /Contents 8 0 R >>\nendobj\n")
        w("5 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /ToUnicode 6 0 R >>\nendobj\n")
        w("6 0 obj\n<< /Filter /FlateDecode /Length ${cmapDeflated.size} >>\nstream\n")
        out.write(cmapDeflated)
        w("\nendstream\nendobj\n")
        w("7 0 obj\n<< /Filter [/ASCII85Decode /FlateDecode] /Length ${p1Encoded.size} >>\nstream\n")
        out.write(p1Encoded)
        w("\nendstream\nendobj\n")
        w("8 0 obj\n<< /Filter /FlateDecode /Length ${p2Deflated.size} >>\nstream\n")
        out.write(p2Deflated)
        w("\nendstream\nendobj\n")
        w("%%EOF\n")
        return out.toByteArray()
    }

    private fun deflate(input: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(input)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) out.write(buf, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }

    private fun ascii85Encode(input: ByteArray): ByteArray {
        val sb = StringBuilder()
        var i = 0
        while (i < input.size) {
            val remaining = minOf(4, input.size - i)
            var value = 0L
            for (k in 0 until 4) {
                value = (value shl 8) or (if (k < remaining) (input[i + k].toInt() and 0xFF).toLong() else 0L)
            }
            if (remaining == 4 && value == 0L) {
                sb.append('z')
            } else {
                val chars = CharArray(5)
                var v = value
                for (k in 4 downTo 0) {
                    chars[k] = ((v % 85L) + 33L).toInt().toChar()
                    v /= 85L
                }
                sb.append(chars, 0, remaining + 1)
            }
            i += remaining
        }
        sb.append("~>")
        return sb.toString().toByteArray(StandardCharsets.ISO_8859_1)
    }
}
