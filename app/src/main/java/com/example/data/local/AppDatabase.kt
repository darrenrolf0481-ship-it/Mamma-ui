package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ChatMessageEntity::class,
        MemoryEntity::class,
        JournalEntryEntity::class,
        DocumentEntity::class,
        DiagnosticLogEntity::class,
        NotebookEntity::class,
        NotebookSourceEntity::class,
        NotebookNoteEntity::class,
        RetrievalManifestEntity::class,
        AuditMetaEntity::class,
        MemoryReviewHistoryEntity::class,
        FibonacciMemoryStateEntity::class,
        SupermemorySyncOpEntity::class,
    ],
    version = 8,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun memoryDao(): MemoryDao
    abstract fun journalDao(): JournalDao
    abstract fun documentDao(): DocumentDao
    abstract fun diagnosticLogDao(): DiagnosticLogDao
    abstract fun notebookDao(): NotebookDao
    abstract fun retrievalManifestDao(): RetrievalManifestDao
    abstract fun auditMetaDao(): AuditMetaDao
    abstract fun memoryReviewHistoryDao(): MemoryReviewHistoryDao
    abstract fun fibonacciMemoryStateDao(): FibonacciMemoryStateDao
    abstract fun supermemorySyncOpDao(): SupermemorySyncOpDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `documents` (
                        `id` TEXT NOT NULL,
                        `fileName` TEXT NOT NULL,
                        `mimeType` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `byteSize` INTEGER NOT NULL,
                        `notes` TEXT NOT NULL,
                        `tags` TEXT NOT NULL,
                        `extractedText` TEXT NOT NULL,
                        `storageFileName` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `notebooks` (
                        `id` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `pinned` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `notebook_sources` (
                        `id` TEXT NOT NULL,
                        `notebookId` TEXT NOT NULL,
                        `sourceType` TEXT NOT NULL,
                        `refId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_notebook_sources_notebookId` ON `notebook_sources` (`notebookId`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `notebook_notes` (
                        `id` TEXT NOT NULL,
                        `notebookId` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `prompt` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_notebook_notes_notebookId` ON `notebook_notes` (`notebookId`)"
                )
            }
        }

        val MIGRATION_3_4_SECURITY = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val tables = listOf("memories", "documents", "journal_entries")
                for (table in tables) {
                    db.execSQL(
                        "ALTER TABLE `$table` ADD COLUMN `provenance` TEXT NOT NULL DEFAULT 'LEGACY_UNREVIEWED' " +
                            "CHECK(`provenance` IN ('VERIFIED','PRESENTED_UNVERIFIED','LORE','TRANSCRIPT','LEGACY_UNREVIEWED'))"
                    )
                    db.execSQL(
                        "ALTER TABLE `$table` ADD COLUMN `is_quarantined` INTEGER NOT NULL DEFAULT 0 " +
                            "CHECK(`is_quarantined` IN (0,1))"
                    )
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `quarantined_at` INTEGER")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `quarantine_reason` TEXT")
                }

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `retrieval_manifest` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `turn_id` TEXT NOT NULL,
                        `timestamp_ms` INTEGER NOT NULL,
                        `surfaces_queried` TEXT NOT NULL,
                        `toggle_state_json` TEXT NOT NULL,
                        `included_items_json` TEXT NOT NULL,
                        `excluded_items_json` TEXT NOT NULL,
                        `overflow_items_json` TEXT NOT NULL,
                        `total_prompt_chars` INTEGER NOT NULL,
                        `prompt_char_budget` INTEGER NOT NULL,
                        `budget_exceeded` INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_retrieval_manifest_timestamp_ms` " +
                        "ON `retrieval_manifest` (`timestamp_ms`)"
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `audit_meta` (
                        `id` INTEGER PRIMARY KEY NOT NULL CHECK(`id` = 1),
                        `retrieval_manifest_archived_count` INTEGER NOT NULL DEFAULT 0,
                        `retrieval_manifest_archive_failures` INTEGER NOT NULL DEFAULT 0,
                        `retrieval_manifest_unarchived_evictions` INTEGER NOT NULL DEFAULT 0,
                        `diagnostic_logs_archived_count` INTEGER NOT NULL DEFAULT 0,
                        `diagnostic_logs_archive_failures` INTEGER NOT NULL DEFAULT 0,
                        `diagnostic_logs_evicted_count` INTEGER NOT NULL DEFAULT 0,
                        `archive_warning_flag` INTEGER NOT NULL DEFAULT 0 CHECK(`archive_warning_flag` IN (0,1)),
                        `updated_at_ms` INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO `audit_meta` (`id`, `updated_at_ms`) VALUES (1, 0)"
                )
            }
        }

        val MIGRATION_4_5_REVIEW_HISTORY = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `memory_review_history` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `timestamp_ms` INTEGER NOT NULL,
                        `batch_id` TEXT,
                        `record_id` TEXT NOT NULL,
                        `version_at_decision` INTEGER NOT NULL,
                        `action` TEXT NOT NULL,
                        `previous_provenance` TEXT NOT NULL,
                        `new_provenance` TEXT NOT NULL,
                        `previous_quarantined` INTEGER NOT NULL,
                        `new_quarantined` INTEGER NOT NULL,
                        `actor` TEXT NOT NULL,
                        `undone_by_batch_id` TEXT
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_review_history_batch_id` ON `memory_review_history` (`batch_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_review_history_record_id` ON `memory_review_history` (`record_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_review_history_timestamp_ms` ON `memory_review_history` (`timestamp_ms`)")
            }
        }

        val MIGRATION_5_6_FIBONACCI_STATE = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `fibonacci_memory_state` (
                        `memoryId` TEXT NOT NULL,
                        `stage` INTEGER NOT NULL,
                        `label` TEXT NOT NULL,
                        `lastReviewedMs` INTEGER NOT NULL,
                        `nextDueMs` INTEGER NOT NULL,
                        `reviewCount` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`memoryId`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_6_7_SUPERMEMORY_LINK = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `memories` ADD COLUMN `supermemory_id` TEXT")
                db.execSQL("ALTER TABLE `journal_entries` ADD COLUMN `supermemory_id` TEXT")
            }
        }

        val MIGRATION_7_8_SUPERMEMORY_SYNC_OPS = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `supermemory_sync_ops` (
                        `id` TEXT NOT NULL,
                        `record_type` TEXT NOT NULL,
                        `record_id` TEXT NOT NULL,
                        `cloud_document_id` TEXT NOT NULL,
                        `container_tag` TEXT NOT NULL,
                        `operation` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `retry_count` INTEGER NOT NULL,
                        `last_error` TEXT,
                        `updated_at_ms` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "mama_companion.db",
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4_SECURITY,
                        MIGRATION_4_5_REVIEW_HISTORY,
                        MIGRATION_5_6_FIBONACCI_STATE,
                        MIGRATION_6_7_SUPERMEMORY_LINK,
                        MIGRATION_7_8_SUPERMEMORY_SYNC_OPS,
                    )
                    // Downgrade only: reopening an older build against a newer schema would otherwise
                    // crash on open. Upgrades intentionally get NO destructive fallback — bumping
                    // `version` requires an explicit Migration so local-first data is never wiped.
                    .fallbackToDestructiveMigrationOnDowngrade(true)
                    .build().also { instance = it }
            }
        }
    }
}
