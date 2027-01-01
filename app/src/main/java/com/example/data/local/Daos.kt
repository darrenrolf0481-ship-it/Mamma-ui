package com.example.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Lightweight projection of [DocumentEntity] that omits `extractedText` and `storageFileName`
 * so context building and tool listings never load file payloads they don't need.
 */
data class DocumentContextSummary(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val category: String,
    val byteSize: Long,
    val notes: String,
    val tags: String,
    val createdAt: Long,
    val updatedAt: Long,
    @ColumnInfo(name = "provenance")
    val provenance: String = Provenance.LEGACY_UNREVIEWED.name,
    @ColumnInfo(name = "is_quarantined")
    val isQuarantined: Boolean = false,
)

@Dao
interface ChatMessageDao {
    @Query("SELECT * FROM (SELECT * FROM chat_messages ORDER BY createdAt DESC, id DESC LIMIT :limit) ORDER BY createdAt, id")
    fun observeRecent(limit: Int): Flow<List<ChatMessageEntity>>

    @Query("SELECT COUNT(*) FROM chat_messages")
    fun observeTotalCount(): Flow<Int>

    @Query("SELECT * FROM chat_messages WHERE role IN ('user','assistant') ORDER BY createdAt DESC, id DESC LIMIT :limit")
    suspend fun recentConversation(limit: Int): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: ChatMessageEntity): Long

    @Query("DELETE FROM chat_messages")
    suspend fun clearAll()
}

/**
 * Minimal non-content projection for Phase 1 read-only memory inventory.
 * Note: The Room column name is `is_quarantined` (correcting the handoff SQL typo `isQuarantined`).
 * Never selects title, body, tags, quarantined_at, or quarantine_reason.
 */
