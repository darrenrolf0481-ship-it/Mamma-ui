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
    ],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun memoryDao(): MemoryDao
    abstract fun journalDao(): JournalDao
    abstract fun documentDao(): DocumentDao
    abstract fun diagnosticLogDao(): DiagnosticLogDao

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

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "mama_companion.db",
                )
                    .addMigrations(MIGRATION_1_2)
                    // Downgrade only: reopening an older build against a newer schema would otherwise
                    // crash on open. Upgrades intentionally get NO destructive fallback — bumping
                    // `version` requires an explicit Migration so local-first data is never wiped.
                    .fallbackToDestructiveMigrationOnDowngrade(true)
                    .build().also { instance = it }
            }
        }
    }
}
