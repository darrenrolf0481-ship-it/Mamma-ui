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
