package com.example.data.local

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

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memories ORDER BY pinned DESC, updatedAt DESC")
    fun observeAll(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories ORDER BY pinned DESC, updatedAt DESC")
    suspend fun getAllOnce(): List<MemoryEntity>

    @Query("SELECT COUNT(*) FROM memories")
    fun observeTotalCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM memories WHERE pinned = 1")
    fun observePinnedCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(memory: MemoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(memories: List<MemoryEntity>)

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun deleteById(id: String)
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
}

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents ORDER BY updatedAt DESC")
    suspend fun getAllOnce(): List<DocumentEntity>

    @Query(
        "SELECT id, fileName, mimeType, category, byteSize, notes, tags, createdAt, updatedAt " +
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
}

@Dao
interface DiagnosticLogDao {
    @Query("SELECT * FROM diagnostic_logs ORDER BY timestamp DESC, id DESC LIMIT 100")
    fun observeLatest100(): Flow<List<DiagnosticLogEntity>>

    @Insert
    suspend fun insert(entry: DiagnosticLogEntity)

    @Query(
        "DELETE FROM diagnostic_logs WHERE id NOT IN " +
            "(SELECT id FROM diagnostic_logs ORDER BY timestamp DESC, id DESC LIMIT 100)"
    )
    suspend fun trimToLatest100()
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
