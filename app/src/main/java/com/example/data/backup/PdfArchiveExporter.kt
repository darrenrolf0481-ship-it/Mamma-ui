package com.example.data.backup

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.util.Log
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class PdfJournalOrder(val label: String) {
    NEWEST_FIRST("Newest first"),
    OLDEST_FIRST("Oldest first"),
}

data class PdfExportOptions(
    val includeJournals: Boolean = true,
    val includeMemories: Boolean = true,
    val pinnedMemoriesOnly: Boolean = false,
    val journalOrder: PdfJournalOrder = PdfJournalOrder.NEWEST_FIRST,
) {
    val isValid: Boolean get() = includeJournals || includeMemories
}

data class PdfExportSummary(
    val fileName: String,
    val pageCount: Int,
    val exportedJournals: Int,
    val exportedMemories: Int,
)

internal enum class PdfTextStyle {
    DOC_TITLE,
    DOC_SUBTITLE,
    SECTION_TITLE,
    ENTRY_KICKER,
    ENTRY_TITLE,
    SUBHEADING_1,
    SUBHEADING_2,
    META,
    BODY,
    BULLET,
    BADGE,
    FOOTER,
}

internal sealed interface PdfDrawCommand {
    data class TextLine(
        val text: String,
        val x: Float,
        val baselineY: Float,
        val style: PdfTextStyle,
        val colorHex: Int,
    ) : PdfDrawCommand

    data class HorizontalRule(
        val startX: Float,
        val endX: Float,
        val y: Float,
        val strokeWidth: Float,
        val colorHex: Int,
    ) : PdfDrawCommand

    data class VerticalAccent(
        val x: Float,
        val topY: Float,
        val bottomY: Float,
        val strokeWidth: Float,
        val colorHex: Int,
    ) : PdfDrawCommand

    data class FilledRoundRect(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val radius: Float,
        val colorHex: Int,
    ) : PdfDrawCommand
}

internal data class PlannedPdfPage(
    val pageNumber: Int,
    val commands: List<PdfDrawCommand>,
)

internal data class PlannedPdfDocument(
    val pages: List<PlannedPdfPage>,
    val exportedJournals: Int,
    val exportedMemories: Int,
)

internal fun interface TextWidthMeasurer {
    fun measureWidth(text: String, style: PdfTextStyle): Float
}

/**
 * Pure-Kotlin two-pass layout engine for neatly formatted US Letter (612x792 pt) PDF archives
 * containing Daily Journal entries and Memory Vault cards with automatic pagination, word wrapping,
 * Markdown headings/bullets, pinned highlights, and running "Page X of Y" footers.
 */
internal object PdfArchiveLayoutEngine {
    const val PAGE_WIDTH = 612f
    const val PAGE_HEIGHT = 792f
    const val MARGIN_LEFT = 48f
    const val MARGIN_RIGHT = 48f
    const val MARGIN_TOP = 50f
    const val CONTENT_WIDTH = PAGE_WIDTH - MARGIN_LEFT - MARGIN_RIGHT
    const val FOOTER_Y = PAGE_HEIGHT - 30f
    const val FOOTER_RULE_Y = PAGE_HEIGHT - 44f
    const val CONTENT_BOTTOM = PAGE_HEIGHT - 58f

    const val COLOR_INK_PRIMARY = 0xFF0F172A.toInt()
    const val COLOR_INK_BODY = 0xFF1E293B.toInt()
    const val COLOR_INK_MUTED = 0xFF64748B.toInt()
    const val COLOR_ACCENT_CYAN = 0xFF0891B2.toInt()
    const val COLOR_ACCENT_INDIGO = 0xFF4F46E5.toInt()
    const val COLOR_RULE_SUBTLE = 0xFFE2E8F0.toInt()
    const val COLOR_SURFACE_TINT = 0xFFF1F5F9.toInt()
    const val COLOR_PIN_BG = 0xFFE0F2FE.toInt()
    const val COLOR_PIN_TEXT = 0xFF0369A1.toInt()
    const val COLOR_WHITE = 0xFFFFFFFF.toInt()

    private val PRETTY_DATE: DateTimeFormatter =
        DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")
    private val TIMESTAMP_FMT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, yyyy • HH:mm").withZone(ZoneId.systemDefault())
    private val EXPORTED_AT_FMT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, yyyy 'at' HH:mm")

