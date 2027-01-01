package com.example.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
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
    @ColumnInfo(name = "provenance")
    val provenance: String = Provenance.PRESENTED_UNVERIFIED.name,
    @ColumnInfo(name = "is_quarantined")
    val isQuarantined: Boolean = false,
    @ColumnInfo(name = "quarantined_at")
    val quarantinedAt: Long? = null,
    @ColumnInfo(name = "quarantine_reason")
    val quarantineReason: String? = null,
    /** Cloud document ID when this memory was mirrored to Supermemory; null = never mirrored. */
    @ColumnInfo(name = "supermemory_id")
    val supermemoryId: String? = null,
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
    @ColumnInfo(name = "provenance")
    val provenance: String = Provenance.PRESENTED_UNVERIFIED.name,
    @ColumnInfo(name = "is_quarantined")
    val isQuarantined: Boolean = false,
    @ColumnInfo(name = "quarantined_at")
    val quarantinedAt: Long? = null,
    @ColumnInfo(name = "quarantine_reason")
    val quarantineReason: String? = null,
    /** Cloud document ID when this entry was mirrored to Supermemory; null = never mirrored. */
    @ColumnInfo(name = "supermemory_id")
    val supermemoryId: String? = null,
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
    @ColumnInfo(name = "provenance")
    val provenance: String = Provenance.PRESENTED_UNVERIFIED.name,
    @ColumnInfo(name = "is_quarantined")
    val isQuarantined: Boolean = false,
    @ColumnInfo(name = "quarantined_at")
    val quarantinedAt: Long? = null,
    @ColumnInfo(name = "quarantine_reason")
    val quarantineReason: String? = null,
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

/**
 * Private local audit trail for Phase 2 Memory Review Center decisions and bulk-batch undo.
 * Stores metadata and classification transitions ONLY — never titles, bodies, tags, or secrets.
 */
@Entity(
    tableName = "memory_review_history",
    indices = [
        Index(value = ["batch_id"]),
        Index(value = ["record_id"]),
        Index(value = ["timestamp_ms"]),
    ],
)
data class MemoryReviewHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "timestamp_ms")
    val timestampMs: Long,
    @ColumnInfo(name = "batch_id")
    val batchId: String? = null,
    @ColumnInfo(name = "record_id")
    val recordId: String,
    @ColumnInfo(name = "version_at_decision")
    val versionAtDecision: Long,
    val action: String,
    @ColumnInfo(name = "previous_provenance")
    val previousProvenance: String,
    @ColumnInfo(name = "new_provenance")
    val newProvenance: String,
    @ColumnInfo(name = "previous_quarantined")
    val previousQuarantined: Boolean,
    @ColumnInfo(name = "new_quarantined")
    val newQuarantined: Boolean,
    val actor: String = "owner_local",
    @ColumnInfo(name = "undone_by_batch_id")
    val undoneByBatchId: String? = null,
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

/**
 * Per-turn retrieval audit manifest. Stores hashes, IDs, scores, char counts, and toggle state
 * ONLY — never raw body text.
 */
@Entity(
    tableName = "retrieval_manifest",
    indices = [Index(value = ["timestamp_ms"])],
)
data class RetrievalManifestEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "turn_id") val turnId: String,
    @ColumnInfo(name = "timestamp_ms") val timestampMs: Long,
    @ColumnInfo(name = "surfaces_queried") val surfacesQueried: String,
    @ColumnInfo(name = "toggle_state_json") val toggleStateJson: String,
    @ColumnInfo(name = "included_items_json") val includedItemsJson: String,
    @ColumnInfo(name = "excluded_items_json") val excludedItemsJson: String,
    @ColumnInfo(name = "overflow_items_json") val overflowItemsJson: String,
    @ColumnInfo(name = "total_prompt_chars") val totalPromptChars: Int,
    @ColumnInfo(name = "prompt_char_budget") val promptCharBudget: Int,
    @ColumnInfo(name = "budget_exceeded") val budgetExceeded: Boolean = false,
)

/**
 * Singleton row (`id = 1`) holding persistent archive/eviction counters and warning flag.
 */
@Entity(tableName = "audit_meta")
data class AuditMetaEntity(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "retrieval_manifest_archived_count") val retrievalManifestArchivedCount: Long = 0L,
    @ColumnInfo(name = "retrieval_manifest_archive_failures") val retrievalManifestArchiveFailures: Long = 0L,
    @ColumnInfo(name = "retrieval_manifest_unarchived_evictions") val retrievalManifestUnarchivedEvictions: Long = 0L,
    @ColumnInfo(name = "diagnostic_logs_archived_count") val diagnosticLogsArchivedCount: Long = 0L,
    @ColumnInfo(name = "diagnostic_logs_archive_failures") val diagnosticLogsArchiveFailures: Long = 0L,
    @ColumnInfo(name = "diagnostic_logs_evicted_count") val diagnosticLogsEvictedCount: Long = 0L,
    @ColumnInfo(name = "archive_warning_flag") val archiveWarningFlag: Boolean = false,
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long = 0L,
)

/**
 * Persisted Fibonacci spaced-repetition state for Pass 1 ranking (FibonacciMemoryScheduler).
 * One row per memory; metadata only — never duplicates memory content.
 */
@Entity(tableName = "fibonacci_memory_state")
data class FibonacciMemoryStateEntity(
    @PrimaryKey val memoryId: String,
    val stage: Int,
    val label: String,
    val lastReviewedMs: Long,
    val nextDueMs: Long,
    val reviewCount: Int,
    val updatedAtMs: Long,
)

/**
 * Local tombstone / sync queue for Supermemory cloud operations on explicitly linked records.
 * Distinguishes PENDING, FAILED, and SUCCEEDED without blocking local deletes or touching
 * unidentified historical cloud documents.
 */
@Entity(tableName = "supermemory_sync_ops")
data class SupermemorySyncOpEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "record_type") val recordType: String,
    @ColumnInfo(name = "record_id") val recordId: String,
    @ColumnInfo(name = "cloud_document_id") val cloudDocumentId: String,
    @ColumnInfo(name = "container_tag") val containerTag: String,
    val operation: String = "DELETE",
    val status: String = STATUS_PENDING,
    @ColumnInfo(name = "retry_count") val retryCount: Int = 0,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long,
) {
    companion object {
        const val STATUS_PENDING = "PENDING"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_SUCCEEDED = "SUCCEEDED"
        const val STATUS_SUPERSEDED = "SUPERSEDED"
    }
}
