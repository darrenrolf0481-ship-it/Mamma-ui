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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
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

/**
 * Manages persistent, SAF-uploaded documents (text, Markdown, PDF, images, audio, video, general files)
 * in app-private storage (`filesDir/documents/`).
 *
 * Clean split invariants:
 * - Zero storage permissions required (uses Android SAF `ACTION_OPEN_DOCUMENT` only).
 * - Enforces a hard streaming cap ([MAX_DOCUMENT_BYTES] = 5 MiB) so uploads never OOM and
 *   always fit comfortably inside SAF JSON backup parts.
 * - Never affects Camera (remains RAM-only) or Location (remains transient).
 */
class DocumentStorageManager(private val context: Context) {

    private val documentsDir: File
        get() = File(context.filesDir, DOCUMENTS_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }

    suspend fun importFromSafUri(
        uri: Uri,
        notes: String = "",
        tags: String = "",
    ): Result<DocumentEntity> = withContext(Dispatchers.IO) {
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

            val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                readBytesBounded(stream, MAX_DOCUMENT_BYTES)
            } ?: return@withContext Result.failure(IOException("Could not open selected document."))

            if (bytes.isEmpty()) {
                return@withContext Result.failure(IOException("Selected document is empty."))
            }

            val id = UUID.randomUUID().toString()
            val storageFileName = safeStorageFileName(id)
            val targetFile = resolveSafeFile(storageFileName)
            targetFile.writeBytes(bytes)

