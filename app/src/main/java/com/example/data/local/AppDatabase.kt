package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ChatMessageEntity::class,
        MemoryEntity::class,
        JournalEntryEntity::class,
        DiagnosticLogEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun memoryDao(): MemoryDao
    abstract fun journalDao(): JournalDao
    abstract fun diagnosticLogDao(): DiagnosticLogDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "mama_companion.db",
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
