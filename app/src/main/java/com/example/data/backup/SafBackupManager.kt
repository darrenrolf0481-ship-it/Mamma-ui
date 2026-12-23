package com.example.data.backup

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class BackupTooLargeException(
    message: String = SafBackupManager.SIZE_LIMIT_ERROR_MESSAGE,
) : IOException(message)

data class SafTransferSummary(
    val fileName: String,
    val memoriesBefore: Int,
    val memoriesAfter: Int,
    val journalsBefore: Int,
    val journalsAfter: Int,
    val bundleMemories: Int,
    val bundleJournals: Int,
    val failedMirrors: Int = 0,
    val documentsBefore: Int = 0,
    val documentsAfter: Int = 0,
    val bundleDocuments: Int = 0,
    /** Documents whose file bytes were missing/unreadable (export) or could not be written (restore). */
    val failedDocuments: Int = 0,
)

data class ExportReport(val fileName: String, val failedMirrors: Int)

/**
 * Handles SAF folder export (ACTION_OPEN_DOCUMENT_TREE) and document import (ACTION_OPEN_DOCUMENT)
 * without requiring any storage permissions.
 *
 * Export writes BOTH:
 * 1. A lossless timestamped JSON bundle (`mama-backup-YYYYMMDD-HHmmss.json`) for one-tap restore.
 * 2. Obsidian-readable Markdown files under `Obsidian/Journals/` and `Obsidian/Memories/`
 *    (updated in place so Obsidian never accumulates duplicate notes).
 *
 * Import enforces a hard streaming byte cap ([MAX_IMPORT_BYTES]) so oversized files fail cleanly
 * without exhausting device memory.
 */
class SafBackupManager(private val context: Context) {

    suspend fun writeBundleToFolder(
        treeUri: Uri,
        jsonParts: List<String>,
        obsidianFiles: List<ObsidianMarkdownFile> = emptyList(),
        externalDocuments: List<ExternalDocumentFile> = emptyList(),
    ): Result<ExportReport> =
        withContext(Dispatchers.IO) {
            try {
                val directory = DocumentFile.fromTreeUri(context, treeUri)
                    ?: return@withContext Result.failure(IOException("Unable to access selected folder."))
                if (!directory.canWrite()) {
                    return@withContext Result.failure(IOException("Selected folder is not writable."))
                }

                val timestamp = LocalDateTime.now().format(FILE_TIMESTAMP_FORMATTER)
            val names = jsonParts.mapIndexed { index, json ->
                val part = if (jsonParts.size > 1) "-part-${index + 1}-of-${jsonParts.size}" else ""
                val fileName = "mama-backup-$timestamp$part.json"
                val document = directory.createFile("application/json", fileName)
                    ?: throw IOException("Could not create backup file.")
                val output = context.contentResolver.openOutputStream(document.uri, "wt")
                    ?: throw IOException("Could not open output stream.")
                output.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                document.name ?: fileName
            }

            var failed = 0
            val root = if (obsidianFiles.isEmpty() && externalDocuments.isEmpty()) null else runCatching {
                getOrCreateSubdir(directory, "Obsidian")
            }.getOrNull()
            val folders = mutableMapOf<String, DocumentFile?>()
            for (file in obsidianFiles) {
                val written = runCatching {
                    val folder = folders.getOrPut(file.folder) {
                        root?.let { getOrCreateSubdir(it, file.folder) }
                    } ?: return@runCatching false
                    writeOrReplaceTextFile(folder, "text/markdown", file.fileName, file.content)
                }.getOrDefault(false)
                if (!written) failed++
            }
            for (doc in externalDocuments) {
                val written = runCatching {
                    val folder = folders.getOrPut("Documents") {
                        root?.let { getOrCreateSubdir(it, "Documents") }
                    } ?: return@runCatching false
                    val src = doc.sourceFile
                    if (src != null) {
                        copyFileToSaf(folder, doc.mimeType, doc.fileName, src)
                    } else {
                        writeOrReplaceBinaryFile(folder, doc.mimeType, doc.fileName, doc.bytes)
                    }
                }.getOrDefault(false)
                if (!written) failed++
            }
            val label = if (names.size == 1) names.first()
                else "${names.size} JSON parts for $timestamp. Import each part separately"
            Result.success(ExportReport(label, failed))
            } catch (_: Exception) {
                Result.failure(IOException("SAF export failed."))
            }
        }

