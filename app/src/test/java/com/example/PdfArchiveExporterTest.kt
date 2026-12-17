package com.example

import com.example.data.backup.PdfArchiveLayoutEngine
import com.example.data.backup.PdfDrawCommand
import com.example.data.backup.PdfExportOptions
import com.example.data.backup.PdfJournalOrder
import com.example.data.backup.PdfTextStyle
import com.example.data.backup.TextWidthMeasurer
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity
import com.example.security.DiagnosticAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class PdfArchiveExporterTest {

    private val monospaceMeasurer = TextWidthMeasurer { text, style ->
        val charWidth = when (style) {
            PdfTextStyle.DOC_TITLE -> 9.2f
            PdfTextStyle.ENTRY_TITLE, PdfTextStyle.SECTION_TITLE, PdfTextStyle.SUBHEADING_1 -> 7.2f
            PdfTextStyle.SUBHEADING_2 -> 6.6f
            PdfTextStyle.META, PdfTextStyle.FOOTER, PdfTextStyle.BADGE -> 5.0f
            else -> 6.0f
        }
        text.length * charWidth
    }

    @Test
    fun planIncludesJournalAndMemoriesWithFormattingAndRunningFooters() {
        val journals = listOf(
            JournalEntryEntity(
                date = "2026-12-15",
                title = "Morning Focus Check",
                body = "# Priorities\n## Focus Sprint\n- Finish PDF exporter\n- Take a short walk\n\nFeeling steady.",
                updatedAt = 1_765_800_000_000L,
            )
        )
        val memories = listOf(
            MemoryEntity(
                id = "m-pinned",
                title = "Sprint Rule",
                body = "Use 10-minute focus blocks before checking notifications.",
                tags = "focus, routine",
                pinned = true,
                createdAt = 1_765_700_000_000L,
                updatedAt = 1_765_750_000_000L,
            ),
            MemoryEntity(
                id = "m-regular",
                title = "Evening Wind-Down",
                body = "Dim screen brightness after 9 PM.",
                tags = "sleep",
                pinned = false,
                createdAt = 1_765_600_000_000L,
                updatedAt = 1_765_650_000_000L,
            ),
        )

        val doc = PdfArchiveLayoutEngine.plan(
            journals = journals,
            memories = memories,
            options = PdfExportOptions(),
            measurer = monospaceMeasurer,
            exportedAt = LocalDateTime.of(2026, 12, 16, 20, 35),
            zoneId = ZoneOffset.UTC,
        )

        assertEquals(1, doc.exportedJournals)
        assertEquals(2, doc.exportedMemories)
        assertEquals(1, doc.pages.size)

        val textLines = doc.pages.first().commands
            .filterIsInstance<PdfDrawCommand.TextLine>()
            .map { it.text }

        assertTrue(textLines.any { it.contains("ADHD Archive — Journal & Memory Vault") })
        assertTrue(textLines.any { it == "DAILY JOURNAL (1)" })
        assertTrue(textLines.any { it == "Priorities" })
        assertTrue(textLines.any { it == "Focus Sprint" })
        assertTrue(textLines.any { it == "• Finish PDF exporter" })
        assertTrue(textLines.any { it == "MEMORY VAULT (2)" })
        assertTrue(textLines.any { it == "PINNED" })
        assertTrue(textLines.any { it.contains("#focus") && it.contains("#routine") })
        assertTrue(textLines.any { it == "Page 1 of 1" })
        assertTrue(DiagnosticAction.PDF_EXPORT.code == "pdf_export")
    }

    @Test
    fun longContentPaginatesCleanlyAndWrapsLongLinesAndUrls() {
        val longBody = (1..22).joinToString("\n\n") { idx ->
            "Paragraph $idx: " +
                "Structured reflection text explaining progress across tasks and checking " +
                "https://example.com/very/long/archive/path/with/no/spaces/segment-$idx-end"
        }
        val journals = listOf(
            JournalEntryEntity(
                date = "2026-12-16",
                title = "Deep Work Marathon",
                body = longBody,
                updatedAt = 1_765_850_000_000L,
            )
        )
        val memories = (1..10).map { i ->
            MemoryEntity(
                id = "mem-$i",
                title = "Note #$i",
                body = "Detailed note body #$i with enough content to push pagination cleanly across multiple pages.",
                tags = "archive",
                pinned = i == 1,
                createdAt = 1_765_000_000_000L + i,
                updatedAt = 1_765_000_000_000L + i,
            )
        }

        val doc = PdfArchiveLayoutEngine.plan(
            journals = journals,
            memories = memories,
            options = PdfExportOptions(),
            measurer = monospaceMeasurer,
            exportedAt = LocalDateTime.of(2026, 12, 16, 20, 35),
            zoneId = ZoneOffset.UTC,
        )

        assertTrue("Expected multi-page layout, got ${doc.pages.size}", doc.pages.size >= 3)

        val total = doc.pages.size
        doc.pages.forEachIndexed { idx, page ->
            val pageNum = idx + 1
            val lines = page.commands.filterIsInstance<PdfDrawCommand.TextLine>()
            assertTrue(lines.any { it.text == "Page $pageNum of $total" })
            lines.forEach { line ->
                assertTrue(
                    "Baseline ${line.baselineY} out of vertical bounds on page $pageNum",
                    line.baselineY >= PdfArchiveLayoutEngine.MARGIN_TOP &&
                        line.baselineY <= PdfArchiveLayoutEngine.FOOTER_Y + 1f,
                )
                val maxAllowedWidth = PdfArchiveLayoutEngine.PAGE_WIDTH - PdfArchiveLayoutEngine.MARGIN_RIGHT - line.x + 1f
                val actualWidth = monospaceMeasurer.measureWidth(line.text, line.style)
                assertTrue(
                    "Line '${line.text}' width $actualWidth exceeded $maxAllowedWidth",
                    actualWidth <= maxAllowedWidth,
                )
            }
        }
    }

    @Test
    fun optionsFilterPinnedOnlySectionsAndSortOrderAndFileNames() {
        val journals = listOf(
            JournalEntryEntity(date = "2026-12-01", title = "Older Day", body = "First", updatedAt = 100L),
            JournalEntryEntity(date = "2026-12-16", title = "Newer Day", body = "Second", updatedAt = 200L),
        )
        val memories = listOf(
            MemoryEntity(id = "1", title = "Keep Pinned", body = "A", tags = "", pinned = true, createdAt = 10L, updatedAt = 10L),
            MemoryEntity(id = "2", title = "Unpinned", body = "B", tags = "", pinned = false, createdAt = 20L, updatedAt = 20L),
        )

        val pinnedAndOldest = PdfArchiveLayoutEngine.plan(
            journals = journals,
            memories = memories,
            options = PdfExportOptions(
                includeJournals = true,
                includeMemories = true,
                pinnedMemoriesOnly = true,
                journalOrder = PdfJournalOrder.OLDEST_FIRST,
            ),
            measurer = monospaceMeasurer,
            exportedAt = LocalDateTime.of(2026, 12, 16, 20, 35),
            zoneId = ZoneOffset.UTC,
        )

        assertEquals(2, pinnedAndOldest.exportedJournals)
        assertEquals(1, pinnedAndOldest.exportedMemories)

        val textLines = pinnedAndOldest.pages.flatMap { it.commands }
            .filterIsInstance<PdfDrawCommand.TextLine>()
            .map { it.text }

        val olderIdx = textLines.indexOf("Older Day")
        val newerIdx = textLines.indexOf("Newer Day")
        assertTrue(olderIdx in 0 until newerIdx)
        assertTrue("Keep Pinned" in textLines)
        assertFalse("Unpinned" in textLines)

        val stamp = LocalDateTime.of(2026, 12, 16, 20, 35)
        assertEquals(
            "adhd-journal-vault-20261216-2035.pdf",
            PdfArchiveLayoutEngine.suggestedFileName(PdfExportOptions(true, true), stamp),
        )
        assertEquals(
            "adhd-journal-20261216-2035.pdf",
            PdfArchiveLayoutEngine.suggestedFileName(PdfExportOptions(true, false), stamp),
        )
        assertEquals(
            "adhd-memory-vault-20261216-2035.pdf",
            PdfArchiveLayoutEngine.suggestedFileName(PdfExportOptions(false, true), stamp),
        )
    }
}
