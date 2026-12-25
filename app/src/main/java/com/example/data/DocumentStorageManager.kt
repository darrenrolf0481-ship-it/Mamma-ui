package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.example.data.local.DocumentEntity
import com.example.data.network.LlmAttachment
import com.example.data.network.LlmAttachmentType
import com.example.sensors.CameraSnapshotResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream

data class PreparedMediaPayload(
    val displayName: String,
    val category: String,
    val mimeType: String,
    val byteSize: Long,
    val summaryLabel: String,
    val textContext: String = "",
    val llmAttachments: List<LlmAttachment> = emptyList(),
)

data class PdfVisualRenderPlan(
    val pageIndices: List<Int>,
    val maxImagePx: Int,
    val jpegQuality: Int,
    val maxTotalImageBytes: Int,
)

private data class PdfRenderOutcome(
    val totalPages: Int,
    val renderedPageNumbers: List<Int>,
    val attachments: List<LlmAttachment>,
    val stoppedForBudget: Boolean,
)

/**
 * Manages persistent, SAF-uploaded documents (text, Markdown, PDF, images, audio, video, general files)
 * in app-private storage (`filesDir/documents/`).
 *
 * Clean split invariants:
 * - Zero storage permissions required (uses Android SAF `ACTION_OPEN_DOCUMENT` only).
 * - Enforces a hard 100 MiB streaming cap ([MAX_DOCUMENT_BYTES]) written directly to disk in chunks
 *   so large PDFs/media never OOM Java heap.
 * - Never affects Camera (remains RAM-only) or Location (remains transient).
 */