    fun plan(
        journals: List<JournalEntryEntity>,
        memories: List<MemoryEntity>,
        options: PdfExportOptions,
        measurer: TextWidthMeasurer,
        exportedAt: LocalDateTime = LocalDateTime.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): PlannedPdfDocument {
        val selectedJournals = if (options.includeJournals) {
            when (options.journalOrder) {
                PdfJournalOrder.NEWEST_FIRST -> journals.sortedByDescending { it.date }
                PdfJournalOrder.OLDEST_FIRST -> journals.sortedBy { it.date }
            }
        } else {
            emptyList()
        }

        val selectedMemories = if (options.includeMemories) {
            memories
                .filter { !options.pinnedMemoriesOnly || it.pinned }
                .sortedWith(
                    compareByDescending<MemoryEntity> { it.pinned }
                        .thenByDescending { it.updatedAt }
                )
        } else {
            emptyList()
        }

        val pages = mutableListOf<MutableList<PdfDrawCommand>>()
        var currentCommands = mutableListOf<PdfDrawCommand>()
        pages += currentCommands
        var cursorY = MARGIN_TOP

        fun startNewPage() {
            currentCommands = mutableListOf()
            pages += currentCommands
            cursorY = MARGIN_TOP
        }

        fun ensureSpace(neededHeight: Float) {
            if (cursorY + neededHeight > CONTENT_BOTTOM && cursorY > MARGIN_TOP + 24f) {
                startNewPage()
            }
        }

        fun drawWrappedLines(
            text: String,
            x: Float,
            maxWidth: Float,
            style: PdfTextStyle,
            lineHeight: Float,
            ascent: Float,
            colorHex: Int,
        ) {
            val wrapped = wrapParagraph(text, maxWidth, style, measurer)
            for (line in wrapped) {
                if (cursorY + lineHeight > CONTENT_BOTTOM) {
                    startNewPage()
                }
                currentCommands += PdfDrawCommand.TextLine(
                    text = line,
                    x = x,
                    baselineY = cursorY + ascent,
                    style = style,
                    colorHex = colorHex,
                )
                cursorY += lineHeight
            }
        }

        // Cover Header Card on Page 1
        val headerTitle = when {
            options.includeJournals && options.includeMemories -> "ADHD Archive — Journal & Memory Vault"
            options.includeJournals -> "ADHD Daily Journal Archive"
            else -> "ADHD Memory Vault Archive"
        }
        val scopeLabel = buildList {
            if (options.includeJournals) add("${selectedJournals.size} journal day(s)")
            if (options.includeMemories) {
                val pinNote = if (options.pinnedMemoriesOnly) " (pinned only)" else ""
                add("${selectedMemories.size} memory item(s)$pinNote")
            }
        }.joinToString("  •  ")

        val cardTop = cursorY
        val cardBottom = cardTop + 82f
        currentCommands += PdfDrawCommand.FilledRoundRect(
            left = MARGIN_LEFT,
            top = cardTop,
            right = PAGE_WIDTH - MARGIN_RIGHT,
            bottom = cardBottom,
            radius = 8f,
            colorHex = COLOR_SURFACE_TINT,
        )
        currentCommands += PdfDrawCommand.VerticalAccent(
            x = MARGIN_LEFT + 2f,
            topY = cardTop + 8f,
            bottomY = cardBottom - 8f,
            strokeWidth = 4f,
            colorHex = COLOR_ACCENT_CYAN,
        )
        currentCommands += PdfDrawCommand.TextLine(
            text = headerTitle,
            x = MARGIN_LEFT + 16f,
            baselineY = cardTop + 28f,
            style = PdfTextStyle.DOC_TITLE,
            colorHex = COLOR_INK_PRIMARY,
        )
        currentCommands += PdfDrawCommand.TextLine(
            text = "Exported ${EXPORTED_AT_FMT.format(exportedAt)}  •  $scopeLabel",
            x = MARGIN_LEFT + 16f,
            baselineY = cardTop + 49f,
            style = PdfTextStyle.DOC_SUBTITLE,
            colorHex = COLOR_INK_MUTED,
        )
        val dateRangeHint = if (selectedJournals.isNotEmpty()) {
            val minDate = selectedJournals.minOf { it.date }
            val maxDate = selectedJournals.maxOf { it.date }
            if (minDate == maxDate) "Journal Date: $minDate" else "Journal Range: $minDate to $maxDate"
        } else {
            "Local SQLite Archive • Private Export"
        }
        currentCommands += PdfDrawCommand.TextLine(
            text = dateRangeHint,
            x = MARGIN_LEFT + 16f,
            baselineY = cardTop + 67f,
            style = PdfTextStyle.META,
            colorHex = COLOR_ACCENT_INDIGO,
        )
        cursorY = cardBottom + 20f

        // Section 1: Daily Journal
        if (options.includeJournals) {
            ensureSpace(54f)
            drawSectionHeader(
                commands = currentCommands,
                title = "DAILY JOURNAL (${selectedJournals.size})",
                topY = cursorY,
                accentColorHex = COLOR_ACCENT_INDIGO,
            )
            cursorY += 32f

            if (selectedJournals.isEmpty()) {
                drawWrappedLines(
                    text = "No daily journal entries stored yet.",
                    x = MARGIN_LEFT,
                    maxWidth = CONTENT_WIDTH,
                    style = PdfTextStyle.META,
                    lineHeight = 16f,
                    ascent = 11f,
                    colorHex = COLOR_INK_MUTED,
                )
                cursorY += 12f
            } else {
                selectedJournals.forEachIndexed { index, entry ->
                    ensureSpace(74f)
                    val dateLabel = formatJournalDate(entry.date)
                    val updatedLabel = "Updated ${TIMESTAMP_FMT.withZone(zoneId).format(Instant.ofEpochMilli(entry.updatedAt))}"

                    currentCommands += PdfDrawCommand.TextLine(
                        text = dateLabel,
                        x = MARGIN_LEFT,
                        baselineY = cursorY + 10f,
                        style = PdfTextStyle.ENTRY_KICKER,
                        colorHex = COLOR_ACCENT_INDIGO,
                    )
                    val updatedW = measurer.measureWidth(updatedLabel, PdfTextStyle.META)
                    currentCommands += PdfDrawCommand.TextLine(
                        text = updatedLabel,
                        x = (PAGE_WIDTH - MARGIN_RIGHT - updatedW).coerceAtLeast(MARGIN_LEFT + 180f),
                        baselineY = cursorY + 10f,
                        style = PdfTextStyle.META,
                        colorHex = COLOR_INK_MUTED,
                    )
                    cursorY += 16f

                    drawWrappedLines(
                        text = entry.title.ifBlank { "Journal Entry ${entry.date}" },
                        x = MARGIN_LEFT,
                        maxWidth = CONTENT_WIDTH,
                        style = PdfTextStyle.ENTRY_TITLE,
                        lineHeight = 18f,
                        ascent = 13f,
                        colorHex = COLOR_INK_PRIMARY,
                    )
                    cursorY += 4f

                    val proseLines = entry.body.trim().lines()
                    if (proseLines.isEmpty() || (proseLines.size == 1 && proseLines.first().isBlank())) {
                        drawWrappedLines(
                            text = "(No reflection text)",
                            x = MARGIN_LEFT,
                            maxWidth = CONTENT_WIDTH,
                            style = PdfTextStyle.META,
                            lineHeight = 15f,
                            ascent = 11f,
                            colorHex = COLOR_INK_MUTED,
                        )
                    } else {
                        for (rawLine in proseLines) {
                            when {
                                rawLine.startsWith("# ") -> {
                                    cursorY += 4f
                                    drawWrappedLines(
                                        text = rawLine.removePrefix("# ").trim(),
                                        x = MARGIN_LEFT,
                                        maxWidth = CONTENT_WIDTH,
                                        style = PdfTextStyle.SUBHEADING_1,
                                        lineHeight = 17f,
                                        ascent = 12f,
                                        colorHex = COLOR_ACCENT_INDIGO,
                                    )
                                }
                                rawLine.startsWith("## ") -> {
                                    cursorY += 3f
                                    drawWrappedLines(
                                        text = rawLine.removePrefix("## ").trim(),
                                        x = MARGIN_LEFT,
                                        maxWidth = CONTENT_WIDTH,
                                        style = PdfTextStyle.SUBHEADING_2,
                                        lineHeight = 16f,
                                        ascent = 11.5f,
                                        colorHex = COLOR_INK_PRIMARY,
                                    )
                                }
                                rawLine.startsWith("- ") || rawLine.startsWith("* ") -> {
                                    val bulletText = "•  ${rawLine.drop(2).trim()}"
                                    drawWrappedLines(
                                        text = bulletText,
                                        x = MARGIN_LEFT + 10f,
                                        maxWidth = CONTENT_WIDTH - 10f,
                                        style = PdfTextStyle.BULLET,
                                        lineHeight = 15f,
                                        ascent = 11f,
                                        colorHex = COLOR_INK_BODY,
                                    )
                                }
                                rawLine.isBlank() -> {
                                    cursorY += 6f
                                }
                                else -> {
                                    drawWrappedLines(
                                        text = rawLine,
                                        x = MARGIN_LEFT,
                                        maxWidth = CONTENT_WIDTH,
                                        style = PdfTextStyle.BODY,
                                        lineHeight = 15f,
                                        ascent = 11f,
                                        colorHex = COLOR_INK_BODY,
                                    )
                                }
                            }
                        }
                    }

                    cursorY += 10f
                    if (index < selectedJournals.lastIndex) {
                        ensureSpace(14f)
                        currentCommands += PdfDrawCommand.HorizontalRule(
                            startX = MARGIN_LEFT,
                            endX = PAGE_WIDTH - MARGIN_RIGHT,
                            y = cursorY,
                            strokeWidth = 0.75f,
                            colorHex = COLOR_RULE_SUBTLE,
                        )
                        cursorY += 14f
                    }
                }
            }
        }

        // Section 2: Memory Vault
        if (options.includeMemories) {
            if (options.includeJournals) {
                cursorY += 12f
                if (cursorY + 120f > CONTENT_BOTTOM) {
                    startNewPage()
                }
            }
            ensureSpace(54f)
            drawSectionHeader(
                commands = currentCommands,
                title = "MEMORY VAULT (${selectedMemories.size})",
                topY = cursorY,
                accentColorHex = COLOR_ACCENT_CYAN,
            )
            cursorY += 32f

            if (selectedMemories.isEmpty()) {
                drawWrappedLines(
                    text = if (options.pinnedMemoriesOnly) {
                        "No pinned memories matched the selected filter."
                    } else {
                        "No memories saved in the Vault yet."
                    },
                    x = MARGIN_LEFT,
                    maxWidth = CONTENT_WIDTH,
                    style = PdfTextStyle.META,
                    lineHeight = 16f,
                    ascent = 11f,
                    colorHex = COLOR_INK_MUTED,
                )
            } else {
                selectedMemories.forEachIndexed { index, memory ->
                    ensureSpace(78f)
                    val entryStartPageIdx = pages.lastIndex
                    val entryStartY = cursorY
                    val textLeft = MARGIN_LEFT + 12f
                    val textWidth = CONTENT_WIDTH - 12f

                    if (memory.pinned) {
                        currentCommands += PdfDrawCommand.FilledRoundRect(
                            left = textLeft,
                            top = cursorY,
                            right = textLeft + 54f,
                            bottom = cursorY + 14f,
                            radius = 4f,
                            colorHex = COLOR_PIN_BG,
                        )
                        currentCommands += PdfDrawCommand.TextLine(
                            text = "PINNED",
                            x = textLeft + 8f,
                            baselineY = cursorY + 10.5f,
                            style = PdfTextStyle.BADGE,
                            colorHex = COLOR_PIN_TEXT,
                        )
                        val updatedText = "Updated ${TIMESTAMP_FMT.withZone(zoneId).format(Instant.ofEpochMilli(memory.updatedAt))}"
                        currentCommands += PdfDrawCommand.TextLine(
                            text = updatedText,
                            x = textLeft + 62f,
                            baselineY = cursorY + 10.5f,
                            style = PdfTextStyle.META,
                            colorHex = COLOR_INK_MUTED,
                        )
                        cursorY += 18f
                    } else {
                        val updatedText = "Updated ${TIMESTAMP_FMT.withZone(zoneId).format(Instant.ofEpochMilli(memory.updatedAt))}"
                        currentCommands += PdfDrawCommand.TextLine(
                            text = updatedText,
                            x = textLeft,
                            baselineY = cursorY + 10f,
                            style = PdfTextStyle.META,
                            colorHex = COLOR_INK_MUTED,
                        )
                        cursorY += 15f
                    }

                    drawWrappedLines(
                        text = memory.title.ifBlank { "Memory" },
                        x = textLeft,
                        maxWidth = textWidth,
                        style = PdfTextStyle.ENTRY_TITLE,
                        lineHeight = 18f,
                        ascent = 13f,
                        colorHex = COLOR_INK_PRIMARY,
                    )
                    cursorY += 2f

                    val tagList = memory.tagList()
                    if (tagList.isNotEmpty()) {
                        val tagLine = tagList.joinToString("   ") { "#$it" }
                        drawWrappedLines(
                            text = tagLine,
                            x = textLeft,
                            maxWidth = textWidth,
                            style = PdfTextStyle.META,
                            lineHeight = 14f,
                            ascent = 10f,
                            colorHex = COLOR_ACCENT_CYAN,
                        )
                        cursorY += 3f
                    }

                    val bodyLines = memory.body.trim().lines()
                    if (bodyLines.isNotEmpty() && !(bodyLines.size == 1 && bodyLines.first().isBlank())) {
                        for (line in bodyLines) {
                            if (line.isBlank()) {
                                cursorY += 5f
                            } else {
                                drawWrappedLines(
                                    text = line,
                                    x = textLeft,
                                    maxWidth = textWidth,
                                    style = PdfTextStyle.BODY,
                                    lineHeight = 15f,
                                    ascent = 11f,
                                    colorHex = COLOR_INK_BODY,
                                )
                            }
                        }
                    }

                    // Draw left accent bar on the starting page segment if it stayed on that page
                    val barColor = if (memory.pinned) COLOR_ACCENT_CYAN else COLOR_RULE_SUBTLE
                    val barBottom = if (pages.lastIndex == entryStartPageIdx) {
                        cursorY
                    } else {
                        CONTENT_BOTTOM
                    }
                    if (barBottom > entryStartY + 8f) {
                        pages[entryStartPageIdx] += PdfDrawCommand.VerticalAccent(
                            x = MARGIN_LEFT + 1.5f,
                            topY = entryStartY + 2f,
                            bottomY = barBottom,
                            strokeWidth = if (memory.pinned) 3f else 2f,
                            colorHex = barColor,
                        )
                    }

                    cursorY += 10f
                    if (index < selectedMemories.lastIndex) {
                        ensureSpace(14f)
                        currentCommands += PdfDrawCommand.HorizontalRule(
                            startX = MARGIN_LEFT,
                            endX = PAGE_WIDTH - MARGIN_RIGHT,
                            y = cursorY,
                            strokeWidth = 0.75f,
                            colorHex = COLOR_RULE_SUBTLE,
                        )
                        cursorY += 14f
                    }
                }
            }
        }

        // Attach running footers ("Page X of Y") to every planned page
        val totalPages = pages.size
        val plannedPages = pages.mapIndexed { index, cmds ->
            val pageNumber = index + 1
            val pageLabel = "Page $pageNumber of $totalPages"
            val pageLabelWidth = measurer.measureWidth(pageLabel, PdfTextStyle.FOOTER)
            cmds += PdfDrawCommand.HorizontalRule(
                startX = MARGIN_LEFT,
                endX = PAGE_WIDTH - MARGIN_RIGHT,
                y = FOOTER_RULE_Y,
                strokeWidth = 0.75f,
                colorHex = COLOR_RULE_SUBTLE,
            )
            cmds += PdfDrawCommand.TextLine(
                text = "ADHD Archive • Private Local Export",
                x = MARGIN_LEFT,
                baselineY = FOOTER_Y,
                style = PdfTextStyle.FOOTER,
                colorHex = COLOR_INK_MUTED,
            )
            cmds += PdfDrawCommand.TextLine(
                text = pageLabel,
                x = PAGE_WIDTH - MARGIN_RIGHT - pageLabelWidth,
                baselineY = FOOTER_Y,
                style = PdfTextStyle.FOOTER,
                colorHex = COLOR_INK_MUTED,
            )
            PlannedPdfPage(pageNumber = pageNumber, commands = cmds.toList())
        }

        return PlannedPdfDocument(
            pages = plannedPages,
            exportedJournals = selectedJournals.size,
            exportedMemories = selectedMemories.size,
        )
    }

