package com.example.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.Provenance
import com.example.data.local.SupermemorySyncOpEntity
import com.example.discord.ConversationRooms
import com.example.discord.conversationRooms
import com.example.discord.transcriptPolicySnapshot
import com.example.security.EncryptedPreferencesBackend
import com.example.security.EncryptedPreferencesEditor
import com.example.security.EncryptedSettingsManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Verifies upgrading a real SQLite v7 database through [AppDatabase.MIGRATION_7_8_SUPERMEMORY_SYNC_OPS]
 * to Room schema v8 preserves all existing memories, journals, documents, provenance, quarantine
 * states, Supermemory associations, and Discord settings without data loss.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoomMigration7To8UpgradeTest {

    @Test
    fun migration7To8PreservesAllDataAndDiscordSettings() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_v7_to_v8_${System.nanoTime()}.db"
        val dbFile: File = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        // 1. Seed a real SQLite v7 schema matching AppDatabase v7 (before supermemory_sync_ops).
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { sqlDb ->
            sqlDb.execSQL(
                """
                CREATE TABLE `chat_messages` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `role` TEXT NOT NULL,
                    `content` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            sqlDb.execSQL(
                """
                CREATE TABLE `memories` (
                    `id` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `body` TEXT NOT NULL,
                    `tags` TEXT NOT NULL,
                    `pinned` INTEGER NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    `provenance` TEXT NOT NULL,
                    `is_quarantined` INTEGER NOT NULL,
                    `quarantined_at` INTEGER,
                    `quarantine_reason` TEXT,
                    `supermemory_id` TEXT,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            sqlDb.execSQL(
                """
                CREATE TABLE `journal_entries` (
                    `date` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `body` TEXT NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    `provenance` TEXT NOT NULL,
                    `is_quarantined` INTEGER NOT NULL,
                    `quarantined_at` INTEGER,
                    `quarantine_reason` TEXT,
                    `supermemory_id` TEXT,
                    PRIMARY KEY(`date`)
                )
                """.trimIndent()
            )
            sqlDb.execSQL(
                """
                CREATE TABLE `documents` (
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
                    `provenance` TEXT NOT NULL,
                    `is_quarantined` INTEGER NOT NULL,
                    `quarantined_at` INTEGER,
                    `quarantine_reason` TEXT,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            sqlDb.execSQL(
                """
                CREATE TABLE `diagnostic_logs` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `timestamp` INTEGER NOT NULL,
                    `action` TEXT NOT NULL,
                    `ok` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            sqlDb.execSQL(
                """
                CREATE TABLE `memory_review_history` (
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
            sqlDb.execSQL("CREATE INDEX `index_memory_review_history_batch_id` ON `memory_review_history` (`batch_id`)")
            sqlDb.execSQL("CREATE INDEX `index_memory_review_history_record_id` ON `memory_review_history` (`record_id`)")
            sqlDb.execSQL("CREATE INDEX `index_memory_review_history_timestamp_ms` ON `memory_review_history` (`timestamp_ms`)")
            sqlDb.execSQL(
                """
                CREATE TABLE `notebooks` (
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
            sqlDb.execSQL(
                """
                CREATE TABLE `notebook_sources` (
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
            sqlDb.execSQL("CREATE INDEX `index_notebook_sources_notebookId` ON `notebook_sources` (`notebookId`)")
            sqlDb.execSQL(
                """
                CREATE TABLE `notebook_notes` (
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
            sqlDb.execSQL("CREATE INDEX `index_notebook_notes_notebookId` ON `notebook_notes` (`notebookId`)")
            sqlDb.execSQL(
                """
                CREATE TABLE `retrieval_manifest` (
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
                    `budget_exceeded` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            sqlDb.execSQL("CREATE INDEX `index_retrieval_manifest_timestamp_ms` ON `retrieval_manifest` (`timestamp_ms`)")
            sqlDb.execSQL(
                """
                CREATE TABLE `audit_meta` (
                    `id` INTEGER NOT NULL,
                    `retrieval_manifest_archived_count` INTEGER NOT NULL,
                    `retrieval_manifest_archive_failures` INTEGER NOT NULL,
                    `retrieval_manifest_unarchived_evictions` INTEGER NOT NULL,
                    `diagnostic_logs_archived_count` INTEGER NOT NULL,
                    `diagnostic_logs_archive_failures` INTEGER NOT NULL,
                    `diagnostic_logs_evicted_count` INTEGER NOT NULL,
                    `archive_warning_flag` INTEGER NOT NULL,
                    `updated_at_ms` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            sqlDb.execSQL(
                """
                CREATE TABLE `fibonacci_memory_state` (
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

            // Seed representative v7 rows: verified + linked, quarantined + hold reason, legacy unreviewed
            sqlDb.execSQL(
                """
                INSERT INTO `memories` VALUES (
                    'mem-verified-1', 'Core Anchor', 'Verified anchor content', 'core, identity',
                    1, 1000, 2000, 'VERIFIED', 0, NULL, NULL, 'mama-mem-mem-verified-1'
                )
                """.trimIndent()
            )
            sqlDb.execSQL(
                """
                INSERT INTO `memories` VALUES (
                    'mem-quarantined-1', 'Held Note', 'Unverified claim on hold', 'external',
                    0, 1100, 2100, 'LORE', 1, 2050, 'Owner quarantine hold', 'sm-cloud-hold-99'
                )
                """.trimIndent()
            )
            sqlDb.execSQL(
                """
                INSERT INTO `journal_entries` VALUES (
                    '2026-12-30', 'Porch Talk', 'Preserved journal entry', 3000,
                    'VERIFIED', 0, NULL, NULL, 'mama-journal-2026-12-30'
                )
                """.trimIndent()
            )
            sqlDb.execSQL(
                """
                INSERT INTO `journal_entries` VALUES (
                    '2026-12-31', 'Held Draft', 'Quarantined journal entry', 3100,
                    'PRESENTED_UNVERIFIED', 1, 3090, 'Needs owner review', NULL
                )
                """.trimIndent()
            )
            sqlDb.execSQL(
                """
                INSERT INTO `documents` VALUES (
                    'doc-1', 'spec.txt', 'text/plain', 'TEXT', 12, 'doc note', 'spec',
                    'spec content', 'doc-1.txt', 1200, 2200, 'VERIFIED', 0, NULL, NULL
                )
                """.trimIndent()
            )
            sqlDb.execSQL(
                "INSERT INTO `audit_meta` VALUES (1, 10, 0, 0, 20, 0, 20, 0, 4000)"
            )
            sqlDb.version = 7
        }

        // Seed legacy Discord SharedPreferences to verify upgrade migrates/preserves them
        context.getSharedPreferences("discord_conversation_rooms", Context.MODE_PRIVATE).edit()
            .putString("general", "111111111111111111")
            .putString("partner", "222222222222222222")
            .putString("tara", "333333333333333333")
            .putString("excluded", "444444444444444444")
            .commit()
        context.getSharedPreferences("transcript_policy", Context.MODE_PRIVATE).edit()
            .putString("core", "555555555555555555")
            .putString("partner", "222222222222222222")
            .putString("guests", "333333333333333333:666666666666666666")
            .commit()

        // 2. Open with Room v8 + MIGRATION_7_8_SUPERMEMORY_SYNC_OPS (NO destructive upgrade fallback!)
        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(AppDatabase.MIGRATION_7_8_SUPERMEMORY_SYNC_OPS)
            .fallbackToDestructiveMigrationOnDowngrade(true)
            .allowMainThreadQueries()
            .build()

        try {
            // Verify memories, provenance, quarantine, and supermemory_id survived intact
            val verified = db.memoryDao().findById("mem-verified-1")!!
            assertEquals("Core Anchor", verified.title)
            assertEquals(Provenance.VERIFIED.name, verified.provenance)
            assertFalse(verified.isQuarantined)
            assertNull(verified.quarantinedAt)
            assertEquals("mama-mem-mem-verified-1", verified.supermemoryId)
            assertTrue(verified.pinned)

            val quarantined = db.memoryDao().findById("mem-quarantined-1")!!
            assertEquals(Provenance.LORE.name, quarantined.provenance)
            assertTrue(quarantined.isQuarantined)
            assertEquals(2050L, quarantined.quarantinedAt)
            assertEquals("Owner quarantine hold", quarantined.quarantineReason)
            assertEquals("sm-cloud-hold-99", quarantined.supermemoryId)

            // Verify journals survived intact with provenance, quarantine, and supermemory_id
            val jVerified = db.journalDao().find("2026-12-30")!!
            assertEquals(Provenance.VERIFIED.name, jVerified.provenance)
            assertFalse(jVerified.isQuarantined)
            assertEquals("mama-journal-2026-12-30", jVerified.supermemoryId)

            val jHeld = db.journalDao().find("2026-12-31")!!
            assertEquals(Provenance.PRESENTED_UNVERIFIED.name, jHeld.provenance)
            assertTrue(jHeld.isQuarantined)
            assertEquals(3090L, jHeld.quarantinedAt)
            assertEquals("Needs owner review", jHeld.quarantineReason)
            assertNull(jHeld.supermemoryId)

            // Verify document & audit_meta survived
            val doc = db.documentDao().findById("doc-1")!!
            assertEquals(Provenance.VERIFIED.name, doc.provenance)
            assertFalse(doc.isQuarantined)
            assertEquals(10L, db.auditMetaDao().get()!!.retrievalManifestArchivedCount)

            // Verify new v8 supermemory_sync_ops table is live and supports STATUS_SUPERSEDED
            db.supermemorySyncOpDao().upsert(
                SupermemorySyncOpEntity(
                    id = "DELETE:mama-mem-mem-verified-1",
                    recordType = "MEMORY",
                    recordId = "mem-verified-1",
                    cloudDocumentId = "mama-mem-mem-verified-1",
                    containerTag = "darren-sage",
                    operation = "DELETE",
                    status = SupermemorySyncOpEntity.STATUS_SUPERSEDED,
                    retryCount = 0,
                    lastError = "LOCAL_EXISTS",
                    updatedAtMs = 5000L,
                )
            )
            assertEquals(1, db.supermemorySyncOpDao().countByStatus(SupermemorySyncOpEntity.STATUS_SUPERSEDED))
            assertEquals(0, db.supermemorySyncOpDao().getAllActiveOnce().size)

            // Verify Discord settings migration/preservation into encrypted settings
            val settingsManager = EncryptedSettingsManager(InMemoryBackend())
            val rooms = conversationRooms(context, settingsManagerOverride = settingsManager)
            assertEquals(
                ConversationRooms(
                    general = "111111111111111111",
                    partner = "222222222222222222",
                    tara = "333333333333333333",
                    excluded = "444444444444444444",
                ),
                rooms,
            )
            assertEquals("111111111111111111", settingsManager.current().discordGeneralChannelId)
            val policy = transcriptPolicySnapshot(context, settingsManagerOverride = settingsManager)
            assertEquals(
                Triple("555555555555555555", "222222222222222222", "333333333333333333:666666666666666666"),
                policy,
            )
            assertEquals("555555555555555555", settingsManager.current().transcriptPolicyCore)
        } finally {
            db.close()
            dbFile.delete()
        }
    }

    private class InMemoryBackend : EncryptedPreferencesBackend {
        private val store = mutableMapOf<String, Any>()
        override fun getString(key: String, defaultValue: String): String =
            store[key] as? String ?: defaultValue
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            store[key] as? Boolean ?: defaultValue
        override fun getInt(key: String, defaultValue: Int): Int =
            store[key] as? Int ?: defaultValue
        override fun editAll(block: EncryptedPreferencesEditor.() -> Unit) {
            val puts = mutableMapOf<String, Any>()
            val removals = mutableSetOf<String>()
            val editor = object : EncryptedPreferencesEditor {
                override fun putString(key: String, value: String) { puts[key] = value; removals.remove(key) }
                override fun putBoolean(key: String, value: Boolean) { puts[key] = value; removals.remove(key) }
                override fun putInt(key: String, value: Int) { puts[key] = value; removals.remove(key) }
                override fun remove(key: String) { removals.add(key); puts.remove(key) }
            }
            editor.block()
            removals.forEach { store.remove(it) }
            store.putAll(puts)
        }
        override fun clearAll() = store.clear()
    }
}
