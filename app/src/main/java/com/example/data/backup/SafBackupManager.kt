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

data class SafTransferSummary(
    val fileName: String,
    val memoriesBefore: Int,
    val memoriesAfter: Int,
    val journalsBefore: Int,
    val journalsAfter: Int,
    val bundleMemories: Int,
    val bundleJournals: Int,
)

class BackupTooLargeException(message: String) : IOException(message)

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
        jsonContent: String,
        obsidianFiles: List<ObsidianMarkdownFile> = emptyList(),
    ): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val directory = DocumentFile.fromTreeUri(context, treeUri)
                    ?: return@withContext Result.failure(IOException("Unable to access selected folder."))
                if (!directory.canWrite()) {
                    return@withContext Result.failure(IOException("Selected folder is not writable."))
                }

                val timestamp = LocalDateTime.now().format(FILE_TIMESTAMP_FORMATTER)
                val fileName = "mama-backup-$timestamp.json"
                val document = directory.createFile("application/json", fileName)
                    ?: return@withContext Result.failure(IOException("Could not create backup file in folder."))

                context.contentResolver.openOutputStream(document.uri, "wt")?.use { stream ->
                    stream.write(jsonContent.toByteArray(Charsets.UTF_8))
                    stream.flush()
                } ?: return@withContext Result.failure(IOException("Could not open output stream."))

                // Also mirror Markdown files for Obsidian when provided
                if (obsidianFiles.isNotEmpty()) {
                    val obsidianRoot = getOrCreateSubdir(directory, "Obsidian")
                    if (obsidianRoot != null) {
                        val folderCache = mutableMapOf<String, DocumentFile?>()
                        for (mdFile in obsidianFiles) {
                            val targetDir = folderCache.getOrPut(mdFile.folder) {
                                getOrCreateSubdir(obsidianRoot, mdFile.folder)
                            } ?: continue
                            writeOrReplaceTextFile(
                                dir = targetDir,
                                mimeType = "text/markdown",
                                fileName = mdFile.fileName,
                                content = mdFile.content,
                            )
                        }
                    }
                }

                val summaryName = if (obsidianFiles.isNotEmpty()) {
                    "${document.name ?: fileName} + Obsidian Markdown"
                } else {
                    document.name ?: fileName
                }
                Result.success(summaryName)
            } catch (_: Exception) {
                Result.failure(IOException("SAF export failed."))
            }
        }

    suspend fun readBundleFromDocument(documentUri: Uri): Result<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            try {
                val docFile = DocumentFile.fromSingleUri(context, documentUri)
                val displayName = docFile?.name ?: "backup.json"
                val reportedLength = docFile?.length() ?: -1L
                if (reportedLength > MAX_IMPORT_BYTES) {
                    return@withContext Result.failure(
                        BackupTooLargeException(SIZE_LIMIT_ERROR_MESSAGE)
                    )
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
    ) {
        val target = dir.findFile(fileName)?.takeIf { it.isFile }
            ?: dir.createFile(mimeType, fileName)
            ?: return
        context.contentResolver.openOutputStream(target.uri, "wt")?.use { stream ->
            stream.write(content.toByteArray(Charsets.UTF_8))
            stream.flush()
        }
    }

    companion object {
        const val MAX_IMPORT_BYTES: Int = 10 * 1024 * 1024 // 10 MB
        private const val CHUNK_SIZE_BYTES: Int = 8 * 1024
        const val SIZE_LIMIT_ERROR_MESSAGE: String =
            "Backup file exceeds maximum allowed size (10 MB)."

        private val FILE_TIMESTAMP_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

        /**
         * Reads a UTF-8 stream with a strict upper bound so oversized files fail fast
         * without reading past `maxBytes + 1` bytes or exhausting memory.
         */
        fun readStreamBounded(stream: InputStream, maxBytes: Int = MAX_IMPORT_BYTES): String {
            require(maxBytes > 0) { "maxBytes must be positive." }
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(CHUNK_SIZE_BYTES)
            var totalRead = 0
            while (true) {
                val remainingAllowed = (maxBytes + 1) - totalRead
                val toRead = minOf(buffer.size, remainingAllowed)
                val read = stream.read(buffer, 0, toRead)
                if (read <= 0) break
                totalRead += read
                if (totalRead > maxBytes) {
                    throw BackupTooLargeException(SIZE_LIMIT_ERROR_MESSAGE)
                }
                out.write(buffer, 0, read)
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }
}