    private fun drawSectionHeader(
        commands: MutableList<PdfDrawCommand>,
        title: String,
        topY: Float,
        accentColorHex: Int,
    ) {
        commands += PdfDrawCommand.FilledRoundRect(
            left = MARGIN_LEFT,
            top = topY,
            right = PAGE_WIDTH - MARGIN_RIGHT,
            bottom = topY + 24f,
            radius = 5f,
            colorHex = COLOR_SURFACE_TINT,
        )
        commands += PdfDrawCommand.VerticalAccent(
            x = MARGIN_LEFT + 2f,
            topY = topY + 4f,
            bottomY = topY + 20f,
            strokeWidth = 3.5f,
            colorHex = accentColorHex,
        )
        commands += PdfDrawCommand.TextLine(
            text = title,
            x = MARGIN_LEFT + 12f,
            baselineY = topY + 16f,
            style = PdfTextStyle.SECTION_TITLE,
            colorHex = COLOR_INK_PRIMARY,
        )
    }

    internal fun wrapParagraph(
        text: String,
        maxWidth: Float,
        style: PdfTextStyle,
        measurer: TextWidthMeasurer,
    ): List<String> {
        val clean = text.trimEnd()
        if (clean.isEmpty()) return listOf("")
        val words = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return listOf("")

        val result = mutableListOf<String>()
        val line = StringBuilder()
        for (word in words) {
            val candidate = if (line.isEmpty()) word else "$line $word"
            if (measurer.measureWidth(candidate, style) <= maxWidth) {
                if (line.isNotEmpty()) line.append(' ')
                line.append(word)
            } else {
                if (line.isNotEmpty()) {
                    result += line.toString()
                    line.clear()
                }
                if (measurer.measureWidth(word, style) <= maxWidth) {
                    line.append(word)
                } else {
                    // Break extra-long token / URL cleanly across lines
                    val chunk = StringBuilder()
                    for (ch in word) {
                        val next = "$chunk$ch"
                        if (chunk.isNotEmpty() && measurer.measureWidth(next, style) > maxWidth) {
                            result += chunk.toString()
                            chunk.clear()
                        }
                        chunk.append(ch)
                    }
                    if (chunk.isNotEmpty()) {
                        line.append(chunk)
                    }
                }
            }
        }
        if (line.isNotEmpty()) {
            result += line.toString()
        }
        return result
    }

