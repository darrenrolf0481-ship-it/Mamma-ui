package com.example

import com.example.ui.SensorRuntimeState
import com.example.sensors.CameraSnapshotResult
import com.example.data.TransientLocation
import com.example.data.backup.BackupSerializer
import com.example.data.backup.ParsedBackup
import com.example.data.backup.planRestore
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity
import com.example.data.validateJournalChange
import com.example.discord.DiscordBridgeConfig
import com.example.discord.DiscordBridgePolicy
import com.example.discord.DiscordGateDecision
import com.example.discord.DiscordIncomingMessage
import com.example.sensors.CoarseLocationSnapshot
import com.example.ui.SettingsDrafts
import org.junit.Assert.*
import org.junit.Test

class RegressionTest {
    @Test fun avatarPromptLeavesBothPendingAttachmentsAlone() {
        val camera = CameraSnapshotResult(byteArrayOf(1, 2), 1, 2, "lens")
        val fix = CoarseLocationSnapshot(1.50, 2.25, "network")
        val state = SensorRuntimeState(pendingLocation = fix, pendingCameraSnapshot = camera)
        assertEquals(null to null, state.attachmentsForSend(fromComposer = false))
        assertEquals(camera to fix, state.attachmentsForSend(fromComposer = true))
    }

    private val note = MemoryEntity("abc", "Name", "Details", "", false, 1, 20)
    private val day = JournalEntryEntity("2026-12-01", "Morning", "Text", 20)

    @Test fun newerAndEqualLocalRecordsWinEvenWithRepeatedKeys() {
        val bundle = ParsedBackup(
            listOf(note.copy(updatedAt = 1), note.copy(body = "duplicate")),
            listOf(day.copy(updatedAt = 30), day.copy(updatedAt = 5)), "time"
        )
        val plan = bundle.planRestore(listOf(note), listOf(day))
        assertTrue(plan.memories.isEmpty())
        assertEquals(30L, plan.journals.single().updatedAt)
        assertEquals(1, plan.replacements)
        assertEquals(3, plan.skipped)
        assertNotEquals(plan, bundle.planRestore(listOf(note), listOf(day.copy(updatedAt = 25))))
    }

    @Test fun multipartBackupRestoresUtf8RecordsExactlyOnce() {
        val notes = List(12) { note.copy(id = it.toString(), body = "🌱".repeat(100)) }
        val parts = BackupSerializer.exportParts(notes, listOf(day), limit = 1200)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.toByteArray().size <= 1200 })
        val bundles = parts.map { BackupSerializer.importFromJson(it).getOrThrow() }
        assertEquals(notes, bundles.flatMap { it.memories })
        assertEquals(listOf(day), bundles.flatMap { it.journalEntries })
    }

    @Test fun movingAnEntryRejectsOccupiedDaysAndStaleEdits() {
        val other = day.copy(date = "2026-12-02")
        assertThrows(IllegalStateException::class.java) { validateJournalChange(day, day, other.date, other) }
        assertThrows(IllegalStateException::class.java) { validateJournalChange(null, null, day.date, day) }
        assertThrows(IllegalStateException::class.java) { validateJournalChange(day, null, day.date, null) }
        validateJournalChange(day, day, other.date, null)
        validateJournalChange(day, day, day.date, day)
    }

    @Test fun sensorEchoIsRedactedForOneRequest() {
        val location = TransientLocation()
        val summary = location.attach(CoarseLocationSnapshot(15.25, -25.35, "network"))
        assertTrue(summary.contains("15.25, -25.35"))
        assertFalse(location.redact(summary).contains("15.25"))
        assertFalse(location.redact(summary).contains("-25.35"))
        assertEquals(summary, TransientLocation().redact(summary))
    }

    @Test fun accessRefreshDropsOldChannelAndPreservesBotIdentity() {
        val policy = DiscordBridgePolicy(DiscordBridgeConfig("owner", setOf("self"), "old", "self"))
        policy.refreshAccess(DiscordBridgeConfig("owner", setOf("self"), "new"))
        val message = DiscordIncomingMessage("old", "guild", "owner", "hello")
        assertTrue(policy.evaluateIncoming(message) is DiscordGateDecision.Ignore)
        assertTrue(policy.evaluateIncoming(message.copy(channelId = "new")) is DiscordGateDecision.ObserveOnly)
        assertTrue(
            policy.evaluateIncoming(message.copy(channelId = "new", mentionedUserIds = setOf("self")))
                is DiscordGateDecision.Allow
        )
        assertTrue(policy.evaluateIncoming(message.copy(channelId = "new", authorId = "self")) is DiscordGateDecision.Ignore)
    }

    @Test fun draftsSurviveUnrelatedSavesAndClearSecrets() {
        val drafts = SettingsDrafts()
        drafts.field("llmModelId", "model").value = "draft"
        drafts.field("llmApiKey", "").value = "temporary"
        drafts.field("discordEnabled", false).value = true
        drafts.clearSecrets()
        assertEquals("draft", drafts.field("llmModelId", "model").value)
        assertEquals("", drafts.field("llmApiKey", "").value)
        assertEquals("saved", drafts.field("llmModelId", "saved").value)
    }
}
