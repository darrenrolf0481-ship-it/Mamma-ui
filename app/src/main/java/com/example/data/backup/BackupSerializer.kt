package com.example.data.backup

import com.example.data.DocumentStorageManager
import com.example.data.local.DocumentEntity
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity
import com.example.data.local.Provenance
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import java.time.Instant
import java.util.Base64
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
    // Schema v2: provenance/quarantine state. Absent in v1 bundles.
    val provenance: String? = null,
    val isQuarantined: Boolean = false,
    val quarantinedAt: Long? = null,
    val quarantineReason: String? = null,
    // Schema v2: linked Supermemory cloud document ID (nullable; absent in older bundles).
    val supermemoryId: String? = null,
)

@JsonClass(generateAdapter = true)
data class BackupJournalItem(
    val date: String,
    val title: String,
    val body: String,
    val updatedAt: Long,
    val provenance: String? = null,
    val isQuarantined: Boolean = false,
    val quarantinedAt: Long? = null,
    val quarantineReason: String? = null,
    val supermemoryId: String? = null,
)

@JsonClass(generateAdapter = true)
data class BackupDocumentItem(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val category: String,
    val byteSize: Long,
    val notes: String = "",
    val tags: List<String> = emptyList(),
    val extractedText: String = "",
    val storageFileName: String = "",
    val contentBase64: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val provenance: String? = null,
    val isQuarantined: Boolean = false,
    val quarantinedAt: Long? = null,
    val quarantineReason: String? = null,
)

data class BackupDocumentPayload(
    val entity: DocumentEntity,
    val bytes: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BackupDocumentPayload) return false
        return entity == other.entity &&
            (bytes?.contentEquals(other.bytes ?: return false) ?: (other.bytes == null))
    }

    override fun hashCode(): Int {
        var result = entity.hashCode()
        result = 31 * result + (bytes?.contentHashCode() ?: 0)
        return result
    }
}

data class ExternalDocumentFile(
    val fileName: String,
    val mimeType: String,
    val bytes: ByteArray = ByteArray(0),
    val sourceFile: java.io.File? = null,
)

@JsonClass(generateAdapter = true)
data class CompanionBackupBundle(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAt: String = Instant.now().toString(),
    val counts: BackupCounts,
    val memories: List<BackupMemoryItem>,
    val journalEntries: List<BackupJournalItem>,
    val documents: List<BackupDocumentItem> = emptyList(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
    }
}

@JsonClass(generateAdapter = true)
data class BackupCounts(
    val memories: Int,
    val pinnedMemories: Int,
    val journalEntries: Int,
    val documents: Int = 0,
)