    internal fun formatJournalDate(rawDate: String): String = try {
        val parsed = LocalDate.parse(rawDate)
        "${parsed.format(PRETTY_DATE)}  •  $rawDate"
    } catch (_: Exception) {
        rawDate
    }

    fun suggestedFileName(
        options: PdfExportOptions,
        now: LocalDateTime = LocalDateTime.now(),
    ): String {
        val stamp = now.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))
        val prefix = when {
            options.includeJournals && options.includeMemories -> "adhd-journal-vault"
            options.includeJournals -> "adhd-journal"
            else -> "adhd-memory-vault"
        }
        return "$prefix-$stamp.pdf"
    }
}

/**
 * Renders [PlannedPdfDocument] using Android's native [PdfDocument] and writes directly
 * to a user-selected SAF URI (`ACTION_CREATE_DOCUMENT`) with zero storage permissions.
 */
class PdfArchiveExporter(private val context: Context) {

    suspend fun exportToUri(
        targetUri: Uri,
        journals: List<JournalEntryEntity>,
        memories: List<MemoryEntity>,
        options: PdfExportOptions,
    ): Result<PdfExportSummary> = withContext(Dispatchers.IO) {
        if (!options.isValid) {
            return@withContext Result.failure(IllegalArgumentException("Select at least Journal or Memory Vault to export."))
        }
        val paints = createPaintPalette()
        val measurer = TextWidthMeasurer { text, style ->
            paints.getValue(style).measureText(text)
        }
        val planned = PdfArchiveLayoutEngine.plan(
            journals = journals,
            memories = memories,
            options = options,
            measurer = measurer,
        )

        val pdf = PdfDocument()
        try {
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
            }

            for (plannedPage in planned.pages) {
                val pageInfo = PdfDocument.PageInfo.Builder(
                    PdfArchiveLayoutEngine.PAGE_WIDTH.toInt(),
                    PdfArchiveLayoutEngine.PAGE_HEIGHT.toInt(),
                    plannedPage.pageNumber,
                ).create()
                val page = pdf.startPage(pageInfo)
                renderCommands(
                    canvas = page.canvas,
                    commands = plannedPage.commands,
                    textPaints = paints,
                    fillPaint = fillPaint,
                    strokePaint = strokePaint,
                )
                pdf.finishPage(page)
            }

            val output: OutputStream = context.contentResolver.openOutputStream(targetUri, "w")
                ?: throw IOException("Could not open destination PDF file.")
            output.use { stream ->
                pdf.writeTo(stream)
                stream.flush()
            }

            val displayName = androidx.documentfile.provider.DocumentFile.fromSingleUri(context, targetUri)?.name
                ?: PdfArchiveLayoutEngine.suggestedFileName(options)

            Result.success(
                PdfExportSummary(
                    fileName = displayName,
                    pageCount = planned.pages.size,
                    exportedJournals = planned.exportedJournals,
                    exportedMemories = planned.exportedMemories,
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "PDF export failed", e)
            Result.failure(IOException(e.message ?: "Failed to write PDF export."))
        } finally {
            pdf.close()
        }
    }