class DocumentStorageManager(
    private val context: Context,
    private val videoAudioExtractor: (File, String) -> VideoAudioExtractionResult = { file, fileName ->
        VideoAudioExtractor.extract(
            cacheDir = context.cacheDir,
            videoFile = file,
            videoFileName = fileName,
            maxOutputBytes = MAX_TRANSCRIPTION_AUDIO_BYTES,
        )
    },
) {

    private val documentsDir: File
        get() = File(context.filesDir, DOCUMENTS_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }

    suspend fun importFromSafUri(
        uri: Uri,
        notes: String = "",
        tags: String = "",
    ): Result<DocumentEntity> = withContext(Dispatchers.IO) {
        var tempFile: File? = null
        try {
            val docFile = DocumentFile.fromSingleUri(context, uri)
            val rawName = resolveDisplayName(uri, docFile)
            val safeDisplayName = sanitizeDisplayName(rawName)
            val declaredLength = docFile?.length() ?: 0L
            if (declaredLength > MAX_DOCUMENT_BYTES) {
                return@withContext Result.failure(IOException(OVERSIZE_MESSAGE))
            }

            val detectedMime = (context.contentResolver.getType(uri) ?: docFile?.type)
                ?.trim()
                ?.takeIf { it.isNotEmpty() && it != "*/*" }
                ?: inferMimeFromFileName(safeDisplayName)

            val id = UUID.randomUUID().toString()
            val storageFileName = safeStorageFileName(id)
            val targetFile = resolveSafeFile(storageFileName)
            tempFile = File(documentsDir, "$storageFileName.tmp-${System.nanoTime()}")

            val byteSize = context.contentResolver.openInputStream(uri)?.use { stream ->
                copyStreamBounded(
                    stream = stream,
                    targetFile = tempFile,
                    maxBytes = MAX_DOCUMENT_BYTES.toLong(),
                    oversizeMessage = OVERSIZE_MESSAGE,
                )
            } ?: return@withContext Result.failure(IOException("Could not open selected document."))

            if (byteSize <= 0L) {
                tempFile.delete()
                return@withContext Result.failure(IOException("Selected document is empty."))
            }

            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            tempFile = null

            val category = classifyCategory(detectedMime, safeDisplayName)
            val extracted = extractPreviewSummary(
                category = category,
                mimeType = detectedMime,
                fileName = safeDisplayName,
                storedFile = targetFile,
            )

            val now = System.currentTimeMillis()
            val normalizedTags = tags
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString(", ")

            Result.success(
                DocumentEntity(
                    id = id,
                    fileName = safeDisplayName,
                    mimeType = detectedMime,
                    category = category,
                    byteSize = byteSize,
                    notes = notes.trim(),
                    tags = normalizedTags,
                    extractedText = extracted,
                    storageFileName = storageFileName,
                    createdAt = now,
                    updatedAt = now,
                )
            )
        } catch (e: IOException) {
            tempFile?.delete()
            Result.failure(e)
        } catch (e: CancellationException) {
            tempFile?.delete()
            throw e
        } catch (_: Exception) {
            tempFile?.delete()
            Result.failure(IOException("Could not import selected document."))
        }
    }

    fun openStoredFile(storageFileName: String): File? {
        val file = runCatching { resolveSafeFile(storageFileName) }.getOrNull() ?: return null
        if (!file.exists() || !file.isFile) return null
        if (file.length() > MAX_DOCUMENT_BYTES) return null
        return file
    }

    suspend fun readBytes(storageFileName: String): ByteArray? = withContext(Dispatchers.IO) {
        val file = openStoredFile(storageFileName) ?: return@withContext null
        runCatching { file.readBytes() }.getOrNull()
    }

    suspend fun writeBytes(storageFileName: String, bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        if (bytes.size > MAX_DOCUMENT_BYTES) return@withContext false
        runCatching {
            val file = resolveSafeFile(storageFileName)
            val tempFile = File(documentsDir, "${file.name}.tmp-${System.nanoTime()}")
            try {
                tempFile.writeBytes(bytes)
                if (!tempFile.renameTo(file)) {
                    tempFile.copyTo(file, overwrite = true)
                }
                true
            } finally {
                runCatching { if (tempFile.exists()) tempFile.delete() }
            }
        }.getOrDefault(false)
    }

    suspend fun deleteFile(storageFileName: String) = withContext(Dispatchers.IO) {
        runCatching {
            val file = resolveSafeFile(storageFileName)
            if (file.exists()) file.delete()
        }
    }

    /**
     * Reads full text content directly from the persisted file on disk (including live page-by-page
     * PDF extraction with optional 1-based [startPage]/[endPage], plus full UTF-8/DOCX extraction)
     * without the Room `extractedText` column cap, falling back to `document.extractedText`.
     */
    suspend fun readFullTextContent(
        document: DocumentEntity,
        startPage: Int? = null,
        endPage: Int? = null,
    ): String = withContext(Dispatchers.IO) {
        val file = openStoredFile(document.storageFileName) ?: return@withContext document.extractedText
        if (file.length() <= 0L) return@withContext document.extractedText
        val effectiveMime = document.mimeType.trim()
            .takeIf { it.isNotEmpty() && it != "*/*" && it != "application/octet-stream" }
            ?: inferMimeFromFileName(document.fileName)
        when {
            document.category == CATEGORY_PDF || effectiveMime == "application/pdf" -> {
                val extraction = PdfTextExtractor.extractPages(
                    file = file,
                    startPage = (startPage ?: 1).coerceAtLeast(1),
                    endPage = (endPage ?: Int.MAX_VALUE).coerceAtLeast(1),
                    maxTotalChars = MAX_FULL_TEXT_READ_CHARS,
                )
                val formatted = extraction.formatAsDocumentText(MAX_FULL_TEXT_READ_CHARS)
                if (formatted.isNotBlank()) {
                    val header = if (startPage != null || endPage != null) {
                        val actualStart = extraction.pages.firstOrNull()?.pageNumber ?: (startPage ?: 1)
                        val actualEnd = extraction.pages.lastOrNull()?.pageNumber ?: actualStart
                        "[PDF Pages $actualStart–$actualEnd of ${extraction.totalPages}]\n\n"
                    } else {
                        "[PDF: ${extraction.totalPages} page${if (extraction.totalPages == 1) "" else "s"} — text extracted from ${extraction.pagesWithText}/${extraction.totalPages} page${if (extraction.totalPages == 1) "" else "s"}]\n\n"
                    }
                    "$header$formatted"
                } else {
                    val pageCount = extraction.totalPages.takeIf { it > 0 } ?: queryPdfPageCount(file)
                    val sizeLabel = formatByteSize(file.length())
                    val pageInfo = if (pageCount > 0) "$pageCount page${if (pageCount == 1) "" else "s"}, " else ""
                    "PDF document ($pageInfo$sizeLabel — no extractable text layer; attach this PDF to chat to inspect its pages visually)."
                }
            }
            isDocxFile(effectiveMime, document.fileName) -> {
                val bytes = readFilePrefixBounded(file, MAX_TEXT_IN_MEMORY_BYTES)
                extractDocxText(bytes, maxChars = MAX_FULL_TEXT_READ_CHARS).ifEmpty { document.extractedText }
            }
            document.category == CATEGORY_TEXT || looksLikeUtf8Text(readFilePrefixBounded(file, 4096)) -> {
                val bytes = readFilePrefixBounded(file, MAX_TEXT_IN_MEMORY_BYTES)
                bytes.toString(Charsets.UTF_8)
                    .replace("\u0000", "")
                    .trim()
                    .take(MAX_FULL_TEXT_READ_CHARS)
            }
            document.category == CATEGORY_AUDIO -> {
                val base = document.extractedText.ifBlank {
                    val meta = extractMediaMetadata(file)
                    val extra = if (meta.isNotEmpty()) "$meta, " else ""
                    "Audio ($effectiveMime, $extra${formatByteSize(file.length())})"
                }
                "$base\n(Binary audio stored in Vault; tap 'Attach to Chat' on this document to send native audio.)"
            }
            else -> document.extractedText
        }
    }

    /**
     * Decodes a persisted IMAGE document into a downscaled (<= 1024 px) in-memory JPEG
     * suitable for attaching to a chat message.
     */
    suspend fun decodeImageForChat(document: DocumentEntity): Result<CameraSnapshotResult> =
        withContext(Dispatchers.IO) {
            if (document.category != CATEGORY_IMAGE) {
                return@withContext Result.failure(IllegalArgumentException("Document is not an image."))
            }
            val file = openStoredFile(document.storageFileName)
            if (file == null || !file.exists()) {
                return@withContext Result.failure(IOException("Image file is missing from local storage."))
            }
            try {
                val encoded = decodeAndCompressImageFile(file, MAX_CHAT_IMAGE_PX, 85, document.fileName)
                    ?: return@withContext Result.failure(IOException("Could not decode image."))
                Result.success(encoded)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Result.failure(IOException("Failed to prepare image attachment."))
            }
        }

    suspend fun prepareFromSafUri(
        uri: Uri,
        audioTranscriber: (suspend (ByteArray, String) -> Result<String>)? = null,
    ): Result<PreparedMediaPayload> = withContext(Dispatchers.IO) {
        var tempFile: File? = null
        try {
            val docFile = DocumentFile.fromSingleUri(context, uri)
            val safeDisplayName = sanitizeDisplayName(resolveDisplayName(uri, docFile))
            val declaredLength = docFile?.length() ?: 0L
            if (declaredLength > MAX_MEDIA_INPUT_BYTES) {
                return@withContext Result.failure(IOException(MEDIA_OVERSIZE_MESSAGE))
            }
            val detectedMime = (context.contentResolver.getType(uri) ?: docFile?.type)
                ?.trim()
                ?.takeIf { it.isNotEmpty() && it != "*/*" }
                ?: inferMimeFromFileName(safeDisplayName)

            tempFile = createEmptyTempMediaFile(safeDisplayName)
            val byteSize = context.contentResolver.openInputStream(uri)?.use { stream ->
                copyStreamBounded(
                    stream = stream,
                    targetFile = tempFile,
                    maxBytes = MAX_MEDIA_INPUT_BYTES.toLong(),
                    oversizeMessage = MEDIA_OVERSIZE_MESSAGE,
                )
            } ?: return@withContext Result.failure(IOException("Could not open selected file."))

            if (byteSize <= 0L) {
                return@withContext Result.failure(IOException("Selected file is empty."))
            }
            prepareFileForLlm(
                file = tempFile,
                fileName = safeDisplayName,
                mimeType = detectedMime,
                audioTranscriber = audioTranscriber,
            )
        } catch (e: IOException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.failure(IOException("Could not prepare selected file for chat."))
        } finally {
            tempFile?.delete()
        }
    }

    suspend fun prepareDocumentForLlm(
        document: DocumentEntity,
        audioTranscriber: (suspend (ByteArray, String) -> Result<String>)? = null,
    ): Result<PreparedMediaPayload> =
        withContext(Dispatchers.IO) {
            val file = openStoredFile(document.storageFileName)
                ?: return@withContext Result.failure(IOException("Document file is missing from local storage."))
            prepareFileForLlm(
                file = file,
                fileName = document.fileName,
                mimeType = document.mimeType,
                notes = document.notes,
                audioTranscriber = audioTranscriber,
            )
        }

    suspend fun prepareForLlm(
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        notes: String = "",
        audioTranscriber: (suspend (ByteArray, String) -> Result<String>)? = null,
    ): Result<PreparedMediaPayload> = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) {
            return@withContext Result.failure(IOException("Attachment is empty."))
        }
        val safeName = sanitizeDisplayName(fileName)
        val tempFile = createTempMediaFile(safeName, bytes)
        try {
            prepareFileForLlm(
                file = tempFile,
                fileName = safeName,
                mimeType = mimeType,
                notes = notes,
                audioTranscriber = audioTranscriber,
            )
        } finally {
            tempFile.delete()
        }
    }

    suspend fun prepareFileForLlm(
        file: File,
        fileName: String,
        mimeType: String,
        notes: String = "",
        audioTranscriber: (suspend (ByteArray, String) -> Result<String>)? = null,
    ): Result<PreparedMediaPayload> = withContext(Dispatchers.IO) {
        val fileSize = file.length()
        if (!file.exists() || fileSize <= 0L) {
            return@withContext Result.failure(IOException("Attachment is empty."))
        }
        val safeName = sanitizeDisplayName(fileName)
        val effectiveMime = mimeType.trim()
            .takeIf { it.isNotEmpty() && it != "*/*" && it != "application/octet-stream" }
            ?: inferMimeFromFileName(safeName)
        val category = classifyCategory(effectiveMime, safeName)
        val sizeLabel = formatByteSize(fileSize)
        val notesLine = notes.trim().takeIf { it.isNotEmpty() }?.let { "\nNotes: $it" }.orEmpty()

        try {
            when {
                category == CATEGORY_IMAGE -> {
                    val encoded = decodeAndCompressImageFile(file, MAX_CHAT_IMAGE_PX, 85, safeName)
                        ?: return@withContext Result.failure(IOException("Could not decode image '$safeName'."))
                    Result.success(
                        PreparedMediaPayload(
                            displayName = safeName,
                            category = CATEGORY_IMAGE,
                            mimeType = "image/jpeg",
                            byteSize = fileSize,
                            summaryLabel = "Image • ${encoded.width}×${encoded.height}",
                            textContext = "[Attached Image: $safeName (${encoded.width}×${encoded.height}, $sizeLabel)]$notesLine",
                            llmAttachments = listOf(
                                LlmAttachment(
                                    type = LlmAttachmentType.IMAGE,
                                    fileName = safeName,
                                    mimeType = "image/jpeg",
                                    base64Data = Base64.getEncoder().encodeToString(encoded.jpegBytes),
                                )
                            ),
                        )
                    )
                }

                category == CATEGORY_AUDIO -> {
                    val meta = extractMediaMetadata(file)
                    val openRouterFormat = inferOpenRouterAudioFormat(effectiveMime, safeName)
                    val metaPart = if (meta.isNotEmpty()) "$meta, " else ""
                    if (openRouterFormat != null && fileSize <= MAX_INLINE_AUDIO_BYTES) {
                        val audioBytes = file.readBytes()
                        val b64 = Base64.getEncoder().encodeToString(audioBytes)
                        // Option 2 (mandatory guarantee): always attempt transcription alongside native input_audio
                        // so Mama still receives the words even if a model silently ignores input_audio.
                        val transcript = if (audioTranscriber != null && fileSize <= MAX_TRANSCRIPTION_AUDIO_BYTES) {
                            runCatching {
                                audioTranscriber(audioBytes, effectiveMime).getOrNull()?.trim()
                            }.getOrNull()?.takeIf { it.isNotBlank() }
                        } else {
                            null
                        }
                        val transcriptBlock = transcript?.let {
                            "\n\n[Audio Transcript — $safeName]\n${it.take(MAX_CHAT_TEXT_CHARS)}"
                        }.orEmpty()
                        val summary = when {
                            transcript != null && meta.isNotEmpty() -> "Audio • $meta + Transcript"
                            transcript != null -> "Audio • $sizeLabel + Transcript"
                            meta.isNotEmpty() -> "Audio • $meta"
                            else -> "Audio • $sizeLabel"
                        }
                        Result.success(
                            PreparedMediaPayload(
                                displayName = safeName,
                                category = CATEGORY_AUDIO,
                                mimeType = effectiveMime,
                                byteSize = fileSize,
                                summaryLabel = summary,
                                textContext = "[Attached Audio: $safeName ($effectiveMime, $metaPart$sizeLabel)]$notesLine$transcriptBlock",
                                llmAttachments = listOf(
                                    LlmAttachment(
                                        type = LlmAttachmentType.AUDIO,
                                        fileName = safeName,
                                        mimeType = effectiveMime,
                                        base64Data = b64,
                                        audioFormat = openRouterFormat,
                                    )
                                ),
                            )
                        )
                    } else {
                        val reason = if (openRouterFormat == null) {
                            "unsupported native format '$effectiveMime'"
                        } else {
                            "exceeds ${formatByteSize(MAX_INLINE_AUDIO_BYTES.toLong())} native inline audio limit"
                        }
                        val fallbackTranscript = if (
                            audioTranscriber != null && fileSize <= MAX_TRANSCRIPTION_AUDIO_BYTES
                        ) {
                            runCatching {
                                audioTranscriber(file.readBytes(), effectiveMime).getOrNull()?.trim()
                            }.getOrNull()?.takeIf { it.isNotBlank() }
                        } else {
                            null
                        }
                        if (fallbackTranscript != null) {
                            val clipped = fallbackTranscript.take(MAX_CHAT_TEXT_CHARS)
                            Result.success(
                                PreparedMediaPayload(
                                    displayName = safeName,
                                    category = CATEGORY_AUDIO,
                                    mimeType = effectiveMime,
                                    byteSize = fileSize,
                                    summaryLabel = "Audio • Transcribed",
                                    textContext = "[Attached Audio ($reason — transcribed via fallback): $safeName ($effectiveMime, $metaPart$sizeLabel)]$notesLine\n\n[Audio Transcript — $safeName]\n$clipped",
                                )
                            )
                        } else {
                            val guidance = if (openRouterFormat == null) {
                                "convert to MP3/WAV/M4A for native audio"
                            } else {
                                "transcription fallback supports up to ${formatByteSize(MAX_TRANSCRIPTION_AUDIO_BYTES.toLong())}"
                            }
                            Result.success(
                                PreparedMediaPayload(
                                    displayName = safeName,
                                    category = CATEGORY_AUDIO,
                                    mimeType = effectiveMime,
                                    byteSize = fileSize,
                                    summaryLabel = "Audio • ${meta.ifEmpty { sizeLabel }}",
                                    textContext = "[Attached Audio: $safeName ($effectiveMime, $metaPart$sizeLabel — $reason; $guidance)]$notesLine",
                                )
                            )
                        }
                    }
                }

                category == CATEGORY_VIDEO -> {
                    val meta = extractMediaMetadata(file)
                    val frames = extractVideoKeyframes(file, safeName)
                    val audioResult = videoAudioExtractor(file, safeName)
                    val metaPart = if (meta.isNotEmpty()) "$meta, " else ""
                    val frameNote = if (frames.isNotEmpty()) {
                        "${frames.size} visual keyframe${if (frames.size == 1) "" else "s"} attached"
                    } else {
                        "could not decode video frames"
                    }

                    val combinedAttachments = frames.toMutableList()
                    var transcriptBlock = ""
                    var hasNativeAudio = false
                    var hasTranscript = false

                    val audioNote = when (audioResult) {
                        is VideoAudioExtractionResult.Extracted -> {
                            val extracted = audioResult.audio
                            val transcript = if (
                                audioTranscriber != null && extracted.bytes.size <= MAX_TRANSCRIPTION_AUDIO_BYTES
                            ) {
                                runCatching {
                                    audioTranscriber(extracted.bytes, extracted.mimeType).getOrNull()?.trim()
                                }.getOrNull()?.takeIf { it.isNotBlank() }
                            } else {
                                null
                            }
                            if (transcript != null) {
                                hasTranscript = true
                                transcriptBlock = "\n\n[Audio Transcript — ${extracted.fileName}]\n${transcript.take(MAX_CHAT_TEXT_CHARS)}"
                            }
                            if (extracted.audioFormat != null && extracted.bytes.size <= MAX_INLINE_AUDIO_BYTES) {
                                hasNativeAudio = true
                                combinedAttachments += LlmAttachment(
                                    type = LlmAttachmentType.AUDIO,
                                    fileName = extracted.fileName,
                                    mimeType = extracted.mimeType,
                                    base64Data = Base64.getEncoder().encodeToString(extracted.bytes),
                                    audioFormat = extracted.audioFormat,
                                )
                            }
                            when {
                                hasNativeAudio && hasTranscript ->
                                    "audio track (${extracted.mimeType}) + transcript attached"
                                hasNativeAudio ->
                                    "audio track (${extracted.mimeType}) attached"
                                hasTranscript && extracted.audioFormat == null ->
                                    "audio track (${extracted.mimeType}) transcribed via fallback"
                                hasTranscript ->
                                    "audio track exceeded ${formatByteSize(MAX_INLINE_AUDIO_BYTES.toLong())} inline limit — transcribed via fallback"
                                extracted.audioFormat == null ->
                                    "audio track codec '${extracted.mimeType}' requires transcription fallback"
                                else ->
                                    "audio track exceeded ${formatByteSize(MAX_INLINE_AUDIO_BYTES.toLong())} inline limit"
                            }
                        }
                        VideoAudioExtractionResult.NoAudioTrack ->
                            "no audio track"
                        is VideoAudioExtractionResult.TooLarge ->
                            "audio track exceeded ${formatByteSize(audioResult.limitBytes.toLong())} extraction limit"
                        is VideoAudioExtractionResult.UnsupportedCodec ->
                            "audio codec '${audioResult.mimeType}' not supported for extraction"
                        is VideoAudioExtractionResult.Failed ->
                            "could not extract audio track"
                    }

                    val summaryParts = buildList {
                        if (frames.isNotEmpty()) add("${frames.size} frames")
                        if (hasNativeAudio) add("Audio")
                        if (hasTranscript) add("Transcript")
                    }
                    val summaryLabel = if (summaryParts.isNotEmpty()) {
                        "Video • ${summaryParts.joinToString(" + ")}"
                    } else {
                        "Video • $sizeLabel"
                    }
                    Result.success(
                        PreparedMediaPayload(
                            displayName = safeName,
                            category = CATEGORY_VIDEO,
                            mimeType = effectiveMime,
                            byteSize = fileSize,
                            summaryLabel = summaryLabel,
                            textContext = "[Attached Video: $safeName ($effectiveMime, $metaPart$sizeLabel — $frameNote; $audioNote)]$notesLine$transcriptBlock",
                            llmAttachments = combinedAttachments,
                        )
                    )
                }

                category == CATEGORY_PDF -> {
                    val extraction = PdfTextExtractor.extractPages(
                        file = file,
                        maxTotalChars = MAX_CHAT_TEXT_CHARS + 16_000,
                    )
                    val rawExtractedText = extraction.formatAsDocumentText(MAX_CHAT_TEXT_CHARS + 16_000)
                    val hasText = extraction.hasReadableText && rawExtractedText.isNotBlank()

                    val renderOutcome = renderPdfPagesForLlm(
                        file = file,
                        baseName = safeName,
                        hasExtractedText = hasText,
                    )
                    val totalPages = maxOf(renderOutcome.totalPages, extraction.totalPages)

                    val attachments = when {
                        renderOutcome.attachments.isNotEmpty() -> renderOutcome.attachments
                        !hasText && fileSize <= MAX_INLINE_FILE_BYTES -> listOf(
                            LlmAttachment(
                                type = LlmAttachmentType.FILE,
                                fileName = safeName,
                                mimeType = "application/pdf",
                                base64Data = Base64.getEncoder().encodeToString(file.readBytes()),
                            )
                        )
                        else -> emptyList()
                    }

                    val pageSummary = if (totalPages > 0) {
                        "$totalPages page${if (totalPages == 1) "" else "s"}"
                    } else {
                        sizeLabel
                    }
                    val visualNote = when {
                        renderOutcome.renderedPageNumbers.isNotEmpty() && totalPages > renderOutcome.renderedPageNumbers.size -> {
                            val pageList = formatPageNumberList(renderOutcome.renderedPageNumbers)
                            val budgetSuffix = if (renderOutcome.stoppedForBudget) " (payload-budgeted)" else ""
                            "pages $pageList of $totalPages rendered as images$budgetSuffix"
                        }
                        renderOutcome.renderedPageNumbers.isNotEmpty() ->
                            "${renderOutcome.renderedPageNumbers.size} page${if (renderOutcome.renderedPageNumbers.size == 1) "" else "s"} rendered as images"
                        attachments.isNotEmpty() ->
                            "raw PDF attached"
                        else ->
                            null
                    }
                    val textNote = if (hasText) {
                        "text extracted from ${extraction.pagesWithText}/${maxOf(totalPages, extraction.pagesWithText)} pages"
                    } else {
                        null
                    }
                    val detailSummary = listOfNotNull(visualNote, textNote).joinToString(" + ")
                        .ifEmpty { "PDF could not be rendered and exceeds ${formatByteSize(MAX_INLINE_FILE_BYTES.toLong())} raw limit" }

                    val header = "[Attached PDF: $safeName ($pageSummary, $sizeLabel — $detailSummary)]$notesLine"
                    val fullContext = if (hasText) {
                        val chatText = formatChatAttachmentText(rawExtractedText, MAX_CHAT_TEXT_CHARS)
                        "$header\n\n$chatText"
                    } else {
                        header
                    }
                    Result.success(
                        PreparedMediaPayload(
                            displayName = safeName,
                            category = CATEGORY_PDF,
                            mimeType = "application/pdf",
                            byteSize = fileSize,
                            summaryLabel = "PDF • $pageSummary",
                            textContext = fullContext,
                            llmAttachments = attachments,
                        )
                    )
                }

                isDocxFile(effectiveMime, safeName) -> {
                    val bytes = readFilePrefixBounded(file, MAX_TEXT_IN_MEMORY_BYTES)
                    val fullDocxText = extractDocxText(bytes, maxChars = MAX_FULL_TEXT_READ_CHARS)
                    val docxText = formatChatAttachmentText(fullDocxText, MAX_CHAT_TEXT_CHARS)
                    val body = if (docxText.isNotEmpty()) {
                        "[Attached Document: $safeName (DOCX, $sizeLabel)]$notesLine\n\n$docxText"
                    } else {
                        "[Attached Document: $safeName (DOCX, $sizeLabel — no readable text found)]$notesLine"
                    }
                    Result.success(
                        PreparedMediaPayload(
                            displayName = safeName,
                            category = CATEGORY_TEXT,
                            mimeType = effectiveMime,
                            byteSize = fileSize,
                            summaryLabel = "DOCX • $sizeLabel",
                            textContext = body,
                        )
                    )
                }

                category == CATEGORY_TEXT || looksLikeUtf8Text(readFilePrefixBounded(file, 4096)) -> {
                    val bytes = readFilePrefixBounded(file, MAX_TEXT_IN_MEMORY_BYTES)
                    val fullText = bytes.toString(Charsets.UTF_8)
                        .replace("\u0000", "")
                        .trim()
                    val text = formatChatAttachmentText(fullText, MAX_CHAT_TEXT_CHARS)
                    Result.success(
                        PreparedMediaPayload(
                            displayName = safeName,
                            category = CATEGORY_TEXT,
                            mimeType = effectiveMime,
                            byteSize = fileSize,
                            summaryLabel = "Text • $sizeLabel",
                            textContext = "[Attached Document: $safeName ($effectiveMime, $sizeLabel)]$notesLine\n\n$text",
                        )
                    )
                }

                else -> {
                    val fileAttachments = if (fileSize <= MAX_INLINE_FILE_BYTES) {
                        listOf(
                            LlmAttachment(
                                type = LlmAttachmentType.FILE,
                                fileName = safeName,
                                mimeType = effectiveMime,
                                base64Data = Base64.getEncoder().encodeToString(file.readBytes()),
                            )
                        )
                    } else {
                        emptyList()
                    }
                    Result.success(
                        PreparedMediaPayload(
                            displayName = safeName,
                            category = CATEGORY_FILE,
                            mimeType = effectiveMime,
                            byteSize = fileSize,
                            summaryLabel = "File • $sizeLabel",
                            textContext = "[Attached File: $safeName ($effectiveMime, $sizeLabel)]$notesLine",
                            llmAttachments = fileAttachments,
                        )
                    )
                }
            }
        } catch (e: IOException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.failure(IOException("Failed to process '$safeName'."))
        }
    }

    private fun resolveDisplayName(uri: Uri, docFile: DocumentFile?): String {
        docFile?.name?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) {
                    cursor.getString(idx)?.trim()?.takeIf { it.isNotEmpty() }
                } else {
                    null
                }
            }
        }.getOrNull()
        return queried ?: "document"
    }

    private fun createEmptyTempMediaFile(safeName: String): File {
        val ext = safeName.substringAfterLast('.', "")
            .replace(Regex("[^A-Za-z0-9]"), "")
            .take(8)
        val suffix = if (ext.isNotEmpty()) ".$ext" else ".tmp"
        return File.createTempFile("mama_media_", suffix, context.cacheDir)
    }

    private fun createTempMediaFile(safeName: String, bytes: ByteArray): File =
        createEmptyTempMediaFile(safeName).apply { writeBytes(bytes) }

    private fun decodeAndCompressImageFile(
        file: File,
        maxDim: Int,
        quality: Int,
        lensLabel: String,
    ): CameraSnapshotResult? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val rawBitmap = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
        val scaled = scaleBitmapIfNeeded(rawBitmap, maxDim)
        if (scaled !== rawBitmap) rawBitmap.recycle()
        return try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            CameraSnapshotResult(
                jpegBytes = out.toByteArray(),
                width = scaled.width,
                height = scaled.height,
                lensLabel = lensLabel,
            )
        } finally {
            scaled.recycle()
        }
    }

    private fun renderPdfPagesForLlm(
        file: File,
        baseName: String,
        hasExtractedText: Boolean,
    ): PdfRenderOutcome {
        val attachments = mutableListOf<LlmAttachment>()
        val renderedPageNumbers = mutableListOf<Int>()
        var totalPages = 0
        var stoppedForBudget = false
        runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    totalPages = renderer.pageCount
                    val plan = planPdfVisualPages(totalPages, hasExtractedText)
                    var totalJpegBytes = 0
                    for (index in plan.pageIndices) {
                        if (index !in 0 until totalPages) continue
                        renderer.openPage(index).use { page ->
                            val rawW = page.width.coerceAtLeast(1)
                            val rawH = page.height.coerceAtLeast(1)
                            val scale = minOf(
                                plan.maxImagePx.toFloat() / maxOf(rawW, rawH).toFloat(),
                                2f,
                            ).coerceAtLeast(0.25f)
                            val targetW = (rawW * scale).toInt().coerceAtLeast(1)
                            val targetH = (rawH * scale).toInt().coerceAtLeast(1)
                            val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                            try {
                                Canvas(bitmap).drawColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val out = ByteArrayOutputStream()
                                bitmap.compress(Bitmap.CompressFormat.JPEG, plan.jpegQuality, out)
                                val jpegBytes = out.toByteArray()
                                if (attachments.isNotEmpty() && totalJpegBytes + jpegBytes.size > plan.maxTotalImageBytes) {
                                    stoppedForBudget = true
                                    return@use
                                }
                                totalJpegBytes += jpegBytes.size
                                renderedPageNumbers += (index + 1)
                                attachments += LlmAttachment(
                                    type = LlmAttachmentType.IMAGE,
                                    fileName = "${baseName}_page_${index + 1}.jpg",
                                    mimeType = "image/jpeg",
                                    base64Data = Base64.getEncoder().encodeToString(jpegBytes),
                                )
                            } finally {
                                bitmap.recycle()
                            }
                        }
                        if (stoppedForBudget) break
                    }
                }
            }
        }
        return PdfRenderOutcome(
            totalPages = totalPages,
            renderedPageNumbers = renderedPageNumbers,
            attachments = attachments,
            stoppedForBudget = stoppedForBudget,
        )
    }

    private fun queryPdfPageCount(file: File): Int {
        return runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer -> renderer.pageCount }
            }
        }.getOrElse {
            PdfTextExtractor.extractPageCount(file)
        }
    }

    private fun extractVideoKeyframes(file: File, baseName: String): List<LlmAttachment> {
        val retriever = MediaMetadataRetriever()
        val frames = mutableListOf<LlmAttachment>()
        return try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L
            val timestampsUs = if (durationMs > 1_000L) {
                List(MAX_VIDEO_KEYFRAMES) { idx ->
                    val fraction = (idx + 0.5) / MAX_VIDEO_KEYFRAMES.toDouble()
                    (durationMs * 1000.0 * fraction).toLong()
                }
            } else {
                listOf(0L)
            }
            timestampsUs.forEachIndexed { idx, timeUs ->
                val raw = runCatching {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull() ?: return@forEachIndexed
                val scaled = scaleBitmapIfNeeded(raw, MAX_VIDEO_FRAME_PX)
                if (scaled !== raw) raw.recycle()
                try {
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
                    frames += LlmAttachment(
                        type = LlmAttachmentType.IMAGE,
                        fileName = "${baseName}_frame_${idx + 1}.jpg",
                        mimeType = "image/jpeg",
                        base64Data = Base64.getEncoder().encodeToString(out.toByteArray()),
                    )
                } finally {
                    scaled.recycle()
                }
            }
            frames
        } catch (_: Exception) {
            frames
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun extractPreviewSummary(
        category: String,
        mimeType: String,
        fileName: String,
        storedFile: File,
    ): String {
        val sizeLabel = formatByteSize(storedFile.length())
        if (isDocxFile(mimeType, fileName)) {
            val bytes = readFilePrefixBounded(storedFile, MAX_TEXT_IN_MEMORY_BYTES)
            val docxText = extractDocxText(bytes)
            if (docxText.isNotEmpty()) return docxText
        }
        return when (category) {
            CATEGORY_TEXT -> {
                val bytes = readFilePrefixBounded(storedFile, MAX_TEXT_IN_MEMORY_BYTES)
                bytes.toString(Charsets.UTF_8)
                    .replace("\u0000", "")
                    .trim()
                    .take(MAX_EXTRACTED_TEXT_CHARS)
            }
            CATEGORY_IMAGE -> {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(storedFile.absolutePath, opts)
                val dims = if (opts.outWidth > 0 && opts.outHeight > 0) {
                    "${opts.outWidth}×${opts.outHeight} px, "
                } else {
                    ""
                }
                "Image ($mimeType, $dims$sizeLabel)"
            }
            CATEGORY_PDF -> {
                val extraction = PdfTextExtractor.extractPages(
                    file = storedFile,
                    maxTotalChars = MAX_EXTRACTED_TEXT_CHARS,
                )
                val pages = extraction.totalPages.takeIf { it > 0 } ?: queryPdfPageCount(storedFile)
                val pageInfo = if (pages > 0) "$pages page${if (pages == 1) "" else "s"}, " else ""
                val extractedText = extraction.formatAsDocumentText(MAX_EXTRACTED_TEXT_CHARS)
                if (extractedText.isNotBlank()) {
                    "PDF document ($pageInfo$sizeLabel)\n\n$extractedText".take(MAX_EXTRACTED_TEXT_CHARS)
                } else {
                    "PDF document ($pageInfo$sizeLabel)"
                }
            }
            CATEGORY_AUDIO, CATEGORY_VIDEO -> {
                val meta = extractMediaMetadata(storedFile)
                val kind = if (category == CATEGORY_AUDIO) "Audio" else "Video"
                val extra = if (meta.isNotEmpty()) "$meta, " else ""
                "$kind ($mimeType, $extra$sizeLabel)"
            }
            else -> {
                val probe = readFilePrefixBounded(storedFile, 4096)
                if (looksLikeUtf8Text(probe)) {
                    val bytes = readFilePrefixBounded(storedFile, MAX_TEXT_IN_MEMORY_BYTES)
                    bytes.toString(Charsets.UTF_8)
                        .replace("\u0000", "")
                        .trim()
                        .take(MAX_EXTRACTED_TEXT_CHARS)
                } else {
                    "File ($mimeType, $sizeLabel)"
                }
            }
        }
    }

    private fun extractMediaMetadata(file: File): String {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            buildList {
                durationMs?.takeIf { it > 0 }?.let { add(formatDuration(it)) }
                title?.let { add(it.take(60)) }
            }.joinToString(" • ")
        } catch (_: Exception) {
            ""
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun resolveSafeFile(storageFileName: String): File {
        val clean = storageFileName.trim()
        require(SAFE_STORAGE_NAME_REGEX.matches(clean)) { "Unsafe document storage name." }
        return File(documentsDir, clean)
    }

    companion object {
        const val DOCUMENTS_DIR_NAME = "documents"
        const val MAX_DOCUMENT_BYTES = 100 * 1024 * 1024 // 100 MiB per file in local Vault
        const val MAX_MEDIA_INPUT_BYTES = 100 * 1024 * 1024 // 100 MiB for direct chat/Discord processing
        const val MAX_INLINE_BACKUP_DOCUMENT_BYTES = 5 * 1024 * 1024 // 5 MiB max per file Base64-embedded in 10 MiB JSON part
        const val MAX_INLINE_AUDIO_BYTES = 12 * 1024 * 1024 // 12 MiB max inline base64 audio
        const val MAX_TRANSCRIPTION_AUDIO_BYTES = 18 * 1024 * 1024 // 18 MiB max audio for transcription fallback
        const val MAX_INLINE_FILE_BYTES = 8 * 1024 * 1024 // 8 MiB max raw inline file fallback
        const val MAX_TEXT_IN_MEMORY_BYTES = 20 * 1024 * 1024 // 20 MiB bounded read for plain text / DOCX
        const val MAX_EXTRACTED_TEXT_CHARS = 128_000
        const val MAX_CHAT_TEXT_CHARS = 120_000
        const val DEFAULT_DOCUMENT_READ_CHARS = 120_000
        const val MAX_DOCUMENT_READ_CHARS = 200_000
        const val MAX_FULL_TEXT_READ_CHARS = 1_000_000
        private const val CHUNK_SIZE = 16 * 1024
        private const val MAX_CHAT_IMAGE_PX = 1024
        private const val MAX_VIDEO_FRAME_PX = 768
        const val MAX_PDF_RENDER_PAGES = 24
        const val MAX_PDF_TEXT_VISUAL_PAGES = 16
        const val MAX_PDF_TOTAL_IMAGE_BYTES = 4_500_000 // ~4.5 MB raw JPEGs (~6 MB base64) per PDF turn
        private const val MAX_VIDEO_KEYFRAMES = 4
        private const val MAX_DOCX_XML_BYTES = 16 * 1024 * 1024
        const val OVERSIZE_MESSAGE = "Document exceeds the 100 MB limit per file."
        const val MEDIA_OVERSIZE_MESSAGE = "Attachment exceeds the 100 MB processing limit."

        const val CATEGORY_TEXT = "TEXT"
        const val CATEGORY_PDF = "PDF"
        const val CATEGORY_IMAGE = "IMAGE"
        const val CATEGORY_AUDIO = "AUDIO"
        const val CATEGORY_VIDEO = "VIDEO"
        const val CATEGORY_FILE = "FILE"

        private const val DOCX_MIME =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        private val SAFE_STORAGE_NAME_REGEX = Regex("^[A-Za-z0-9._-]{1,96}$")

        fun planPdfVisualPages(
            totalPages: Int,
            hasExtractedText: Boolean,
        ): PdfVisualRenderPlan {
            if (totalPages <= 0) {
                return PdfVisualRenderPlan(emptyList(), MAX_CHAT_IMAGE_PX, 80, MAX_PDF_TOTAL_IMAGE_BYTES)
            }
            return when {
                totalPages <= 6 -> PdfVisualRenderPlan(
                    pageIndices = (0 until totalPages).toList(),
                    maxImagePx = 1024,
                    jpegQuality = 82,
                    maxTotalImageBytes = MAX_PDF_TOTAL_IMAGE_BYTES,
                )
                totalPages <= 12 -> PdfVisualRenderPlan(
                    pageIndices = (0 until totalPages).toList(),
                    maxImagePx = 896,
                    jpegQuality = 78,
                    maxTotalImageBytes = MAX_PDF_TOTAL_IMAGE_BYTES,
                )
                totalPages <= MAX_PDF_RENDER_PAGES -> PdfVisualRenderPlan(
                    pageIndices = (0 until totalPages).toList(),
                    maxImagePx = 768,
                    jpegQuality = 72,
                    maxTotalImageBytes = MAX_PDF_TOTAL_IMAGE_BYTES,
                )
                hasExtractedText -> {
                    val targetCount = MAX_PDF_TEXT_VISUAL_PAGES
                    val interiorSlots = (targetCount - 3).coerceAtLeast(1)
                    val indices = linkedSetOf(0, 1, totalPages - 1)
                    val spanStart = 2.0
                    val spanEnd = (totalPages - 2).toDouble().coerceAtLeast(spanStart)
                    for (slot in 1..interiorSlots) {
                        val frac = slot.toDouble() / (interiorSlots + 1).toDouble()
                        val idx = kotlin.math.round(spanStart + frac * (spanEnd - spanStart)).toInt()
                            .coerceIn(0, totalPages - 1)
                        indices += idx
                    }
                    PdfVisualRenderPlan(
                        pageIndices = indices.sorted(),
                        maxImagePx = 768,
                        jpegQuality = 70,
                        maxTotalImageBytes = MAX_PDF_TOTAL_IMAGE_BYTES,
                    )
                }
                else -> PdfVisualRenderPlan(
                    pageIndices = (0 until minOf(totalPages, MAX_PDF_RENDER_PAGES)).toList(),
                    maxImagePx = 768,
                    jpegQuality = 68,
                    maxTotalImageBytes = MAX_PDF_TOTAL_IMAGE_BYTES,
                )
            }
        }

        fun formatPageNumberList(pages: List<Int>): String {
            if (pages.isEmpty()) return ""
            val sorted = pages.distinct().sorted()
            val ranges = mutableListOf<String>()
            var start = sorted.first()
            var prev = start
            for (i in 1 until sorted.size) {
                val cur = sorted[i]
                if (cur == prev + 1) {
                    prev = cur
                } else {
                    ranges += if (start == prev) "$start" else "$start–$prev"
                    start = cur
                    prev = cur
                }
            }
            ranges += if (start == prev) "$start" else "$start–$prev"
            return ranges.joinToString(", ")
        }

        fun safeStorageFileName(id: String): String {
            val cleaned = id.replace(Regex("[^A-Za-z0-9_-]"), "_").take(64).ifEmpty { "doc" }
            return "$cleaned.bin"
        }

        fun sanitizeDisplayName(raw: String): String =
            raw.trim()
                .replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), "_")
                .trim('.', ' ')
                .take(120)
                .ifEmpty { "document" }

        fun isDocxFile(mimeType: String, fileName: String): Boolean {
            val mime = mimeType.trim().lowercase(Locale.US)
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
            return mime == DOCX_MIME || ext == "docx"
        }

        fun classifyCategory(mimeType: String, fileName: String): String {
            val mime = mimeType.trim().lowercase(Locale.US)
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
            return when {
                mime == "application/pdf" || ext == "pdf" -> CATEGORY_PDF
                mime.startsWith("image/") ||
                    ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "avif") -> CATEGORY_IMAGE
                mime.startsWith("audio/") ||
                    ext in setOf("mp3", "wav", "m4a", "ogg", "opus", "flac", "aac", "amr", "3ga", "weba", "wma") -> CATEGORY_AUDIO
                mime.startsWith("video/") ||
                    ext in setOf("mp4", "webm", "mkv", "mov", "3gp", "m4v", "avi") -> CATEGORY_VIDEO
                isDocxFile(mime, fileName) -> CATEGORY_TEXT
                mime.startsWith("text/") ||
                    mime in setOf("application/json", "application/xml", "application/javascript") ||
                    ext in setOf(
                        "txt", "md", "markdown", "json", "csv", "tsv", "xml", "yaml", "yml",
                        "kt", "java", "py", "js", "ts", "tsx", "jsx", "html", "htm", "css",
                        "log", "ini", "toml", "sh", "sql", "c", "cpp", "h", "rs", "go", "rb",
                        "php", "srt", "vtt", "properties", "gradle", "cfg", "conf"
                    ) -> CATEGORY_TEXT
                else -> CATEGORY_FILE
            }
        }

        fun inferMimeFromFileName(fileName: String): String {
            return when (fileName.substringAfterLast('.', "").lowercase(Locale.US)) {
                "txt", "log", "cfg", "conf", "ini", "properties" -> "text/plain"
                "md", "markdown" -> "text/markdown"
                "json" -> "application/json"
                "csv" -> "text/csv"
                "xml" -> "application/xml"
                "html", "htm" -> "text/html"
                "pdf" -> "application/pdf"
                "docx" -> DOCX_MIME
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "bmp" -> "image/bmp"
                "heic" -> "image/heic"
                "heif" -> "image/heif"
                "mp3" -> "audio/mpeg"
                "wav" -> "audio/wav"
                "m4a" -> "audio/mp4"
                "ogg", "opus" -> "audio/ogg"
                "flac" -> "audio/flac"
                "aac" -> "audio/aac"
                "weba" -> "audio/webm"
                "amr" -> "audio/amr"
                "3ga" -> "audio/3gpp"
                "wma" -> "audio/x-ms-wma"
                "mp4", "m4v" -> "video/mp4"
                "webm" -> "video/webm"
                "mov" -> "video/quicktime"
                "mkv" -> "video/x-matroska"
                else -> "application/octet-stream"
            }
        }

        /**
         * Returns the OpenRouter `input_audio.format` token when the audio container is natively
         * supported, or `null` for legacy formats (`amr`, `3ga`, `wma`) that must NOT be mislabeled as `mp3`.
         */
        fun inferOpenRouterAudioFormat(mimeType: String, fileName: String): String? {
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
            if (ext in setOf("amr", "3ga", "wma")) return null
            if (ext in setOf("mp3", "wav", "ogg", "m4a", "flac", "aac", "webm", "opus")) {
                return if (ext == "opus") "ogg" else ext
            }
            val mime = mimeType.trim().lowercase(Locale.US)
            return when {
                "amr" in mime || "3gpp" in mime || "x-ms-wma" in mime || "wma" in mime -> null
                "wav" in mime -> "wav"
                "ogg" in mime || "opus" in mime -> "ogg"
                "mp4" in mime || "m4a" in mime -> "m4a"
                "flac" in mime -> "flac"
                "aac" in mime -> "aac"
                "webm" in mime -> "webm"
                "mpeg" in mime || "mp3" in mime -> "mp3"
                else -> null
            }
        }

        fun inferAudioFormat(mimeType: String, fileName: String): String =
            inferOpenRouterAudioFormat(mimeType, fileName) ?: "mp3"

        fun extractDocxText(
            bytes: ByteArray,
            maxChars: Int = MAX_EXTRACTED_TEXT_CHARS,
        ): String {
            return runCatching {
                ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (entry.name.equals("word/document.xml", ignoreCase = true)) {
                            val xmlBytes = readBytesBounded(zis, MAX_DOCX_XML_BYTES)
                            val xml = xmlBytes.toString(Charsets.UTF_8)
                            val cleaned = xml
                                .replace(Regex("</w:p>"), "\n")
                                .replace(Regex("<w:tab[^>]*/>"), "\t")
                                .replace(Regex("<w:br[^>]*/>"), "\n")
                                .replace(Regex("<[^>]+>"), "")
                                .replace("&amp;", "&")
                                .replace("&lt;", "<")
                                .replace("&gt;", ">")
                                .replace("&quot;", "\"")
                                .replace("&apos;", "'")
                                .replace(Regex("[ \\t]+\\n"), "\n")
                                .replace(Regex("\\n{3,}"), "\n\n")
                                .trim()
                            return@runCatching if (maxChars < cleaned.length) {
                                cleaned.take(maxChars)
                            } else {
                                cleaned
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                    ""
                }
            }.getOrDefault("")
        }

        fun formatChatAttachmentText(
            fullText: String,
            maxChars: Int = MAX_CHAT_TEXT_CHARS,
        ): String {
            if (fullText.length <= maxChars) return fullText
            return buildString {
                append(fullText.take(maxChars))
                append("\n\n[Truncated at $maxChars of ${fullText.length} characters. Save to Vault and use document_read with offset=$maxChars (or start_page/end_page for PDFs) to read the remainder.]")
            }
        }

        fun sliceDocumentText(
            fullText: String,
            offset: Int = 0,
            maxChars: Int = DEFAULT_DOCUMENT_READ_CHARS,
        ): String {
            if (fullText.isEmpty()) return ""
            val safeOffset = offset.coerceIn(0, fullText.length)
            val safeMax = maxChars.coerceIn(1_000, MAX_DOCUMENT_READ_CHARS)
            if (safeOffset >= fullText.length) {
                return "[Offset $safeOffset is at or beyond the end of this document (${fullText.length} characters total).]"
            }
            val end = minOf(fullText.length, safeOffset + safeMax)
            val chunk = fullText.substring(safeOffset, end)
            return if (end < fullText.length) {
                "$chunk\n\n[Showing characters $safeOffset–$end of ${fullText.length}. Call document_read again with offset=$end to continue reading.]"
            } else if (safeOffset > 0) {
                "$chunk\n\n[End of document ($safeOffset–$end of ${fullText.length} characters).]"
            } else {
                chunk
            }
        }

        fun looksLikeUtf8Text(bytes: ByteArray): Boolean {
            if (bytes.isEmpty()) return false
            val sampleLen = minOf(bytes.size, 2048)
            var controlBytes = 0
            for (i in 0 until sampleLen) {
                val b = bytes[i].toInt() and 0xFF
                if (b == 0) return false
                if (b < 0x09 || (b in 0x0E..0x1F)) {
                    controlBytes++
                }
            }
            return controlBytes * 20 < sampleLen
        }

        fun readFilePrefixBounded(file: File, maxBytes: Int): ByteArray {
            if (!file.exists() || !file.isFile || maxBytes <= 0) return ByteArray(0)
            val toRead = minOf(file.length(), maxBytes.toLong()).toInt()
            if (toRead <= 0) return ByteArray(0)
            val out = ByteArray(toRead)
            file.inputStream().use { input ->
                var offset = 0
                while (offset < toRead) {
                    val n = input.read(out, offset, toRead - offset)
                    if (n <= 0) break
                    offset += n
                }
                return if (offset == toRead) out else out.copyOf(offset)
            }
        }

        fun copyStreamBounded(
            stream: InputStream,
            targetFile: File,
            maxBytes: Long = MAX_DOCUMENT_BYTES.toLong(),
            oversizeMessage: String = OVERSIZE_MESSAGE,
        ): Long {
            val buf = ByteArray(CHUNK_SIZE)
            var total = 0L
            try {
                FileOutputStream(targetFile).use { out ->
                    while (true) {
                        val remainingPlusOne = (maxBytes - total) + 1L
                        val toRead = minOf(buf.size.toLong(), remainingPlusOne).toInt()
                        val read = stream.read(buf, 0, toRead)
                        if (read == -1) break
                        total += read
                        if (total > maxBytes) {
                            throw IOException(oversizeMessage)
                        }
                        out.write(buf, 0, read)
                    }
                    out.flush()
                }
                return total
            } catch (e: Throwable) {
                runCatching { targetFile.delete() }
                throw e
            }
        }

        fun readBytesBounded(
            stream: InputStream,
            maxBytes: Int = MAX_DOCUMENT_BYTES,
            oversizeMessage: String = OVERSIZE_MESSAGE,
        ): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(CHUNK_SIZE)
            var total = 0L
            while (true) {
                val remainingPlusOne = (maxBytes.toLong() - total) + 1L
                val toRead = minOf(buf.size.toLong(), remainingPlusOne).toInt()
                val read = stream.read(buf, 0, toRead)
                if (read == -1) break
                total += read
                if (total > maxBytes.toLong()) {
                    throw IOException(oversizeMessage)
                }
                out.write(buf, 0, read)
            }
            return out.toByteArray()
        }

        fun formatByteSize(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            return String.format(Locale.US, "%.2f MB", kb / 1024.0)
        }

        fun formatDuration(durationMs: Long): String {
            val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
            val mins = totalSec / 60L
            val secs = totalSec % 60L
            return String.format(Locale.US, "%02d:%02d", mins, secs)
        }

        private fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
            var inSample = 1
            while (width / (inSample * 2) >= maxDim || height / (inSample * 2) >= maxDim) {
                inSample *= 2
            }
            return inSample
        }

        private fun scaleBitmapIfNeeded(src: Bitmap, maxDim: Int): Bitmap {
            val longest = maxOf(src.width, src.height)
            if (longest <= maxDim) return src
            val ratio = maxDim.toFloat() / longest.toFloat()
            val targetW = (src.width * ratio).toInt().coerceAtLeast(1)
            val targetH = (src.height * ratio).toInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(src, targetW, targetH, true)
        }
    }
}