            val category = classifyCategory(detectedMime, safeDisplayName)
            val extracted = extractPreviewSummary(
                category = category,
                mimeType = detectedMime,
                fileName = safeDisplayName,
                bytes = bytes,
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
                    byteSize = bytes.size.toLong(),
                    notes = notes.trim(),
                    tags = normalizedTags,
                    extractedText = extracted,
                    storageFileName = storageFileName,
                    createdAt = now,
                    updatedAt = now,
                )
            )
        } catch (e: IOException) {
            Result.failure(e)
        } catch (_: Exception) {
            Result.failure(IOException("Could not import selected document."))
        }
    }

    suspend fun readBytes(storageFileName: String): ByteArray? = withContext(Dispatchers.IO) {
        val file = runCatching { resolveSafeFile(storageFileName) }.getOrNull() ?: return@withContext null
        if (!file.exists() || !file.isFile) return@withContext null
        if (file.length() > MAX_DOCUMENT_BYTES) return@withContext null
        runCatching { file.readBytes() }.getOrNull()
    }

    suspend fun writeBytes(storageFileName: String, bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        if (bytes.size > MAX_DOCUMENT_BYTES) return@withContext false
        runCatching {
            val file = resolveSafeFile(storageFileName)
            // Write to a temp sibling first and rename into place, so a failed/interrupted
            // write never truncates a previously good file (e.g. during restore).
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
     * Reads the complete UTF-8 or DOCX text content directly from the persisted file on disk
     * without the Room `extractedText` column cap, falling back to `document.extractedText`
     * for binary/PDF/media files or if the backing file is unavailable.
     */
    suspend fun readFullTextContent(document: DocumentEntity): String = withContext(Dispatchers.IO) {
        val bytes = readBytes(document.storageFileName) ?: return@withContext document.extractedText
        val effectiveMime = document.mimeType.trim()
            .takeIf { it.isNotEmpty() && it != "*/*" && it != "application/octet-stream" }
            ?: inferMimeFromFileName(document.fileName)
        when {
            isDocxFile(effectiveMime, document.fileName) -> {
                extractDocxText(bytes, maxChars = Int.MAX_VALUE).ifEmpty { document.extractedText }
            }
            document.category == CATEGORY_TEXT || looksLikeUtf8Text(bytes) -> {
                bytes.toString(Charsets.UTF_8)
                    .replace("\u0000", "")
                    .trim()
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
            val file = runCatching { resolveSafeFile(document.storageFileName) }.getOrNull()
            if (file == null || !file.exists()) {
                return@withContext Result.failure(IOException("Image file is missing from local storage."))
            }
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    return@withContext Result.failure(IOException("Unsupported image format."))
                }
                val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, MAX_CHAT_IMAGE_PX)
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                val rawBitmap = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
                    ?: return@withContext Result.failure(IOException("Could not decode image."))
                val scaled = scaleBitmapIfNeeded(rawBitmap, MAX_CHAT_IMAGE_PX)
                if (scaled !== rawBitmap) rawBitmap.recycle()

                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
                val w = scaled.width
                val h = scaled.height
                scaled.recycle()
                Result.success(
                    CameraSnapshotResult(
                        jpegBytes = out.toByteArray(),
                        width = w,
                        height = h,
                        lensLabel = document.fileName,
                    )
                )
            } catch (_: Exception) {
                Result.failure(IOException("Failed to prepare image attachment."))
            }
        }

    suspend fun prepareFromSafUri(uri: Uri): Result<PreparedMediaPayload> = withContext(Dispatchers.IO) {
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

            val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                readBytesBounded(stream, MAX_MEDIA_INPUT_BYTES, MEDIA_OVERSIZE_MESSAGE)
            } ?: return@withContext Result.failure(IOException("Could not open selected file."))

            if (bytes.isEmpty()) {
                return@withContext Result.failure(IOException("Selected file is empty."))
            }
            prepareForLlm(bytes = bytes, fileName = safeDisplayName, mimeType = detectedMime)
        } catch (e: IOException) {
            Result.failure(e)
        } catch (_: Exception) {
            Result.failure(IOException("Could not prepare selected file for chat."))
        }
    }

    suspend fun prepareDocumentForLlm(document: DocumentEntity): Result<PreparedMediaPayload> =
        withContext(Dispatchers.IO) {
            val bytes = readBytes(document.storageFileName)
                ?: return@withContext Result.failure(IOException("Document file is missing from local storage."))
            prepareForLlm(
                bytes = bytes,
                fileName = document.fileName,
                mimeType = document.mimeType,
                notes = document.notes,
            )
        }

    suspend fun prepareForLlm(
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        notes: String = "",
    ): Result<PreparedMediaPayload> = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) {
            return@withContext Result.failure(IOException("Attachment is empty."))
        }
        val safeName = sanitizeDisplayName(fileName)
        val effectiveMime = mimeType.trim()
            .takeIf { it.isNotEmpty() && it != "*/*" && it != "application/octet-stream" }
            ?: inferMimeFromFileName(safeName)
        val category = classifyCategory(effectiveMime, safeName)
        val sizeLabel = formatByteSize(bytes.size.toLong())
        val notesLine = notes.trim().takeIf { it.isNotEmpty() }?.let { "\nNotes: $it" }.orEmpty()

        try {
            when {
                category == CATEGORY_IMAGE -> {
                    val encoded = decodeAndCompressImageBytes(bytes, MAX_CHAT_IMAGE_PX, 85)
                        ?: return@withContext Result.failure(IOException("Could not decode image '$safeName'."))
                    Result.success(
                        PreparedMediaPayload(
                            displayName = safeName,
                            category = CATEGORY_IMAGE,
                            mimeType = "image/jpeg",
                            byteSize = bytes.size.toLong(),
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
                    val tempFile = createTempMediaFile(safeName, bytes)
                    val meta = try {
                        extractMediaMetadata(tempFile)
                    } finally {
                        tempFile.delete()
                    }
                    val format = inferAudioFormat(effectiveMime, safeName)
                    val metaPart = if (meta.isNotEmpty()) "$meta, " else ""
                    if (bytes.size > MAX_INLINE_AUDIO_BYTES) {
                        Result.success(
                            PreparedMediaPayload(
                                displayName = safeName,
                                category = CATEGORY_AUDIO,
                                mimeType = effectiveMime,
                                byteSize = bytes.size.toLong(),
                                summaryLabel = "Audio • ${meta.ifEmpty { sizeLabel }}",
                                textContext = "[Attached Audio: $safeName ($effectiveMime, $metaPart$sizeLabel — exceeds 8 MB inline audio limit)]$notesLine",
                            )
                        )
                    } else {
                        val b64 = Base64.getEncoder().encodeToString(bytes)
                        Result.success(
                            PreparedMediaPayload(
                                displayName = safeName,
                                category = CATEGORY_AUDIO,
                                mimeType = effectiveMime,
                                byteSize = bytes.size.toLong(),
                                summaryLabel = if (meta.isNotEmpty()) "Audio • $meta" else "Audio • $sizeLabel",
                                textContext = "[Attached Audio: $safeName ($effectiveMime, $metaPart$sizeLabel)]$notesLine",
                                llmAttachments = listOf(
                                    LlmAttachment(
                                        type = LlmAttachmentType.AUDIO,
                                        fileName = safeName,
                                        mimeType = effectiveMime,
                                        base64Data = b64,
                                        audioFormat = format,
                                    )
                                ),
                            )
                        )
                    }
                }

                category == CATEGORY_VIDEO -> {
                    val tempFile = createTempMediaFile(safeName, bytes)
                    val (meta, frames) = try {
                        extractMediaMetadata(tempFile) to extractVideoKeyframes(tempFile, safeName)
                    } finally {
                        tempFile.delete()
                    }
                    val metaPart = if (meta.isNotEmpty()) "$meta, " else ""
                    val frameNote = if (frames.isNotEmpty()) {
                        "${frames.size} visual keyframe${if (frames.size == 1) "" else "s"} attached"
                    } else {
                        "could not decode video frames"
                    }
                    Result.success(
                        PreparedMediaPayload(
                            displayName = safeName,
                            category = CATEGORY_VIDEO,
                            mimeType = effectiveMime,
                            byteSize = bytes.size.toLong(),
                            summaryLabel = if (frames.isNotEmpty()) "Video • ${frames.size} frames" else "Video • $sizeLabel",
                            textContext = "[Attached Video: $safeName ($effectiveMime, $metaPart$sizeLabel — $frameNote)]$notesLine",
                            llmAttachments = frames,
                        )
                    )
                }

                category == CATEGORY_PDF -> {
                    val tempFile = createTempMediaFile(safeName, bytes)
                    val (totalPages, renderedPages) = try {
                        renderPdfPagesForLlm(tempFile, safeName)
                    } finally {
                        tempFile.delete()
                    }
                    val attachments = if (renderedPages.isNotEmpty()) {
                        renderedPages
                    } else if (bytes.size <= MAX_INLINE_FILE_BYTES) {
                        listOf(
                            LlmAttachment(
                                type = LlmAttachmentType.FILE,
                                fileName = safeName,
                                mimeType = "application/pdf",
                                base64Data = Base64.getEncoder().encodeToString(bytes),
                            )
                        )
                    } else {
                        emptyList()
                    }
                    val pageSummary = if (totalPages > 0) {
                        "$totalPages page${if (totalPages == 1) "" else "s"}"
                    } else {
                        sizeLabel
                    }
                    val renderedNote = when {
                        renderedPages.isNotEmpty() && totalPages > renderedPages.size ->
                            "first ${renderedPages.size} of $totalPages pages rendered as images"
                        renderedPages.isNotEmpty() ->
                            "${renderedPages.size} page${if (renderedPages.size == 1) "" else "s"} rendered as images"
                        attachments.isNotEmpty() ->
                            "raw PDF attached"
                        else ->
                            "PDF could not be rendered and exceeds 4 MB raw limit"
                    }
                    Result.success(
                        PreparedMediaPayload(
                            displayName = safeName,
                            category = CATEGORY_PDF,
                            mimeType = "application/pdf",
                            byteSize = bytes.size.toLong(),
                            summaryLabel = "PDF • $pageSummary",
                            textContext = "[Attached PDF: $safeName ($pageSummary, $sizeLabel — $renderedNote)]$notesLine",
                            llmAttachments = attachments,
                        )
                    )
                }

                isDocxFile(effectiveMime, safeName) -> {
                    val fullDocxText = extractDocxText(bytes, maxChars = Int.MAX_VALUE)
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
                            byteSize = bytes.size.toLong(),
                            summaryLabel = "DOCX • $sizeLabel",
                            textContext = body,
                        )
                    )
                }

                category == CATEGORY_TEXT || looksLikeUtf8Text(bytes) -> {
                    val fullText = bytes.toString(Charsets.UTF_8)
                        .replace("\u0000", "")
                        .trim()
                    val text = formatChatAttachmentText(fullText, MAX_CHAT_TEXT_CHARS)
                    Result.success(
                        PreparedMediaPayload(
                            displayName = safeName,
                            category = CATEGORY_TEXT,
                            mimeType = effectiveMime,
                            byteSize = bytes.size.toLong(),
                            summaryLabel = "Text • $sizeLabel",
                            textContext = "[Attached Document: $safeName ($effectiveMime, $sizeLabel)]$notesLine\n\n$text",
                        )
                    )
                }

                else -> {
                    val fileAttachments = if (bytes.size <= MAX_INLINE_FILE_BYTES) {
                        listOf(
                            LlmAttachment(
                                type = LlmAttachmentType.FILE,
                                fileName = safeName,
                                mimeType = effectiveMime,
                                base64Data = Base64.getEncoder().encodeToString(bytes),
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
                            byteSize = bytes.size.toLong(),
                            summaryLabel = "File • $sizeLabel",
                            textContext = "[Attached File: $safeName ($effectiveMime, $sizeLabel)]$notesLine",
                            llmAttachments = fileAttachments,
                        )
                    )
                }
            }
        } catch (e: IOException) {
            Result.failure(e)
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

    private fun createTempMediaFile(safeName: String, bytes: ByteArray): File {
        val ext = safeName.substringAfterLast('.', "")
            .replace(Regex("[^A-Za-z0-9]"), "")
            .take(8)
        val suffix = if (ext.isNotEmpty()) ".$ext" else ".tmp"
        return File.createTempFile("mama_media_", suffix, context.cacheDir).apply {
            writeBytes(bytes)
        }
    }

    private fun decodeAndCompressImageBytes(
        bytes: ByteArray,
        maxDim: Int,
        quality: Int,
    ): CameraSnapshotResult? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val rawBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
        val scaled = scaleBitmapIfNeeded(rawBitmap, maxDim)
        if (scaled !== rawBitmap) rawBitmap.recycle()
        return try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            CameraSnapshotResult(
                jpegBytes = out.toByteArray(),
                width = scaled.width,
                height = scaled.height,
                lensLabel = "Image",
            )
        } finally {
            scaled.recycle()
        }
    }

    private fun renderPdfPagesForLlm(file: File, baseName: String): Pair<Int, List<LlmAttachment>> {
        val attachments = mutableListOf<LlmAttachment>()
        var totalPages = 0
        runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    totalPages = renderer.pageCount
                    val pagesToRender = minOf(totalPages, MAX_PDF_RENDER_PAGES)
                    for (index in 0 until pagesToRender) {
                        renderer.openPage(index).use { page ->
                            val rawW = page.width.coerceAtLeast(1)
                            val rawH = page.height.coerceAtLeast(1)
                            val scale = minOf(
                                MAX_CHAT_IMAGE_PX.toFloat() / maxOf(rawW, rawH).toFloat(),
                                2f,
                            ).coerceAtLeast(0.25f)
                            val targetW = (rawW * scale).toInt().coerceAtLeast(1)
                            val targetH = (rawH * scale).toInt().coerceAtLeast(1)
                            val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                            try {
                                Canvas(bitmap).drawColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val out = ByteArrayOutputStream()
                                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
                                attachments += LlmAttachment(
                                    type = LlmAttachmentType.IMAGE,
                                    fileName = "${baseName}_page_${index + 1}.jpg",
                                    mimeType = "image/jpeg",
                                    base64Data = Base64.getEncoder().encodeToString(out.toByteArray()),
                                )
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                }
            }
        }
        return totalPages to attachments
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
        bytes: ByteArray,
        storedFile: File,
    ): String {
        val sizeLabel = formatByteSize(bytes.size.toLong())
        if (isDocxFile(mimeType, fileName)) {
            val docxText = extractDocxText(bytes)
            if (docxText.isNotEmpty()) return docxText
        }
        return when (category) {
            CATEGORY_TEXT -> {
                bytes.toString(Charsets.UTF_8)
                    .replace("\u0000", "")
                    .trim()
                    .take(MAX_EXTRACTED_TEXT_CHARS)
            }
            CATEGORY_IMAGE -> {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                val dims = if (opts.outWidth > 0 && opts.outHeight > 0) {
                    "${opts.outWidth}×${opts.outHeight} px, "
                } else {
                    ""
                }
                "Image ($mimeType, $dims$sizeLabel)"
            }
            CATEGORY_PDF -> {
                val pages = runCatching {
                    ParcelFileDescriptor.open(storedFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { renderer -> renderer.pageCount }
                    }
                }.getOrNull()
                val pageInfo = pages?.let { "$it page${if (it == 1) "" else "s"}, " }.orEmpty()
                "PDF document ($pageInfo$sizeLabel)"
            }
            CATEGORY_AUDIO, CATEGORY_VIDEO -> {
                val meta = extractMediaMetadata(storedFile)
                val kind = if (category == CATEGORY_AUDIO) "Audio" else "Video"
                val extra = if (meta.isNotEmpty()) "$meta, " else ""
                "$kind ($mimeType, $extra$sizeLabel)"
            }
            else -> {
                if (looksLikeUtf8Text(bytes)) {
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
        const val MAX_DOCUMENT_BYTES = 5 * 1024 * 1024 // 5 MiB (Base64 ~6.7 MiB, fits 10 MiB SAF part)
        const val MAX_MEDIA_INPUT_BYTES = 15 * 1024 * 1024 // 15 MiB for direct chat/Discord processing
        const val MAX_INLINE_AUDIO_BYTES = 8 * 1024 * 1024 // 8 MiB max inline base64 audio
        const val MAX_INLINE_FILE_BYTES = 4 * 1024 * 1024 // 4 MiB max raw inline file fallback
        const val MAX_EXTRACTED_TEXT_CHARS = 128_000
        const val MAX_CHAT_TEXT_CHARS = 120_000
        const val DEFAULT_DOCUMENT_READ_CHARS = 120_000
        const val MAX_DOCUMENT_READ_CHARS = 200_000
        private const val CHUNK_SIZE = 8 * 1024
        private const val MAX_CHAT_IMAGE_PX = 1024
        private const val MAX_VIDEO_FRAME_PX = 768
        private const val MAX_PDF_RENDER_PAGES = 12
        private const val MAX_VIDEO_KEYFRAMES = 4
        private const val MAX_DOCX_XML_BYTES = 8 * 1024 * 1024
        const val OVERSIZE_MESSAGE = "Document exceeds the 5 MB limit per file."
        const val MEDIA_OVERSIZE_MESSAGE = "Attachment exceeds the 15 MB processing limit."

        const val CATEGORY_TEXT = "TEXT"
        const val CATEGORY_PDF = "PDF"
        const val CATEGORY_IMAGE = "IMAGE"
        const val CATEGORY_AUDIO = "AUDIO"
        const val CATEGORY_VIDEO = "VIDEO"
        const val CATEGORY_FILE = "FILE"

        private const val DOCX_MIME =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        private val SAFE_STORAGE_NAME_REGEX = Regex("^[A-Za-z0-9._-]{1,96}$")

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
                "mp4", "m4v" -> "video/mp4"
                "webm" -> "video/webm"
                "mov" -> "video/quicktime"
                "mkv" -> "video/x-matroska"
                else -> "application/octet-stream"
            }
        }

        fun inferAudioFormat(mimeType: String, fileName: String): String {
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
            if (ext in setOf("mp3", "wav", "ogg", "m4a", "flac", "aac", "webm", "opus")) {
                return if (ext == "opus") "ogg" else ext
            }
            val mime = mimeType.trim().lowercase(Locale.US)
            return when {
                "wav" in mime -> "wav"
                "ogg" in mime || "opus" in mime -> "ogg"
                "mp4" in mime || "m4a" in mime -> "m4a"
                "flac" in mime -> "flac"
                "aac" in mime -> "aac"
                "webm" in mime -> "webm"
                else -> "mp3"
            }
        }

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
                append("\n\n[Truncated at $maxChars of ${fullText.length} characters. Save to Vault and use document_read with offset=$maxChars to read the remainder.]")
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