    private fun renderCommands(
        canvas: Canvas,
        commands: List<PdfDrawCommand>,
        textPaints: Map<PdfTextStyle, Paint>,
        fillPaint: Paint,
        strokePaint: Paint,
    ) {
        canvas.drawColor(Color.WHITE)
        for (cmd in commands) {
            when (cmd) {
                is PdfDrawCommand.FilledRoundRect -> {
                    fillPaint.color = cmd.colorHex
                    canvas.drawRoundRect(
                        RectF(cmd.left, cmd.top, cmd.right, cmd.bottom),
                        cmd.radius,
                        cmd.radius,
                        fillPaint,
                    )
                }
                is PdfDrawCommand.HorizontalRule -> {
                    strokePaint.color = cmd.colorHex
                    strokePaint.strokeWidth = cmd.strokeWidth
                    canvas.drawLine(cmd.startX, cmd.y, cmd.endX, cmd.y, strokePaint)
                }
                is PdfDrawCommand.VerticalAccent -> {
                    strokePaint.color = cmd.colorHex
                    strokePaint.strokeWidth = cmd.strokeWidth
                    canvas.drawLine(cmd.x, cmd.topY, cmd.x, cmd.bottomY, strokePaint)
                }
                is PdfDrawCommand.TextLine -> {
                    val paint = textPaints.getValue(cmd.style)
                    paint.color = cmd.colorHex
                    canvas.drawText(cmd.text, cmd.x, cmd.baselineY, paint)
                }
            }
        }
    }

