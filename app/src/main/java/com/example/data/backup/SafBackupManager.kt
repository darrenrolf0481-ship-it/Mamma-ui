package com.example.data.backup

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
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

/**
 * Handles SAF folder export (ACTION_OPEN_DOCUMENT_TREE) and document import (ACTION_OPEN_DOCUMENT)
 * without requiring any storage permissions.
 */
class SafBackupManager(private val context: Context) {

    suspend fun writeBundleToFolder(treeUri: Uri, jsonContent: String): Result<String> =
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

                context.contentResolver.openOutputStream(document.uri)?.use { stream ->
                    stream.write(jsonContent.toByteArray(Charsets.UTF_8))
                    stream.flush()
                } ?: return@withContext Result.failure(IOException("Could not open output stream."))

                Result.success(document.name ?: fileName)
            } catch (e: Exception) {
                Result.failure(IOException("SAF export failed."))
            }
        }

    suspend fun readBundleFromDocument(documentUri: Uri): Result<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            try {
                val displayName = DocumentFile.fromSingleUri(context, documentUri)?.name ?: "backup.json"
                val content = context.contentResolver.openInputStream(documentUri)?.use { stream ->
                    stream.bufferedReader(Charsets.UTF_8).readText()
                } ?: return@withContext Result.failure(IOException("Could not open selected file."))

                Result.success(displayName to content)
            } catch (e: Exception) {
                Result.failure(IOException("SAF import failed."))
            }
        }

    companion object {
        private val FILE_TIMESTAMP_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    }
}