data class ParsedBackup(
    val memories: List<MemoryEntity>,
    val journalEntries: List<JournalEntryEntity>,
    val exportedAt: String,
    val documents: List<BackupDocumentPayload> = emptyList(),
    val documentsSkippedDuringImport: Int = 0,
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
        documents: List<BackupDocumentPayload> = emptyList(),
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
                provenance = entity.provenance,
                isQuarantined = entity.isQuarantined,
                quarantinedAt = entity.quarantinedAt,
                quarantineReason = entity.quarantineReason,
                supermemoryId = entity.supermemoryId,
            )
        }
        val journalItems = journalEntries.map { entity ->
            BackupJournalItem(
                date = entity.date,
                title = entity.title,
                body = entity.body,
                updatedAt = entity.updatedAt,
                provenance = entity.provenance,
                isQuarantined = entity.isQuarantined,
                quarantinedAt = entity.quarantinedAt,
                quarantineReason = entity.quarantineReason,
                supermemoryId = entity.supermemoryId,
            )
        }
        val documentItems = documents.map { payload ->
            val entity = payload.entity
            BackupDocumentItem(
                id = entity.id,
                fileName = entity.fileName,
                mimeType = entity.mimeType,
                category = entity.category,
                byteSize = entity.byteSize,
                notes = entity.notes,
                tags = entity.tagList(),
                extractedText = entity.extractedText,
                storageFileName = entity.storageFileName,
                contentBase64 = payload.bytes?.let { Base64.getEncoder().encodeToString(it) },
                createdAt = entity.createdAt,
                updatedAt = entity.updatedAt,
                provenance = entity.provenance,
                isQuarantined = entity.isQuarantined,
                quarantinedAt = entity.quarantinedAt,
                quarantineReason = entity.quarantineReason,
            )
        }
        val bundle = CompanionBackupBundle(
            schemaVersion = CompanionBackupBundle.CURRENT_SCHEMA_VERSION,
            exportedAt = exportedAtIso,
            counts = BackupCounts(
                memories = memoryItems.size,
                pinnedMemories = memoryItems.count { it.pinned },
                journalEntries = journalItems.size,
                documents = documentItems.size,
            ),
            memories = memoryItems,
            journalEntries = journalItems,
            documents = documentItems,
        )
        return adapter.toJson(bundle)
    }

    /** Split on record boundaries. Every part is independently restorable via the normal importer. */
    fun exportParts(
        memories: List<MemoryEntity>,
        journals: List<JournalEntryEntity>,
        limit: Int = SafBackupManager.MAX_IMPORT_BYTES,
        documents: List<BackupDocumentPayload> = emptyList(),
    ): List<String> {
        val time = Instant.now().toString()
        val parts = mutableListOf<String>()
        fun encode(
            notes: List<MemoryEntity>,
            days: List<JournalEntryEntity>,
            docs: List<BackupDocumentPayload>,
        ) {
            val total = notes.size + days.size + docs.size
            // Estimate size before serializing: rendering the entire vault into one JSON string
            // just to measure it can itself exhaust memory on large backups. Multi-record subsets
            // whose estimate exceeds the limit are split without serializing; single records are
            // always serialized once so borderline cases keep the old fit-or-throw semantics.
            if (total == 1 || estimateBundleChars(notes, days, docs) <= limit) {
                val json = exportToJson(notes, days, time, docs)
                if (json.toByteArray(Charsets.UTF_8).size <= limit) {
                    parts += json
                    return
                }
            }
            if (total <= 1) {
                throw BackupTooLargeException("One record exceeds the backup size limit. Shorten it before exporting.")
            }
            val middle = total / 2
            val notesCut = minOf(notes.size, middle)
            val daysCut = minOf(days.size, middle - notesCut)
            val docsCut = middle - notesCut - daysCut
            encode(notes.take(notesCut), days.take(daysCut), docs.take(docsCut))
            encode(notes.drop(notesCut), days.drop(daysCut), docs.drop(docsCut))
        }
        encode(memories, journals, documents)
        return parts
    }

    /**
     * Conservative size estimate (in chars) for one JSON string field, weighted ~2x for
     * UTF-8 and escape headroom. Used only to gate serialization — the emitted part is
     * always verified against the real byte limit afterwards.
     */
    private fun estimatedFieldChars(raw: String): Long = raw.length.toLong() * 2 + 4

    private fun estimateMemoryChars(m: MemoryEntity): Long =
        160L + estimatedFieldChars(m.id) + estimatedFieldChars(m.title) +
            estimatedFieldChars(m.body) + estimatedFieldChars(m.tags) + 16L

    private fun estimateJournalChars(j: JournalEntryEntity): Long =
        128L + estimatedFieldChars(j.date) + estimatedFieldChars(j.title) +
            estimatedFieldChars(j.body) + 16L

    private fun estimateDocumentChars(p: BackupDocumentPayload): Long {
        val e = p.entity
        // Base64 expands payload bytes by ~4/3 plus padding.
        val payloadChars = p.bytes?.let { bytes ->
            4L * ((bytes.size.toLong() + 2L) / 3L) + 8L
        } ?: 0L
        return 256L + estimatedFieldChars(e.id) + estimatedFieldChars(e.fileName) +
            estimatedFieldChars(e.mimeType) + estimatedFieldChars(e.category) +
            estimatedFieldChars(e.notes) + estimatedFieldChars(e.tags) +
            estimatedFieldChars(e.extractedText) + estimatedFieldChars(e.storageFileName) +
            payloadChars + 24L
    }

    private fun estimateBundleChars(
        notes: List<MemoryEntity>,
        days: List<JournalEntryEntity>,
        docs: List<BackupDocumentPayload>,
    ): Long {
        var total = 768L // bundle envelope: schemaVersion, exportedAt, counts, braces
        notes.forEach { total += estimateMemoryChars(it) }
        days.forEach { total += estimateJournalChars(it) }
        docs.forEach { total += estimateDocumentChars(it) }
        return total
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
        require(
            bundle.memories.all { it.updatedAt > 0 } &&
                bundle.journalEntries.all { it.updatedAt > 0 } &&
                bundle.documents.all { it.updatedAt > 0 }
        ) {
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
                    createdAt = if (item.createdAt > 0) item.createdAt else item.updatedAt,
                    updatedAt = item.updatedAt,
                    provenance = item.provenance?.let { Provenance.parseOrLegacy(it).name }
                        ?: Provenance.PRESENTED_UNVERIFIED.name,
                    isQuarantined = item.isQuarantined,
                    quarantinedAt = item.quarantinedAt,
                    quarantineReason = item.quarantineReason,
                    supermemoryId = item.supermemoryId,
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
                        provenance = item.provenance?.let { Provenance.parseOrLegacy(it).name }
                            ?: Provenance.PRESENTED_UNVERIFIED.name,
                        isQuarantined = item.isQuarantined,
                        quarantinedAt = item.quarantinedAt,
                        quarantineReason = item.quarantineReason,
                        supermemoryId = item.supermemoryId,
                    )
                }
            val documentPayloads = bundle.documents.mapNotNull { item ->
                // A document without embedded file bytes (exports made while its stored file
                // was missing, or hand-edited bundles) must not be restored: upserting its
                // metadata would create a permanently broken record pointing at no file.
                // Skip it here so it never enters the restore plan.
                val encodedBytes = item.contentBase64?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val resolvedId = item.id.ifBlank { UUID.randomUUID().toString() }
                val decodedBytes: ByteArray = Base64.getDecoder().decode(encodedBytes).also { bytes ->
                    require(bytes.size <= DocumentStorageManager.MAX_DOCUMENT_BYTES) {
                        "Document in backup exceeds size cap."
                    }
                }
                val safeStorageName = DocumentStorageManager.safeStorageFileName(resolvedId)
                BackupDocumentPayload(
                    entity = DocumentEntity(
                        id = resolvedId,
                        fileName = DocumentStorageManager.sanitizeDisplayName(item.fileName),
                        mimeType = item.mimeType.ifBlank {
                            DocumentStorageManager.inferMimeFromFileName(item.fileName)
                        },
                        category = item.category.ifBlank {
                            DocumentStorageManager.classifyCategory(item.mimeType, item.fileName)
                        },
                        byteSize = decodedBytes?.size?.toLong() ?: item.byteSize.coerceAtLeast(0L),
                        notes = item.notes,
                        tags = item.tags.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", "),
                        extractedText = item.extractedText,
                        storageFileName = safeStorageName,
                        createdAt = if (item.createdAt > 0) item.createdAt else item.updatedAt,
                        updatedAt = item.updatedAt,
                        provenance = item.provenance?.let { Provenance.parseOrLegacy(it).name }
                            ?: Provenance.PRESENTED_UNVERIFIED.name,
                        isQuarantined = item.isQuarantined,
                        quarantinedAt = item.quarantinedAt,
                        quarantineReason = item.quarantineReason,
                    ),
                    bytes = decodedBytes,
                )
            }
            Result.success(
                ParsedBackup(
                    memories = memoryEntities,
                    journalEntries = journalEntities,
                    exportedAt = bundle.exportedAt,
                    documents = documentPayloads,
                    documentsSkippedDuringImport = bundle.documents.size - documentPayloads.size,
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
        documents: List<DocumentEntity> = emptyList(),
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

        if (documents.isNotEmpty()) {
            val docsIndex = buildString {
                appendLine("# Uploaded Documents Index")
                appendLine()
                appendLine("- Exported: $exportedAtIso")
                appendLine("- Documents: ${documents.size}")
                appendLine()
                documents.sortedByDescending { it.updatedAt }.forEach { doc ->
                    val mirrorName = externalDocumentFileName(doc)
                    val sizeLabel = DocumentStorageManager.formatByteSize(doc.byteSize)
                    val noteSuffix = if (doc.notes.isNotBlank()) " — ${doc.notes}" else ""
                    appendLine("- [[$mirrorName|${doc.fileName}]] (`${doc.category}`, $sizeLabel)$noteSuffix")
                }
            }
            files += ObsidianMarkdownFile(
                folder = "Documents",
                fileName = "Documents Index.md",
                content = docsIndex,
            )
        }

        return files
    }

    fun externalDocumentFileName(doc: DocumentEntity): String {
        val shortId = sanitizeFileSegment(doc.id).take(8).ifEmpty { "doc" }
        val rawName = doc.fileName.trim()
        val dotIdx = rawName.lastIndexOf('.')
        val (stem, ext) = if (dotIdx in 1 until rawName.lastIndex) {
            sanitizeFileSegment(rawName.substring(0, dotIdx)).take(48) to
                sanitizeFileSegment(rawName.substring(dotIdx + 1)).take(12)
        } else {
            sanitizeFileSegment(rawName).take(48) to ""
        }
        val cleanStem = stem.ifEmpty { "document" }
        return if (ext.isNotEmpty()) "$cleanStem-$shortId.$ext" else "$cleanStem-$shortId"
    }

    private fun sanitizeFileSegment(raw: String): String =
        raw.trim()
            .replace(Regex("[\\\\/:*?\"<>|]+"), "-")
            .replace(Regex("\\s+"), " ")
            .trim('.', ' ', '-')

    private fun yamlQuote(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""
}