data class MemoryAuditProjection(
    val id: String,
    val provenance: String?,
    @ColumnInfo(name = "is_quarantined")
    val isQuarantined: Boolean,
    val pinned: Boolean,
)

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memories ORDER BY pinned DESC, updatedAt DESC")
    fun observeAll(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories ORDER BY pinned DESC, updatedAt DESC")
    suspend fun getAllOnce(): List<MemoryEntity>

    /**
     * Single consistent read-only projection for Phase 1 memory inventory.
     * Reference aggregate SQL uses `is_quarantined` (not `isQuarantined`):
     *   SELECT CASE WHEN provenance IN ('VERIFIED','PRESENTED_UNVERIFIED','TRANSCRIPT','LORE','LEGACY_UNREVIEWED')
     *               THEN provenance ELSE 'UNKNOWN' END AS category,
     *          COUNT(*) AS total,
     *          SUM(CASE WHEN is_quarantined = 1 THEN 1 ELSE 0 END) AS quarantined,
     *          SUM(CASE WHEN pinned = 1 THEN 1 ELSE 0 END) AS pinned_count
     *   FROM memories GROUP BY category;
     */
    @Query("SELECT id, provenance, is_quarantined, pinned FROM memories")
    suspend fun getAuditProjection(): List<MemoryAuditProjection>

    @Query("SELECT COUNT(*) FROM memories")
    fun observeTotalCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM memories WHERE pinned = 1")
    fun observePinnedCount(): Flow<Int>

    @Query("SELECT * FROM memories WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): MemoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(memory: MemoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(memories: List<MemoryEntity>)

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query(
        "UPDATE memories SET is_quarantined = 1, quarantined_at = :quarantinedAt, " +
            "quarantine_reason = :reason WHERE id = :id"
    )
    suspend fun quarantineById(id: String, quarantinedAt: Long, reason: String)

    @Query(
        "UPDATE memories SET provenance = :newProvenance " +
            "WHERE id = :id AND updatedAt = :expectedUpdatedAt AND is_quarantined = 0"
    )
    suspend fun updateProvenanceIfVersionMatches(
        id: String,
        expectedUpdatedAt: Long,
        newProvenance: String,
    ): Int

    @Query(
        "UPDATE memories SET is_quarantined = 0, quarantined_at = NULL, quarantine_reason = NULL " +
            "WHERE id = :id AND updatedAt = :expectedUpdatedAt"
    )
    suspend fun releaseQuarantineIfVersionMatches(
        id: String,
        expectedUpdatedAt: Long,
    ): Int

    @Query("UPDATE memories SET provenance = :provenance WHERE id = :id")
    suspend fun restoreProvenance(id: String, provenance: String): Int

    @Query("UPDATE memories SET is_quarantined = :isQuarantined WHERE id = :id")
    suspend fun restoreQuarantine(id: String, isQuarantined: Boolean): Int

    @Query("UPDATE memories SET supermemory_id = :cloudId WHERE id = :id")
    suspend fun setSupermemoryId(id: String, cloudId: String)
}

@Dao
interface MemoryReviewHistoryDao {
    @Query("SELECT * FROM memory_review_history ORDER BY timestamp_ms DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int = 100): Flow<List<MemoryReviewHistoryEntity>>

    @Query("SELECT * FROM memory_review_history WHERE batch_id = :batchId ORDER BY id ASC")
    suspend fun getByBatchId(batchId: String): List<MemoryReviewHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: MemoryReviewHistoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<MemoryReviewHistoryEntity>)

    @Query(
        "UPDATE memory_review_history SET undone_by_batch_id = :undoneByBatchId " +
            "WHERE batch_id = :batchId AND undone_by_batch_id IS NULL"
    )
    suspend fun markBatchUndone(batchId: String, undoneByBatchId: String)

    @Query(
        "UPDATE memory_review_history SET undone_by_batch_id = :undoneByBatchId " +
            "WHERE id = :entryId AND undone_by_batch_id IS NULL"
    )
    suspend fun markEntryUndone(entryId: Long, undoneByBatchId: String)
}

@Dao
interface JournalDao {
    @Query("SELECT * FROM journal_entries WHERE date = :date")
    suspend fun find(date: String): JournalEntryEntity?
    @Query("SELECT * FROM journal_entries ORDER BY date DESC")
    fun observeAll(): Flow<List<JournalEntryEntity>>

    @Query("SELECT * FROM journal_entries ORDER BY date DESC")
    suspend fun getAllOnce(): List<JournalEntryEntity>

    @Query("SELECT COUNT(*) FROM journal_entries")
    fun observeTotalCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: JournalEntryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<JournalEntryEntity>)

    @Query("DELETE FROM journal_entries WHERE date = :date")
    suspend fun deleteByDate(date: String)

    @Query(
        "UPDATE journal_entries SET is_quarantined = 1, quarantined_at = :quarantinedAt, " +
            "quarantine_reason = :reason WHERE date = :date"
    )
    suspend fun quarantineByDate(date: String, quarantinedAt: Long, reason: String)

    @Query("UPDATE journal_entries SET supermemory_id = :cloudId WHERE date = :date")
    suspend fun setSupermemoryId(date: String, cloudId: String)
}

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents ORDER BY updatedAt DESC")
    suspend fun getAllOnce(): List<DocumentEntity>

    @Query(
        "SELECT id, fileName, mimeType, category, byteSize, notes, tags, createdAt, updatedAt, " +
            "provenance, is_quarantined " +
            "FROM documents ORDER BY updatedAt DESC"
    )
    suspend fun getContextSummariesOnce(): List<DocumentContextSummary>

    @Query("SELECT * FROM documents WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): DocumentEntity?

    @Query("SELECT COUNT(*) FROM documents")
    fun observeTotalCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(document: DocumentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(documents: List<DocumentEntity>)

    @Query("DELETE FROM documents WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query(
        "UPDATE documents SET is_quarantined = 1, quarantined_at = :quarantinedAt, " +
            "quarantine_reason = :reason WHERE id = :id"
    )
    suspend fun quarantineById(id: String, quarantinedAt: Long, reason: String)
}

@Dao
interface DiagnosticLogDao {
    @Query("SELECT * FROM diagnostic_logs ORDER BY timestamp DESC, id DESC LIMIT 100")
    fun observeLatest100(): Flow<List<DiagnosticLogEntity>>

    @Insert
    suspend fun insert(entry: DiagnosticLogEntity)

    @Query(
        "SELECT * FROM diagnostic_logs WHERE id NOT IN " +
            "(SELECT id FROM diagnostic_logs ORDER BY timestamp DESC, id DESC LIMIT 100) " +
            "ORDER BY timestamp ASC, id ASC"
    )
    suspend fun getOlderThanLatest100(): List<DiagnosticLogEntity>

    @Query("DELETE FROM diagnostic_logs WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query(
        "DELETE FROM diagnostic_logs WHERE id NOT IN " +
            "(SELECT id FROM diagnostic_logs ORDER BY timestamp DESC, id DESC LIMIT 100)"
    )
    suspend fun trimToLatest100()
}

@Dao
interface RetrievalManifestDao {
    @Insert
    suspend fun insert(entry: RetrievalManifestEntity): Long

    @Query("SELECT * FROM retrieval_manifest ORDER BY timestamp_ms DESC, id DESC LIMIT :limit")
    suspend fun getLatest(limit: Int = 50): List<RetrievalManifestEntity>

    @Query("SELECT COUNT(*) FROM retrieval_manifest")
    suspend fun count(): Int

    @Query(
        "SELECT * FROM retrieval_manifest WHERE id NOT IN " +
            "(SELECT id FROM retrieval_manifest ORDER BY timestamp_ms DESC, id DESC LIMIT :keepCount) " +
            "ORDER BY timestamp_ms ASC, id ASC"
    )
    suspend fun getOlderThanLatest(keepCount: Int = SecurityContextPolicy.MAX_RETRIEVAL_MANIFEST_ROWS): List<RetrievalManifestEntity>

    @Query("DELETE FROM retrieval_manifest WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)
}

@Dao
interface AuditMetaDao {
    @Query("SELECT * FROM audit_meta WHERE id = 1 LIMIT 1")
    suspend fun get(): AuditMetaEntity?

    @Query("SELECT * FROM audit_meta WHERE id = 1 LIMIT 1")
    fun observe(): Flow<AuditMetaEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(meta: AuditMetaEntity)
}

@Dao
interface NotebookDao {
    @Query("SELECT * FROM notebooks ORDER BY pinned DESC, updatedAt DESC")
    fun observeAllNotebooks(): Flow<List<NotebookEntity>>

    @Query("SELECT * FROM notebooks ORDER BY pinned DESC, updatedAt DESC")
    suspend fun getAllNotebooksOnce(): List<NotebookEntity>

    @Query("SELECT * FROM notebooks WHERE id = :id LIMIT 1")
    suspend fun findNotebookById(id: String): NotebookEntity?

    @Query("SELECT COUNT(*) FROM notebooks")
    fun observeNotebookCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNotebook(notebook: NotebookEntity)

    @Query("DELETE FROM notebooks WHERE id = :id")
    suspend fun deleteNotebookById(id: String)

    @Query("SELECT * FROM notebook_sources ORDER BY createdAt ASC")
    fun observeAllSources(): Flow<List<NotebookSourceEntity>>

    @Query("SELECT * FROM notebook_sources WHERE notebookId = :notebookId ORDER BY createdAt ASC")
    suspend fun getSourcesForNotebookOnce(notebookId: String): List<NotebookSourceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSource(source: NotebookSourceEntity)

    @Query("DELETE FROM notebook_sources WHERE id = :id")
    suspend fun deleteSourceById(id: String)

    @Query("DELETE FROM notebook_sources WHERE notebookId = :notebookId")
    suspend fun deleteSourcesByNotebookId(notebookId: String)

    @Query("SELECT * FROM notebook_notes ORDER BY updatedAt DESC")
    fun observeAllNotes(): Flow<List<NotebookNoteEntity>>

    @Query("SELECT * FROM notebook_notes WHERE notebookId = :notebookId ORDER BY updatedAt DESC")
    suspend fun getNotesForNotebookOnce(notebookId: String): List<NotebookNoteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNote(note: NotebookNoteEntity)

    @Query("DELETE FROM notebook_notes WHERE id = :id")
    suspend fun deleteNoteById(id: String)

    @Query("DELETE FROM notebook_notes WHERE notebookId = :notebookId")
    suspend fun deleteNotesByNotebookId(notebookId: String)
}

@Dao
interface FibonacciMemoryStateDao {
    @Query("SELECT * FROM fibonacci_memory_state")
    suspend fun getAllOnce(): List<FibonacciMemoryStateEntity>

    @Query("SELECT * FROM fibonacci_memory_state WHERE memoryId = :memoryId LIMIT 1")
    suspend fun findByMemoryId(memoryId: String): FibonacciMemoryStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: FibonacciMemoryStateEntity)

    @Query("DELETE FROM fibonacci_memory_state WHERE memoryId = :memoryId")
    suspend fun deleteByMemoryId(memoryId: String)
}

@Dao
interface SupermemorySyncOpDao {
    @Query("SELECT * FROM supermemory_sync_ops WHERE status IN ('PENDING', 'FAILED') ORDER BY updated_at_ms ASC LIMIT :limit")
    suspend fun getPendingOrFailed(limit: Int = 20): List<SupermemorySyncOpEntity>

    @Query("SELECT * FROM supermemory_sync_ops WHERE status IN ('PENDING', 'FAILED') ORDER BY updated_at_ms ASC")
    suspend fun getAllActiveOnce(): List<SupermemorySyncOpEntity>

    @Query("SELECT * FROM supermemory_sync_ops ORDER BY updated_at_ms DESC")
    suspend fun getAllOnce(): List<SupermemorySyncOpEntity>

    @Query("SELECT COUNT(*) FROM supermemory_sync_ops WHERE status = :status")
    suspend fun countByStatus(status: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(op: SupermemorySyncOpEntity)
}