    private fun createPaintPalette(): Map<PdfTextStyle, Paint> {
        val sansRegular = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        val sansBold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        fun textPaint(size: Float, typeface: Typeface): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.typeface = typeface
        }
        return mapOf(
            PdfTextStyle.DOC_TITLE to textPaint(16.5f, sansBold),
            PdfTextStyle.DOC_SUBTITLE to textPaint(10f, sansRegular),
            PdfTextStyle.SECTION_TITLE to textPaint(11.5f, sansBold),
            PdfTextStyle.ENTRY_KICKER to textPaint(9.5f, sansBold),
            PdfTextStyle.ENTRY_TITLE to textPaint(12.5f, sansBold),
            PdfTextStyle.SUBHEADING_1 to textPaint(11.5f, sansBold),
            PdfTextStyle.SUBHEADING_2 to textPaint(10.8f, sansBold),
            PdfTextStyle.META to textPaint(8.8f, sansRegular),
            PdfTextStyle.BODY to textPaint(10.2f, sansRegular),
            PdfTextStyle.BULLET to textPaint(10.2f, sansRegular),
            PdfTextStyle.BADGE to textPaint(8f, sansBold),
            PdfTextStyle.FOOTER to textPaint(8.5f, sansRegular),
        )
    }

    companion object {
        private const val TAG = "PdfArchiveExporter"
    }
}
