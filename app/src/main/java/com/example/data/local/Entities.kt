package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String, // "user", "assistant", or "system"
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey val id: String,
    val title: String,
    val body: String,
    val tags: String, // comma-separated normalized tags
    val pinned: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
) {
    fun tagList(): List<String> = tags
        .split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
}

@Entity(tableName = "journal_entries")
data class JournalEntryEntity(
    @PrimaryKey val date: String, // YYYY-MM-DD
    val title: String,
    val body: String,
    val updatedAt: Long,
)

/**
 * Persistent user-uploaded documents (text, Markdown, PDF, images, audio, video, general files)
 * chosen explicitly via Android SAF. Raw file bytes live in app-private `filesDir/documents/`
 * and are exported outside the APK in SAF backups alongside Memories and Journals.
 */
@Entity(tableName = "documents")
data class DocumentEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val mimeType: String,
    val category: String, // "TEXT", "PDF", "IMAGE", "AUDIO", "VIDEO", "FILE"
    val byteSize: Long,
    val notes: String = "",
    val tags: String = "",
    val extractedText: String = "",
    val storageFileName: String,
    val createdAt: Long,
    val updatedAt: Long,
) {
    fun tagList(): List<String> = tags
        .split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
}

/**
 * Strictly stores timestamp, allowlisted action code, and ok/fail status only.
 * No content fields exist in this table by design.
 */
@Entity(tableName = "diagnostic_logs")
data class DiagnosticLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val action: String,
    val ok: Boolean,
)

@Entity(tableName = "notebooks")
data class NotebookEntity(
    @PrimaryKey val id: String,
    val title: String,
    val description: String = "",
    val pinned: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "notebook_sources",
    indices = [androidx.room.Index(value = ["notebookId"])],
)
data class NotebookSourceEntity(
    @PrimaryKey val id: String,
    val notebookId: String,
    val sourceType: String, // "DOCUMENT", "MEMORY", "JOURNAL", "NOTE"
    val refId: String = "",
    val title: String,
    val content: String = "",
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "notebook_notes",
    indices = [androidx.room.Index(value = ["notebookId"])],
)
data class NotebookNoteEntity(
    @PrimaryKey val id: String,
    val notebookId: String,
    val kind: String, // "QA", "BRIEFING", "STUDY_GUIDE", "ACTION_PLAN", "NOTE"
    val prompt: String = "",
    val title: String,
    val content: String,
    val createdAt: Long,
    val updatedAt: Long,
)
