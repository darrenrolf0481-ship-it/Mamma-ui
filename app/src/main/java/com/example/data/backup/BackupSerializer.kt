package com.example.data.backup

import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import java.time.Instant
import java.util.UUID

@JsonClass(generateAdapter = true)
data class BackupMemoryItem(
    val id: String,
    val title: String,
    val body: String,
    val tags: List<String> = emptyList(),
    val pinned: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

@JsonClass(generateAdapter = true)
data class BackupJournalItem(
    val date: String,
    val title: String,
    val body: String,
    val updatedAt: Long,
)

@JsonClass(generateAdapter = true)
data class CompanionBackupBundle(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAt: String = Instant.now().toString(),
    val counts: BackupCounts,
    val memories: List<BackupMemoryItem>,
    val journalEntries: List<BackupJournalItem>,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

@JsonClass(generateAdapter = true)
data class BackupCounts(
    val memories: Int,
    val pinnedMemories: Int,
    val journalEntries: Int,
)

data class ParsedBackup(
    val memories: List<MemoryEntity>,
    val journalEntries: List<JournalEntryEntity>,
    val exportedAt: String,
)

object BackupSerializer {
    private val moshi: Moshi = Moshi.Builder().build()
    private val adapter = moshi.adapter(CompanionBackupBundle::class.java).indent("  ")

    fun exportToJson(
        memories: List<MemoryEntity>,
        journalEntries: List<JournalEntryEntity>,
        exportedAtIso: String = Instant.now().toString(),
    ): String {
        val memoryItems = memories.map { entity ->
            BackupMemoryItem(
                id = entity.id,
                title = entity.title,
                body = entity.body,
                tags = entity.tagList(),
                pinned = entity.pinned,
                createdAt = entity.createdAt,
                updatedAt = entity.updatedAt,
            )
        }
        val journalItems = journalEntries.map { entity ->
            BackupJournalItem(
                date = entity.date,
                title = entity.title,
                body = entity.body,
                updatedAt = entity.updatedAt,
            )
        }
        val bundle = CompanionBackupBundle(
            schemaVersion = CompanionBackupBundle.CURRENT_SCHEMA_VERSION,
            exportedAt = exportedAtIso,
            counts = BackupCounts(
                memories = memoryItems.size,
                pinnedMemories = memoryItems.count { it.pinned },
                journalEntries = journalItems.size,
            ),
            memories = memoryItems,
            journalEntries = journalItems,
        )
        return adapter.toJson(bundle)
    }

    fun importFromJson(rawJson: String): Result<ParsedBackup> {
        if (rawJson.isBlank()) {
            return Result.failure(IllegalArgumentException("Backup file is empty."))
        }
        return try {
            val bundle = adapter.fromJson(rawJson)
                ?: return Result.failure(IllegalArgumentException("Could not parse backup bundle."))
            if (bundle.schemaVersion < 1 || bundle.schemaVersion > CompanionBackupBundle.CURRENT_SCHEMA_VERSION) {
                return Result.failure(
                    IllegalArgumentException("Unsupported backup schema version: ${bundle.schemaVersion}")
                )
            }
            val now = System.currentTimeMillis()
            val memoryEntities = bundle.memories.map { item ->
                MemoryEntity(
                    id = item.id.ifBlank { UUID.randomUUID().toString() },
                    title = item.title,
                    body = item.body,
                    tags = item.tags.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", "),
                    pinned = item.pinned,
                    createdAt = if (item.createdAt > 0) item.createdAt else now,
                    updatedAt = if (item.updatedAt > 0) item.updatedAt else now,
                )
            }
            val journalEntities = bundle.journalEntries
                .filter { it.date.isNotBlank() }
                .map { item ->
                    JournalEntryEntity(
                        date = item.date.trim(),
                        title = item.title,
                        body = item.body,
                        updatedAt = if (item.updatedAt > 0) item.updatedAt else now,
                    )
                }
            Result.success(
                ParsedBackup(
                    memories = memoryEntities,
                    journalEntries = journalEntities,
                    exportedAt = bundle.exportedAt,
                )
            )
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Invalid JSON backup format."))
        }
    }
}