    suspend fun readBundleFromDocument(documentUri: Uri): Result<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            try {
                val docFile = DocumentFile.fromSingleUri(context, documentUri)
                val displayName = docFile?.name ?: "backup.json"
                val declaredLength = docFile?.length() ?: 0L
                if (declaredLength > MAX_IMPORT_BYTES) {
                    return@withContext Result.failure(BackupTooLargeException())
                }

                val content = context.contentResolver.openInputStream(documentUri)?.use { stream ->
                    readStreamBounded(stream, MAX_IMPORT_BYTES)
                } ?: return@withContext Result.failure(IOException("Could not open selected file."))

                Result.success(displayName to content)
            } catch (e: BackupTooLargeException) {
                Result.failure(e)
            } catch (_: Exception) {
                Result.failure(IOException("SAF import failed."))
            }
        }

    private fun getOrCreateSubdir(parent: DocumentFile, name: String): DocumentFile? {
        val existing = parent.findFile(name)
        if (existing != null && existing.isDirectory) return existing
        return parent.createDirectory(name)
    }

    private fun writeOrReplaceTextFile(
        dir: DocumentFile,
        mimeType: String,
        fileName: String,
        content: String,
    ): Boolean = writeOrReplaceBinaryFile(dir, mimeType, fileName, content.toByteArray(Charsets.UTF_8))

    private fun writeOrReplaceBinaryFile(
        dir: DocumentFile,
        mimeType: String,
        fileName: String,
        bytes: ByteArray,
    ): Boolean {
        val target = dir.findFile(fileName)?.takeIf { it.isFile }
            ?: dir.createFile(mimeType.ifBlank { "application/octet-stream" }, fileName)
            ?: return false
        val output = context.contentResolver.openOutputStream(target.uri, "wt") ?: return false
        output.use { stream ->
            stream.write(bytes)
            stream.flush()
        }
        return true
    }

    private fun copyFileToSaf(
        dir: DocumentFile,
        mimeType: String,
        fileName: String,
        sourceFile: java.io.File,
    ): Boolean {
        val target = dir.findFile(fileName)?.takeIf { it.isFile }
            ?: dir.createFile(mimeType.ifBlank { "application/octet-stream" }, fileName)
            ?: return false
        val output = context.contentResolver.openOutputStream(target.uri, "wt") ?: return false
        output.use { stream ->
            sourceFile.inputStream().use { input ->
                input.copyTo(stream, bufferSize = 16 * 1024)
            }
            stream.flush()
        }
        return true
    }

    companion object {
        const val MAX_IMPORT_BYTES = 10 * 1024 * 1024 // 10 MB hard cap
        const val CHUNK_SIZE_BYTES = 8 * 1024 // 8 KB streaming buffer
        const val SIZE_LIMIT_ERROR_MESSAGE = "Backup file exceeds maximum allowed size (10 MB)."

        private val FILE_TIMESTAMP_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

        /**
         * Reads UTF-8 text from [stream] in 8 KB chunks up to [maxBytes].
         * Stops immediately if byte count exceeds [maxBytes] (never reading past `maxBytes + 1`)
         * and throws [BackupTooLargeException].
         */
        fun readStreamBounded(
            stream: InputStream,
            maxBytes: Int = MAX_IMPORT_BYTES,
        ): String {
            require(maxBytes >= 0) { "maxBytes must be non-negative." }
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(CHUNK_SIZE_BYTES)
            var totalRead = 0L

            while (true) {
                val remainingPlusOne = (maxBytes.toLong() - totalRead) + 1L
                val toRead = minOf(buffer.size.toLong(), remainingPlusOne).toInt()
                val read = stream.read(buffer, 0, toRead)
                if (read == -1) break
                totalRead += read
                if (totalRead > maxBytes.toLong()) {
                    throw BackupTooLargeException()
                }
                output.write(buffer, 0, read)
            }
            return output.toString(Charsets.UTF_8.name())
        }
    }
}
