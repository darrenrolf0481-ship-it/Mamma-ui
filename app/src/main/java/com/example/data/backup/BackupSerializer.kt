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

data class ObsidianMarkdownFile(
    val folder: String,
    val fileName: String,
    val content: String,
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

    /** Split on record boundaries. Every part is independently restorable via the normal importer. */
    fun exportParts(
        memories: List<MemoryEntity>,
        journals: List<JournalEntryEntity>,
        limit: Int = SafBackupManager.MAX_IMPORT_BYTES,
    ): List<String> {
        val time = Instant.now().toString()
        val parts = mutableListOf<String>()
        fun encode(notes: List<MemoryEntity>, days: List<JournalEntryEntity>) {
            val json = exportToJson(notes, days, time)
            if (json.toByteArray(Charsets.UTF_8).size <= limit) {
                parts += json
                return
            }
            if (notes.size + days.size <= 1) {
                throw BackupTooLargeException("One record exceeds the backup size limit. Shorten it before exporting.")
            }
            val middle = (notes.size + days.size) / 2
            val notesCut = minOf(notes.size, middle)
            val daysCut = middle - notesCut
            encode(notes.take(notesCut), days.take(daysCut))
            encode(notes.drop(notesCut), days.drop(daysCut))
        }
        encode(memories, journals)
        return parts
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
        require(bundle.memories.all { it.updatedAt > 0 } && bundle.journalEntries.all { it.updatedAt > 0 }) {
            "Missing update timestamp."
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
            .onEach { java.time.LocalDate.parse(it.date.trim()) }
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

    /**
     * Builds Obsidian-compatible Markdown files for both Journals (`Mama YYYY-MM-DD.md`)
     * and Memories (`Memories Index.md` + individual `.md` notes with YAML frontmatter).
     */
    fun buildObsidianMarkdownFiles(
        memories: List<MemoryEntity>,
        journalEntries: List<JournalEntryEntity>,
        exportedAtIso: String = Instant.now().toString(),
    ): List<ObsidianMarkdownFile> {
        val files = mutableListOf<ObsidianMarkdownFile>()

        journalEntries
            .sortedByDescending { it.date }
            .forEach { entry ->
                val safeDate = sanitizeFileSegment(entry.date).ifEmpty { "undated" }
                val md = buildString {
                    appendLine("---")
                    appendLine("date: ${yamlQuote(entry.date)}")
                    appendLine("title: ${yamlQuote(entry.title)}")
                    appendLine("updatedAt: ${entry.updatedAt}")
                    appendLine("---")
                    appendLine()
                    if (entry.title.isNotBlank()) {
                        appendLine("# ${entry.title}")
                        appendLine()
                    }
                    appendLine(entry.body)
                }
                files += ObsidianMarkdownFile(
                    folder = "Journals",
                    fileName = "Mama $safeDate.md",
                    content = md,
                )
            }

        val memoryLinks = mutableListOf<String>()
        memories
            .sortedWith(compareByDescending<MemoryEntity> { it.pinned }.thenByDescending { it.updatedAt })
            .forEach { mem ->
                val shortId = sanitizeFileSegment(mem.id).take(8).ifEmpty { "note" }
                val safeTitle = sanitizeFileSegment(mem.title).take(48).ifEmpty { "memory" }
                val baseName = "$safeTitle-$shortId"
                val tagItems = mem.tagList()
                val md = buildString {
                    appendLine("---")
                    appendLine("id: ${yamlQuote(mem.id)}")
                    appendLine("title: ${yamlQuote(mem.title)}")
                    appendLine("pinned: ${mem.pinned}")
                    if (tagItems.isNotEmpty()) {
                        appendLine("tags:")
                        tagItems.forEach { t -> appendLine("  - ${yamlQuote(t)}") }
                    }
                    appendLine("createdAt: ${mem.createdAt}")
                    appendLine("updatedAt: ${mem.updatedAt}")
                    appendLine("---")
                    appendLine()
                    if (mem.title.isNotBlank()) {
                        appendLine("# ${mem.title}")
                        appendLine()
                    }
                    appendLine(mem.body)
                }
                files += ObsidianMarkdownFile(
                    folder = "Memories",
                    fileName = "$baseName.md",
                    content = md,
                )
                val pinMark = if (mem.pinned) " (pinned)" else ""
                memoryLinks += "- [[$baseName|${mem.title.ifBlank { baseName }}]]$pinMark"
            }

        val indexMd = buildString {
            appendLine("# Memories Index")
            appendLine()
            appendLine("- Exported: $exportedAtIso")
            appendLine("- Memories: ${memories.size} (${memories.count { it.pinned }} pinned)")
            appendLine("- Journal days: ${journalEntries.size}")
            appendLine()
            if (memoryLinks.isEmpty()) {
                appendLine("_No memories stored yet._")
            } else {
                memoryLinks.forEach { appendLine(it) }
            }
        }
        files += ObsidianMarkdownFile(
            folder = "Memories",
            fileName = "Memories Index.md",
            content = indexMd,
        )

        return files
    }

    private fun sanitizeFileSegment(raw: String): String =
        raw.trim()
            .replace(Regex("[\\\\/:*?\"<>|]+"), "-")
            .replace(Regex("\\s+"), " ")
            .trim('.', ' ', '-')

    private fun yamlQuote(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""
}
