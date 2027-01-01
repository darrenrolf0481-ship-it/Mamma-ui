package com.example

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.room.DatabaseConfiguration
import androidx.room.InvalidationTracker
import com.example.data.CompanionRepository
import com.example.data.backup.SafBackupManager
import com.example.data.local.AppDatabase
import com.example.data.local.AuditMetaDao
import com.example.data.local.AuditMetaEntity
import com.example.data.local.ChatMessageDao
import com.example.data.local.ChatMessageEntity
import com.example.data.local.DiagnosticLogDao
import com.example.data.local.DiagnosticLogEntity
import com.example.data.local.DocumentContextSummary
import com.example.data.local.DocumentDao
import com.example.data.local.DocumentEntity
import com.example.data.local.FibonacciMemoryScheduler
import com.example.data.local.FibonacciMemoryStateDao
import com.example.data.local.FibonacciMemoryStateEntity
import com.example.data.local.JournalDao
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryAuditProjection
import com.example.data.local.MemoryDao
import com.example.data.local.MemoryEntity
import com.example.data.local.MemoryReviewHistoryDao
import com.example.data.local.MemoryReviewHistoryEntity
import com.example.data.local.NotebookDao
import com.example.data.local.NotebookEntity
import com.example.data.local.NotebookNoteEntity
import com.example.data.local.NotebookSourceEntity
import com.example.data.local.Provenance
import com.example.data.local.RetrievalManifestDao
import com.example.data.local.RetrievalManifestEntity
import com.example.data.local.RetrievalPolicy
import com.example.data.local.RetrievalState
import com.example.data.local.SecurityContextPolicy
import com.example.data.local.SupermemorySyncOpDao
import com.example.data.local.SupermemorySyncOpEntity
import com.example.data.network.ChatCompletionGateway
import com.example.data.network.LlmClient
import com.example.data.network.LlmTurnResponse
import com.example.data.network.OpenAiChatMessage
import com.example.data.network.OpenAiToolDefinition
import com.example.discord.ConversationRooms
import com.example.discord.DiscordBridgeStateHolder
import com.example.discord.GeneralTurns
import com.example.discord.RoomAction
import com.example.discord.conversationRooms
import com.example.discord.transcriptPolicySnapshot
import com.example.security.AppSettings
import com.example.security.DiagnosticAction
import com.example.security.EncryptedPreferencesBackend
import com.example.security.EncryptedPreferencesEditor
import com.example.security.EncryptedSettingsManager
import com.example.sensors.PhoneSensorsManager
import com.example.tools.SupermemoryClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class MemoryAndDiscordRepairRegressionTest {

    // -------------------------------------------------------------------------
    // 1. Restored Discord settings consolidation, encrypted migration,
    //    room validation, routing reason codes, and metadata-only diagnostics
    // -------------------------------------------------------------------------

    @Test
    fun encryptedSettingsPersistConsolidatedDiscordRoomsAndTranscriptPolicy() {
        val manager = EncryptedSettingsManager(FakeEncryptedBackend())
        val saved = AppSettings(
            discordGeneralChannelId = "100000000000000001",
            discordPartnerBotId = "100000000000000002",
            discordTaraChannelId = "100000000000000003",
            discordExcludedChannelId = "100000000000000004",
            transcriptPolicyCore = "200000000000000001",
            transcriptPolicyPartner = "100000000000000002",
            transcriptPolicyGuests = "100000000000000003:300000000000000001",
            retrievalState = RetrievalState.SENTINEL,
        )
        manager.save(saved)

        val reloaded = EncryptedSettingsManager(managerBackend(manager)).current()
        assertEquals("100000000000000001", reloaded.discordGeneralChannelId)
        assertEquals("100000000000000002", reloaded.discordPartnerBotId)
        assertEquals("100000000000000003", reloaded.discordTaraChannelId)
        assertEquals("100000000000000004", reloaded.discordExcludedChannelId)
        assertEquals("200000000000000001", reloaded.transcriptPolicyCore)
        assertEquals("100000000000000002", reloaded.transcriptPolicyPartner)
        assertEquals("100000000000000003:300000000000000001", reloaded.transcriptPolicyGuests)
        assertEquals(RetrievalState.SENTINEL, reloaded.retrievalState)
    }

    @Test
    fun legacyConversationRoomsAndTranscriptPrefsMigrateOnceIntoEncryptedSettings() {
        val prefsMap = mutableMapOf<String, InMemorySharedPrefs>()
        val ctx = FakePrefsContext(prefsMap)
        prefsMap.getOrPut("discord_conversation_rooms") { InMemorySharedPrefs() }.edit()
            .putString("general", "111111111111111111")
            .putString("partner", "222222222222222222")
            .putString("tara", "333333333333333333")
            .putString("excluded", "444444444444444444")
            .apply()
        prefsMap.getOrPut("transcript_policy") { InMemorySharedPrefs() }.edit()
            .putString("core", "555555555555555555")
            .putString("partner", "222222222222222222")
            .putString("guests", "333333333333333333:666666666666666666")
            .apply()

        val manager = EncryptedSettingsManager(FakeEncryptedBackend())
        val migratedRooms = conversationRooms(ctx, settingsManagerOverride = manager)
        assertEquals(
            ConversationRooms(
                general = "111111111111111111",
                partner = "222222222222222222",
                tara = "333333333333333333",
                excluded = "444444444444444444",
            ),
            migratedRooms,
        )
        assertEquals("111111111111111111", manager.current().discordGeneralChannelId)
        assertEquals("444444444444444444", manager.current().discordExcludedChannelId)

        val migratedTranscript = transcriptPolicySnapshot(ctx, settingsManagerOverride = manager)
        assertEquals(
            Triple("555555555555555555", "222222222222222222", "333333333333333333:666666666666666666"),
            migratedTranscript,
        )
        assertEquals("555555555555555555", manager.current().transcriptPolicyCore)

        // Mutating legacy prefs afterward must NOT override authoritative encrypted settings.
        prefsMap.getValue("discord_conversation_rooms").edit()
            .putString("general", "999999999999999999")
            .apply()
        assertEquals(
            "111111111111111111",
            conversationRooms(ctx, settingsManagerOverride = manager)?.general,
        )
    }

    @Test
    fun saveSettingsValidatesConversationRoomsAndTranscriptPolicy() = runTest {
        val harness = RepoHarness()

        // Duplicate / incomplete conversation rooms must be rejected
        val badRooms = AppSettings(
            discordGeneralChannelId = "111111111111111111",
            discordPartnerBotId = "222222222222222222",
            discordTaraChannelId = "111111111111111111", // duplicate of general
            discordExcludedChannelId = "444444444444444444",
        )
        assertTrue(harness.repository.saveSettings(badRooms).isFailure)

        // Half-configured private team transcript scope must be rejected
        val halfTeam = AppSettings(
            transcriptPolicyCore = "555555555555555555",
            transcriptPolicyPartner = "",
        )
        assertTrue(harness.repository.saveSettings(halfTeam).isFailure)

        // Guest scope colliding with team core channel must be rejected
        val collidingGuest = AppSettings(
            transcriptPolicyCore = "555555555555555555",
            transcriptPolicyPartner = "222222222222222222",
            transcriptPolicyGuests = "555555555555555555:666666666666666666",
        )
        assertTrue(harness.repository.saveSettings(collidingGuest).isFailure)

        // Valid 4 distinct rooms + valid transcript policy succeeds
        val valid = AppSettings(
            discordGeneralChannelId = "111111111111111111",
            discordPartnerBotId = "222222222222222222",
            discordTaraChannelId = "333333333333333333",
            discordExcludedChannelId = "444444444444444444",
            transcriptPolicyCore = "555555555555555555",
            transcriptPolicyPartner = "222222222222222222",
            transcriptPolicyGuests = "333333333333333333:666666666666666666",
        )
        assertTrue(harness.repository.saveSettings(valid).isSuccess)
    }

    @Test
    fun generalTurnsReasonCodesAndBridgeDiagnosticsStayMetadataOnly() {
        val rooms = ConversationRooms(
            general = "100000000000000001",
            partner = "100000000000000005",
            tara = "100000000000000002",
            excluded = "100000000000000003",
        )
        val turns = GeneralTurns(mama = true)
        val mama = "100000000000000004"
        val owner = "100000000000000006"
        val guest = "100000000000000007"

        val unmentionedTara = turns.route(
            rooms = rooms, own = mama, owner = owner, channel = rooms.tara,
            author = guest, bot = false, dm = false, hook = false, thread = false,
            mentions = emptySet(), replyTo = null, id = "m1", text = "hello", attached = false,
        )
        assertEquals(RoomAction.IGNORE, unmentionedTara.action)
        assertEquals("tara_not_mentioned", unmentionedTara.reason)

        val ownerLead = turns.route(
            rooms = rooms, own = mama, owner = owner, channel = rooms.general,
            author = owner, bot = false, dm = false, hook = false, thread = false,
            mentions = setOf(mama), replyTo = null, id = "m2", text = "start round", attached = false,
        )
        assertEquals(RoomAction.OWNER, ownerLead.action)
        assertEquals("general_owner_lead", ownerLead.reason)
        assertEquals(5, turns.turnsRemaining())

        DiscordBridgeStateHolder.clearDiagnostics()
        repeat(130) { idx ->
            DiscordBridgeStateHolder.record(
                stage = "ROUTE",
                outcome = "OWNER_ALLOW",
                channelId = rooms.general,
                speakerId = owner,
                isDm = false,
                detail = "rem=5 reason=${ownerLead.reason} idx=$idx " + "x".repeat(100),
            )
        }
        val diagnostics = DiscordBridgeStateHolder.diagnostics.value
        assertEquals(120, diagnostics.size)
        assertEquals("…0001", diagnostics.first().channelTag)
        assertEquals("…0006", diagnostics.first().speakerTag)
        assertTrue(diagnostics.first().detail.length <= 80)
        assertFalse(diagnostics.first().toString().contains(rooms.general))
        assertFalse(diagnostics.first().toString().contains(owner))
        DiscordBridgeStateHolder.clearDiagnostics()
    }

    // -------------------------------------------------------------------------
    // 2. Defect 1 — Ambiguous Supermemory deletion responses never confirmed
    // -------------------------------------------------------------------------

    @Test
    fun ambiguousSupermemoryDeleteResponsesAreNeverMarkedConfirmedOrSucceeded() = runTest {
        val ambiguousPayloads = listOf(
            "",
            "   ",
            "<html>200 OK</html>",
            "[]",
            "null",
            "{}",
            """{"ok":true}""",
            """{"status":"accepted","count":2}""",
            """{"status":"queued","count":2}""",
            """{"pending":true,"count":2}""",
            """{"count":0}""",
            """{"count":1}""", // 2 IDs requested, count=1 without attributed error -> ambiguous!
            """{"count":3}""", // count exceeds requested IDs -> ambiguous!
            """{"count":1,"errors":[{"error":"timeout_without_id"}]}""", // unattributed error -> ambiguous!
            """{"data":{"status":"pending"}}""",
            """{"data":[]}""",
            """{"count":2,"data":{"count":1}}""", // conflicting envelope count -> ambiguous!
            """{"deleted_ids":["mama-mem-a"],"count":2}""", // count disagrees with deleted_ids -> ambiguous!
        )

        for (payload in ambiguousPayloads) {
            val client = supermemoryWithBody(payload)
            val outcome = client.deleteDocumentsDetailed(
                documentIds = listOf("mama-mem-a", "mama-mem-b"),
                apiKey = "sm_test_key_123456",
                containerTag = "darren-sage",
            ).getOrThrow()

            assertTrue(
                "Expected confirmedIds to be empty for ambiguous payload: $payload",
                outcome.confirmedIds.isEmpty(),
            )
            assertFalse(
                "Expected isFullyConfirmed=false for ambiguous payload: $payload",
                outcome.isFullyConfirmed,
            )
            assertTrue(outcome.hasFailures)

            val simple = client.deleteDocuments(
                documentIds = listOf("mama-mem-a", "mama-mem-b"),
                apiKey = "sm_test_key_123456",
                containerTag = "darren-sage",
            )
            assertTrue("deleteDocuments must fail on ambiguous payload: $payload", simple.isFailure)
        }

        // End-to-end repository check: deleting a linked memory when Supermemory returns an
        // ambiguous empty-200 or count-0 response must record STATUS_FAILED, never STATUS_SUCCEEDED.
        val harness = RepoHarness(supermemoryClient = supermemoryWithBody("{}"))
        harness.settingsManager.save(
            AppSettings(
                supermemoryEnabled = true,
                supermemoryApiKey = "sm_test_key_123456",
                supermemoryContainerTag = "darren-sage",
            )
        )
        harness.db.memoryDaoImpl.upsert(
            MemoryEntity(
                id = "mem-amb",
                title = "Mirrored note",
                body = "Synthetic body",
                tags = "test",
                createdAt = 10L,
                updatedAt = 10L,
                provenance = Provenance.VERIFIED.name,
                supermemoryId = "mama-mem-mem-amb",
            )
        )

        harness.repository.deleteMemory("mem-amb")

        val ops = harness.db.syncOpDaoImpl.getAllOnce()
        assertEquals(1, ops.size)
        assertEquals(SupermemorySyncOpEntity.STATUS_FAILED, ops.single().status)
        assertNotNull(ops.single().lastError)
        assertTrue(
            harness.db.diagnosticDaoImpl.entries.any {
                it.action == DiagnosticAction.SUPERMEMORY_CALL.code && !it.ok
            }
        )
    }

    // -------------------------------------------------------------------------
    // 3. Defect 2 — Pending deletion reconciliation protects live records
    // -------------------------------------------------------------------------

    @Test
    fun pendingDeleteReconciliationProtectsRestoredAndRecreatedLiveRecords() = runTest {
        val deletedInCloudRequests = mutableListOf<String>()
        val recordingSupermemory = SupermemoryClient(
            clientOverride = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val reqBody = okio.Buffer().also { chain.request().body?.writeTo(it) }.readUtf8()
                    deletedInCloudRequests += reqBody
                    // Only 1 genuinely deleted document should be sent in this request
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"count":1}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()
        )

        val harness = RepoHarness(supermemoryClient = recordingSupermemory)
        // Start with Supermemory disabled so local deletes queue PENDING tombstones
        harness.settingsManager.save(
            AppSettings(
                supermemoryEnabled = false,
                supermemoryApiKey = "sm_test_key_123456",
                supermemoryContainerTag = "darren-sage",
            )
        )

        val restoredMem = MemoryEntity(
            id = "mem-restored",
            title = "Restored Memory",
            body = "Restored from backup",
            tags = "core",
            createdAt = 100L,
            updatedAt = 100L,
            provenance = Provenance.VERIFIED.name,
            supermemoryId = "mama-mem-mem-restored",
        )
        val recreatedByCloudLinkMem = MemoryEntity(
            id = "mem-old-id",
            title = "Custom Cloud ID Memory",
            body = "Linked to custom server ID",
            tags = "notes",
            createdAt = 110L,
            updatedAt = 110L,
            provenance = Provenance.VERIFIED.name,
            supermemoryId = "sm-server-assigned-777",
        )
        val recreatedJournal = JournalEntryEntity(
            date = "2026-12-30",
            title = "Evening Journal",
            body = "Original journal",
            updatedAt = 120L,
            provenance = Provenance.VERIFIED.name,
            supermemoryId = "mama-journal-2026-12-30",
        )
        val genuinelyDeletedMem = MemoryEntity(
            id = "mem-gone",
            title = "Truly Deleted",
            body = "Should be removed from cloud",
            tags = "temp",
            createdAt = 130L,
            updatedAt = 130L,
            provenance = Provenance.VERIFIED.name,
            supermemoryId = "mama-mem-mem-gone",
        )

        harness.db.memoryDaoImpl.upsertAll(listOf(restoredMem, recreatedByCloudLinkMem, genuinelyDeletedMem))
        harness.db.journalDaoImpl.upsert(recreatedJournal)

        // Delete all 4 while Supermemory sync is disabled -> creates 4 PENDING tombstones
        harness.repository.deleteMemory(restoredMem.id)
        harness.repository.deleteMemory(recreatedByCloudLinkMem.id)
        harness.repository.deleteJournalEntry(recreatedJournal.date)
        harness.repository.deleteMemory(genuinelyDeletedMem.id)
        assertEquals(4, harness.db.syncOpDaoImpl.getPendingOrFailed(20).size)

        // 1) Simulate a v1 backup restore of mem-restored (even if supermemoryId is null on restore)
        harness.db.memoryDaoImpl.upsert(restoredMem.copy(supermemoryId = null, updatedAt = 200L))
        // 2) Simulate a live row holding the same supermemoryId ("sm-server-assigned-777") under a new local ID
        harness.db.memoryDaoImpl.upsert(
            recreatedByCloudLinkMem.copy(id = "mem-new-local-id", updatedAt = 210L)
        )
        // 3) Recreate journal for 2026-12-30 with null supermemoryId (simulating fresh write/restore)
        //    so deterministic ID protection (`mama-journal-2026-12-30`) must fire during reconciliation.
        harness.db.journalDaoImpl.upsert(
            JournalEntryEntity(
                date = "2026-12-30",
                title = "Recreated Reflection",
                body = "Fresh entry on same date",
                updatedAt = 220L,
                provenance = Provenance.PRESENTED_UNVERIFIED.name,
                supermemoryId = null,
            )
        )

        // Re-enable Supermemory and run pending deletion reconciliation
        harness.settingsManager.save(
            AppSettings(
                supermemoryEnabled = true,
                supermemoryApiKey = "sm_test_key_123456",
                supermemoryContainerTag = "darren-sage",
            )
        )
        val summary = harness.repository.reconcilePendingSupermemoryOps(maxOps = 20)

        // Only the 1 genuinely deleted record may be sent to Supermemory DELETE
        assertEquals(1, summary.attempted)
        assertEquals(1, summary.succeeded)
        assertEquals(0, summary.failed)
        assertEquals(0, summary.pendingRemaining)
        assertEquals(1, deletedInCloudRequests.size)
        val sentBody = deletedInCloudRequests.single()
        assertTrue(sentBody.contains("mama-mem-mem-gone"))
        assertFalse(sentBody.contains("mama-mem-mem-restored"))
        assertFalse(sentBody.contains("sm-server-assigned-777"))
        assertFalse(sentBody.contains("mama-journal-2026-12-30"))

        val opsById = harness.db.syncOpDaoImpl.getAllOnce().associateBy { it.cloudDocumentId }
        assertEquals(SupermemorySyncOpEntity.STATUS_SUPERSEDED, opsById.getValue("mama-mem-mem-restored").status)
        assertEquals("LOCAL_EXISTS", opsById.getValue("mama-mem-mem-restored").lastError)
        assertEquals(SupermemorySyncOpEntity.STATUS_SUPERSEDED, opsById.getValue("sm-server-assigned-777").status)
        assertEquals(SupermemorySyncOpEntity.STATUS_SUPERSEDED, opsById.getValue("mama-journal-2026-12-30").status)
        assertEquals(SupermemorySyncOpEntity.STATUS_SUCCEEDED, opsById.getValue("mama-mem-mem-gone").status)
    }

    // -------------------------------------------------------------------------
    // 4. Defect 3 — Retrieval manifests & Fibonacci accounting reflect only
    //    memories actually injected after 12,000-char prompt budget enforcement
    // -------------------------------------------------------------------------

    @Test
    fun retrievalManifestAndFibonacciAccountOnlyForPostBudgetInjectedMemories() = runTest {
        var capturedSystemPrompt = ""
        val fakeLlm = object : ChatCompletionGateway {
            override suspend fun sendChatCompletionTurn(
                endpointUrl: String,
                modelId: String,
                apiKey: String,
                messages: List<OpenAiChatMessage>,
                tools: List<OpenAiToolDefinition>,
                attachedImageJpeg: ByteArray?,
            ): Result<LlmTurnResponse> {
                capturedSystemPrompt = messages.firstOrNull { it.role == "system" }?.content.orEmpty()
                return Result.success(LlmTurnResponse(content = "Acknowledged."))
            }
        }

        val harness = RepoHarness(llmClient = fakeLlm)
        val settings = AppSettings(
            llmEndpointUrl = "https://openrouter.ai/api/v1/chat/completions",
            llmModelId = "test/model",
            llmApiKey = "sk-test-12345678",
            systemPrompt = "You are Mama Sage.",
            includeMemoryContext = true,
            includeJournalContext = true,
            fibonacciMemoryRankingEnabled = true,
            maxContextMemories = AppSettings.MAX_CONTEXT_MEMORIES, // 20
            retrievalState = RetrievalState.SPARK,
        )
        harness.settingsManager.save(settings)

        // Create 1 core-identity pinned memory + 19 matched memories (20 total = MAX_CONTEXT_MEMORIES,
        // each > 600 chars so formatted body + truncation marker > 14,000 chars total > 12,000 budget)
        // plus 1 journal entry and 1 document summary that should shed first.
        val canaryPrefix = "CANARY_VAULT_SECRET_"
        val coreMemory = MemoryEntity(
            id = "mama-core-persona-sage",
            title = "Core Identity Anchor",
            body = "Core identity verified anchor for quantum project.",
            tags = "core, identity",
            pinned = true,
            createdAt = 1L,
            updatedAt = 5_000L,
            provenance = Provenance.VERIFIED.name,
        )
        val matchedMemories = (1..19).map { idx ->
            val id = "mem-%02d".format(idx)
            MemoryEntity(
                id = id,
                title = "Quantum Spec $id",
                body = "${canaryPrefix}${id} quantum architecture detail " + "x".repeat(720),
                tags = "quantum, public",
                pinned = false,
                createdAt = idx.toLong(),
                updatedAt = (1_000 - idx).toLong(), // mem-01 newest (highest tie-break), mem-19 oldest (dropped first)
                provenance = Provenance.VERIFIED.name,
            )
        }
        harness.db.memoryDaoImpl.upsertAll(listOf(coreMemory) + matchedMemories)
        harness.db.journalDaoImpl.upsert(
            JournalEntryEntity(
                date = "2026-12-29",
                title = "Quantum Journal",
                body = "${canaryPrefix}JOURNAL " + "j".repeat(900),
                updatedAt = 100L,
                provenance = Provenance.VERIFIED.name,
            )
        )
        harness.db.documentDaoImpl.upsert(
            DocumentEntity(
                id = "doc-quantum-1",
                fileName = "quantum.pdf",
                mimeType = "application/pdf",
                category = "PDF",
                byteSize = 2048L,
                notes = "${canaryPrefix}DOC " + "d".repeat(200),
                storageFileName = "doc-quantum-1.pdf",
                createdAt = 50L,
                updatedAt = 50L,
                provenance = Provenance.VERIFIED.name,
            )
        )

        val reply = harness.repository.generateReplyForDiscordBridge(
            incomingText = "Explain the quantum architecture detail",
            isOwnerPrivate = true,
        )
        assertTrue(reply.isSuccess)
        assertTrue(capturedSystemPrompt.isNotEmpty())
        // Note: ToolCallingOrchestrator appends the active tools summary after buildLocalContextPrompt(),
        // so the 12,000-char budget check is verified on manifest.totalPromptChars below.

        // Core identity must remain protected and injected
        assertTrue(capturedSystemPrompt.contains("Core Identity Anchor"))

        // Determine exactly which memories appear in the final outbound system prompt
        val allCandidateIds = listOf(coreMemory.id) + matchedMemories.map { it.id }
        val actuallyInPrompt = allCandidateIds.filter { id ->
            if (id == coreMemory.id) capturedSystemPrompt.contains("Core Identity Anchor")
            else capturedSystemPrompt.contains("Quantum Spec $id")
        }.toSet()
        val droppedFromPrompt = allCandidateIds.filter { it !in actuallyInPrompt }.toSet()

        assertTrue("Some memories must fit in budget", actuallyInPrompt.isNotEmpty())
        assertTrue("Some memories must overflow the 12,000-char budget", droppedFromPrompt.isNotEmpty())
        // Lowest-priority tail items (e.g. mem-19) must drop before higher-priority items (e.g. mem-01)
        assertTrue("mem-01" in actuallyInPrompt)
        assertTrue("mem-19" in droppedFromPrompt)

        // Verify RetrievalManifestEntity matches post-budget reality
        val manifest = harness.db.manifestDaoImpl.getLatest(1).single()
        assertTrue(manifest.budgetExceeded)
        assertTrue(
            "Budgeted context prompt (${manifest.totalPromptChars}) must respect 12,000-char budget",
            manifest.totalPromptChars <= SecurityContextPolicy.PROMPT_CHAR_BUDGET_CHARS,
        )
        assertEquals(SecurityContextPolicy.PROMPT_CHAR_BUDGET_CHARS, manifest.promptCharBudget)
        assertTrue(
            "Outbound system prompt should contain the budgeted context prompt before tool summary",
            capturedSystemPrompt.length >= manifest.totalPromptChars,
        )

        for (injectedId in actuallyInPrompt) {
            assertTrue(
                "Injected memory $injectedId must appear in includedItemsJson",
                manifest.includedItemsJson.contains("\"id\":\"$injectedId\""),
            )
            assertFalse(
                "Injected memory $injectedId must NOT appear in overflowItemsJson",
                manifest.overflowItemsJson.contains("\"id\":\"$injectedId\""),
            )
        }
        for (overflowId in droppedFromPrompt) {
            assertFalse(
                "Budget-dropped memory $overflowId must NOT appear in includedItemsJson",
                manifest.includedItemsJson.contains("\"id\":\"$overflowId\""),
            )
            assertTrue(
                "Budget-dropped memory $overflowId must appear in overflowItemsJson with BUDGET_EXCEEDED",
                manifest.overflowItemsJson.contains("\"id\":\"$overflowId\"") &&
                    manifest.overflowItemsJson.contains("\"reason\":\"BUDGET_EXCEEDED\""),
            )
        }
        // Shed journal & document must also be recorded in overflowItemsJson
        assertTrue(manifest.overflowItemsJson.contains("\"id\":\"2026-12-29\""))
        assertTrue(manifest.overflowItemsJson.contains("\"id\":\"doc-quantum-1\""))

        // Privacy / canary invariant: zero raw memory/journal/doc body text in manifest JSON
        val fullManifestDump = manifest.toString()
        assertFalse(fullManifestDump.contains(canaryPrefix))

        // Verify Fibonacci accounting: ONLY actually injected memories advanced reviewCount
        val fibById = harness.db.fibDaoImpl.getAllOnce().associateBy { it.memoryId }
        assertEquals(actuallyInPrompt, fibById.keys)
        for (injectedId in actuallyInPrompt) {
            assertEquals(1, fibById.getValue(injectedId).reviewCount)
        }
        for (overflowId in droppedFromPrompt) {
            assertNull(
                "Overflow memory $overflowId must NOT receive Fibonacci MANIFEST_INCLUSION credit",
                fibById[overflowId],
            )
        }
    }

    @Test
    fun retrievalSelectionAndBudgetSplitAreDeterministicAcrossInputPermutations() {
        val candidates = (1..16).map { idx ->
            MemoryEntity(
                id = "det-%02d".format(idx),
                title = "Deterministic Item $idx",
                body = "shared deterministic signal " + "z".repeat(540),
                tags = if (idx == 1) "core, identity" else "signal",
                pinned = idx <= 3,
                createdAt = idx.toLong(),
                updatedAt = (500 + (idx % 5) * 10).toLong(), // intentional timestamp ties
                provenance = Provenance.VERIFIED.name,
            )
        }
        val fibStates = candidates.associate { it.id to FibonacciMemoryScheduler.initialState(it.id, 0L) }
        val settings = AppSettings(systemPrompt = "You are Mama Sage.")

        val forwardSelection = RetrievalPolicy.selectContextMemories(
            eligibleMemories = candidates,
            userPrompt = "shared deterministic signal",
            maxMemories = 16,
            state = RetrievalState.SENTINEL,
            useFibonacci = true,
            fibStates = fibStates,
            nowMs = 86_400_000L,
            isCoreIdentity = { "identity" in it.tags },
        )
        val reverseSelection = RetrievalPolicy.selectContextMemories(
            eligibleMemories = candidates.reversed(),
            userPrompt = "shared deterministic signal",
            maxMemories = 16,
            state = RetrievalState.SENTINEL,
            useFibonacci = true,
            fibStates = fibStates,
            nowMs = 86_400_000L,
            isCoreIdentity = { "identity" in it.tags },
        )

        assertEquals(
            forwardSelection.selectedAll.map { it.id },
            reverseSelection.selectedAll.map { it.id },
        )

        val forwardBudget = CompanionRepository.assembleBudgetedContextPrompt(
            currentSettings = settings,
            pinned = forwardSelection.pinned,
            recentLogs = forwardSelection.recentLogs,
            matched = forwardSelection.matched,
            supermemoryHits = emptyList(),
            eligibleDocuments = emptyList(),
            recentJournals = emptyList(),
            supermemoryReady = false,
            userPrompt = "shared deterministic signal",
            budgetChars = 6_000,
        )
        val reverseBudget = CompanionRepository.assembleBudgetedContextPrompt(
            currentSettings = settings,
            pinned = reverseSelection.pinned,
            recentLogs = reverseSelection.recentLogs,
            matched = reverseSelection.matched,
            supermemoryHits = emptyList(),
            eligibleDocuments = emptyList(),
            recentJournals = emptyList(),
            supermemoryReady = false,
            userPrompt = "shared deterministic signal",
            budgetChars = 6_000,
        )

        assertTrue(forwardBudget.budgetExceeded)
        assertTrue(forwardBudget.finalPromptChars <= 6_000)
        assertEquals(
            forwardBudget.injectedMemories.map { it.id },
            reverseBudget.injectedMemories.map { it.id },
        )
        assertEquals(
            forwardBudget.overflowMemories.map { it.id },
            reverseBudget.overflowMemories.map { it.id },
        )
        assertEquals(forwardBudget.promptText, reverseBudget.promptText)
    }

    // -------------------------------------------------------------------------
    // Test fakes & helpers (pure JVM, zero network, zero device/keystore touch)
    // -------------------------------------------------------------------------

    private fun supermemoryWithBody(rawBody: String, code: Int = 200): SupermemoryClient =
        SupermemoryClient(
            clientOverride = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message(if (code in 200..299) "OK" else "Error")
                        .body(rawBody.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()
        )

    private class RepoHarness(
        supermemoryClient: SupermemoryClient = SupermemoryClient(),
        llmClient: ChatCompletionGateway = LlmClient(),
    ) {
        private val backend = FakeEncryptedBackend()
        val settingsManager = EncryptedSettingsManager(backend)
        val db = FakeAppDatabase()
        private val dummyContext: Context = FakePrefsContext(mutableMapOf())
        val repository = CompanionRepository(
            database = db,
            settingsManager = settingsManager,
            safBackupManager = SafBackupManager(dummyContext),
            sensorsManager = PhoneSensorsManager(dummyContext),
            llmClient = llmClient,
            supermemoryClient = supermemoryClient,
            appContext = null,
        )
    }

    private fun managerBackend(manager: EncryptedSettingsManager): EncryptedPreferencesBackend {
        val field = EncryptedSettingsManager::class.java.getDeclaredField("backend")
        field.isAccessible = true
        return field.get(manager) as EncryptedPreferencesBackend
    }

    private class FakeEncryptedBackend : EncryptedPreferencesBackend {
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

    private class FakePrefsContext(
        private val prefsByName: MutableMap<String, InMemorySharedPrefs>,
    ) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            prefsByName.getOrPut(name) { InMemorySharedPrefs() }
    }

    private class InMemorySharedPrefs : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()
        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            if (data.containsKey(key)) data[key] as? String ?: defValue else defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            @Suppress("UNCHECKED_CAST") (data[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val staged = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false
            override fun putString(key: String, value: String?) = apply { staged[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { staged[key] = values }
            override fun putInt(key: String, value: Int) = apply { staged[key] = value }
            override fun putLong(key: String, value: Long) = apply { staged[key] = value }
            override fun putFloat(key: String, value: Float) = apply { staged[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { staged[key] = value }
            override fun remove(key: String) = apply { removals += key }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                staged.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
            }
        }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    private inline fun <reified T> unimplementedDao(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            error("Unexpected DAO call in test: ${T::class.java.simpleName}.${method.name}")
        } as T

    private class FakeAppDatabase : AppDatabase() {
        val memoryDaoImpl = FakeMemoryDao()
        val journalDaoImpl = FakeJournalDao()
        val documentDaoImpl = FakeDocumentDao()
        val diagnosticDaoImpl = FakeDiagnosticLogDao()
        val manifestDaoImpl = FakeRetrievalManifestDao()
        val auditMetaDaoImpl = FakeAuditMetaDao()
        val fibDaoImpl = FakeFibonacciDao()
        val syncOpDaoImpl = FakeSupermemorySyncOpDao()
        private val chatDaoImpl = FakeChatMessageDao()
        private val reviewHistoryDaoImpl = FakeReviewHistoryDao()
        private val notebookDaoImpl = FakeNotebookDao()

        override fun chatMessageDao(): ChatMessageDao = chatDaoImpl
        override fun memoryDao(): MemoryDao = memoryDaoImpl
        override fun journalDao(): JournalDao = journalDaoImpl
        override fun documentDao(): DocumentDao = documentDaoImpl
        override fun diagnosticLogDao(): DiagnosticLogDao = diagnosticDaoImpl
        override fun notebookDao(): NotebookDao = notebookDaoImpl
        override fun retrievalManifestDao(): RetrievalManifestDao = manifestDaoImpl
        override fun auditMetaDao(): AuditMetaDao = auditMetaDaoImpl
        override fun memoryReviewHistoryDao(): MemoryReviewHistoryDao = reviewHistoryDaoImpl
        override fun fibonacciMemoryStateDao(): FibonacciMemoryStateDao = fibDaoImpl
        override fun supermemorySyncOpDao(): SupermemorySyncOpDao = syncOpDaoImpl

        override fun createOpenHelper(config: DatabaseConfiguration): SupportSQLiteOpenHelper =
            Proxy.newProxyInstance(
                SupportSQLiteOpenHelper::class.java.classLoader,
                arrayOf(SupportSQLiteOpenHelper::class.java),
            ) { _, method, _ ->
                error("Unexpected SupportSQLiteOpenHelper call in test: ${method.name}")
            } as SupportSQLiteOpenHelper
        override fun createInvalidationTracker(): InvalidationTracker =
            InvalidationTracker(this, emptyMap(), emptyMap())
        override fun clearAllTables() {}
    }

    private class FakeChatMessageDao : ChatMessageDao {
        private val flow = MutableStateFlow<List<ChatMessageEntity>>(emptyList())
        override fun observeRecent(limit: Int): Flow<List<ChatMessageEntity>> = flow
        override fun observeTotalCount(): Flow<Int> = flow.map { it.size }
        override suspend fun recentConversation(limit: Int): List<ChatMessageEntity> = flow.value.takeLast(limit)
        override suspend fun insert(message: ChatMessageEntity): Long {
            val id = (flow.value.size + 1).toLong()
            flow.value = flow.value + message.copy(id = id)
            return id
        }
        override suspend fun clearAll() { flow.value = emptyList() }
    }

    private class FakeMemoryDao : MemoryDao {
        private val rows = linkedMapOf<String, MemoryEntity>()
        private val flow = MutableStateFlow<List<MemoryEntity>>(emptyList())
        private fun refresh() {
            flow.value = rows.values.sortedWith(compareByDescending<MemoryEntity> { it.pinned }.thenByDescending { it.updatedAt })
        }
        override fun observeAll(): Flow<List<MemoryEntity>> = flow
        override suspend fun getAllOnce(): List<MemoryEntity> = flow.value
        override suspend fun getAuditProjection(): List<MemoryAuditProjection> =
            flow.value.map { MemoryAuditProjection(it.id, it.provenance, it.isQuarantined, it.pinned) }
        override fun observeTotalCount(): Flow<Int> = flow.map { it.size }
        override fun observePinnedCount(): Flow<Int> = flow.map { list -> list.count { it.pinned } }
        override suspend fun findById(id: String): MemoryEntity? = rows[id]
        override suspend fun upsert(memory: MemoryEntity) { rows[memory.id] = memory; refresh() }
        override suspend fun upsertAll(memories: List<MemoryEntity>) { memories.forEach { rows[it.id] = it }; refresh() }
        override suspend fun deleteById(id: String) { rows.remove(id); refresh() }
        override suspend fun quarantineById(id: String, quarantinedAt: Long, reason: String) {
            rows[id]?.let { rows[id] = it.copy(isQuarantined = true, quarantinedAt = quarantinedAt, quarantineReason = reason); refresh() }
        }
        override suspend fun updateProvenanceIfVersionMatches(id: String, expectedUpdatedAt: Long, newProvenance: String): Int {
            val cur = rows[id] ?: return 0
            if (cur.updatedAt != expectedUpdatedAt || cur.isQuarantined) return 0
            rows[id] = cur.copy(provenance = newProvenance); refresh(); return 1
        }
        override suspend fun releaseQuarantineIfVersionMatches(id: String, expectedUpdatedAt: Long): Int {
            val cur = rows[id] ?: return 0
            if (cur.updatedAt != expectedUpdatedAt) return 0
            rows[id] = cur.copy(isQuarantined = false, quarantinedAt = null, quarantineReason = null); refresh(); return 1
        }
        override suspend fun restoreProvenance(id: String, provenance: String): Int {
            val cur = rows[id] ?: return 0
            rows[id] = cur.copy(provenance = provenance); refresh(); return 1
        }
        override suspend fun restoreQuarantine(id: String, isQuarantined: Boolean): Int {
            val cur = rows[id] ?: return 0
            rows[id] = cur.copy(isQuarantined = isQuarantined); refresh(); return 1
        }
        override suspend fun setSupermemoryId(id: String, cloudId: String) {
            rows[id]?.let { rows[id] = it.copy(supermemoryId = cloudId); refresh() }
        }
    }

    private class FakeJournalDao : JournalDao {
        private val rows = linkedMapOf<String, JournalEntryEntity>()
        private val flow = MutableStateFlow<List<JournalEntryEntity>>(emptyList())
        private fun refresh() { flow.value = rows.values.sortedByDescending { it.date } }
        override suspend fun find(date: String): JournalEntryEntity? = rows[date]
        override fun observeAll(): Flow<List<JournalEntryEntity>> = flow
        override suspend fun getAllOnce(): List<JournalEntryEntity> = flow.value
        override fun observeTotalCount(): Flow<Int> = flow.map { it.size }
        override suspend fun upsert(entry: JournalEntryEntity) { rows[entry.date] = entry; refresh() }
        override suspend fun upsertAll(entries: List<JournalEntryEntity>) { entries.forEach { rows[it.date] = it }; refresh() }
        override suspend fun deleteByDate(date: String) { rows.remove(date); refresh() }
        override suspend fun quarantineByDate(date: String, quarantinedAt: Long, reason: String) {
            rows[date]?.let { rows[date] = it.copy(isQuarantined = true, quarantinedAt = quarantinedAt, quarantineReason = reason); refresh() }
        }
        override suspend fun setSupermemoryId(date: String, cloudId: String) {
            rows[date]?.let { rows[date] = it.copy(supermemoryId = cloudId); refresh() }
        }
    }

    private class FakeDocumentDao : DocumentDao {
        private val rows = linkedMapOf<String, DocumentEntity>()
        private val flow = MutableStateFlow<List<DocumentEntity>>(emptyList())
        private fun refresh() { flow.value = rows.values.sortedByDescending { it.updatedAt } }
        override fun observeAll(): Flow<List<DocumentEntity>> = flow
        override suspend fun getAllOnce(): List<DocumentEntity> = flow.value
        override suspend fun getContextSummariesOnce(): List<DocumentContextSummary> =
            flow.value.map {
                DocumentContextSummary(
                    id = it.id, fileName = it.fileName, mimeType = it.mimeType,
                    category = it.category, byteSize = it.byteSize, notes = it.notes,
                    tags = it.tags, createdAt = it.createdAt, updatedAt = it.updatedAt,
                    provenance = it.provenance, isQuarantined = it.isQuarantined,
                )
            }
        override suspend fun findById(id: String): DocumentEntity? = rows[id]
        override fun observeTotalCount(): Flow<Int> = flow.map { it.size }
        override suspend fun upsert(document: DocumentEntity) { rows[document.id] = document; refresh() }
        override suspend fun upsertAll(documents: List<DocumentEntity>) { documents.forEach { rows[it.id] = it }; refresh() }
        override suspend fun deleteById(id: String) { rows.remove(id); refresh() }
        override suspend fun quarantineById(id: String, quarantinedAt: Long, reason: String) {
            rows[id]?.let { rows[id] = it.copy(isQuarantined = true, quarantinedAt = quarantinedAt, quarantineReason = reason); refresh() }
        }
    }

    private class FakeDiagnosticLogDao : DiagnosticLogDao {
        val entries = mutableListOf<DiagnosticLogEntity>()
        private val flow = MutableStateFlow<List<DiagnosticLogEntity>>(emptyList())
        override fun observeLatest100(): Flow<List<DiagnosticLogEntity>> = flow
        override suspend fun insert(entry: DiagnosticLogEntity) {
            entries += entry.copy(id = (entries.size + 1).toLong())
            flow.value = entries.sortedByDescending { it.id }.take(100)
        }
        override suspend fun getOlderThanLatest100(): List<DiagnosticLogEntity> =
            if (entries.size <= 100) emptyList() else entries.dropLast(100)
        override suspend fun deleteByIds(ids: List<Long>) { entries.removeAll { it.id in ids.toSet() } }
        override suspend fun trimToLatest100() { while (entries.size > 100) entries.removeAt(0) }
    }

    private class FakeRetrievalManifestDao : RetrievalManifestDao {
        private val rows = mutableListOf<RetrievalManifestEntity>()
        override suspend fun insert(entry: RetrievalManifestEntity): Long {
            val id = (rows.size + 1).toLong()
            rows += entry.copy(id = id)
            return id
        }
        override suspend fun getLatest(limit: Int): List<RetrievalManifestEntity> =
            rows.sortedByDescending { it.id }.take(limit)
        override suspend fun count(): Int = rows.size
        override suspend fun getOlderThanLatest(keepCount: Int): List<RetrievalManifestEntity> {
            val keptIds = rows.sortedByDescending { it.id }.take(keepCount).map { it.id }.toSet()
            return rows.filter { it.id !in keptIds }
        }
        override suspend fun deleteByIds(ids: List<Long>) { rows.removeAll { it.id in ids.toSet() } }
    }

    private class FakeAuditMetaDao : AuditMetaDao {
        private val flow = MutableStateFlow<AuditMetaEntity?>(null)
        override suspend fun get(): AuditMetaEntity? = flow.value
        override fun observe(): Flow<AuditMetaEntity?> = flow
        override suspend fun upsert(meta: AuditMetaEntity) { flow.value = meta }
    }

    private class FakeReviewHistoryDao : MemoryReviewHistoryDao {
        private val flow = MutableStateFlow<List<MemoryReviewHistoryEntity>>(emptyList())
        override fun observeRecent(limit: Int): Flow<List<MemoryReviewHistoryEntity>> = flow
        override suspend fun getByBatchId(batchId: String): List<MemoryReviewHistoryEntity> = emptyList()
        override suspend fun insert(entry: MemoryReviewHistoryEntity): Long = 1L
        override suspend fun insertAll(entries: List<MemoryReviewHistoryEntity>) {}
        override suspend fun markBatchUndone(batchId: String, undoneByBatchId: String) {}
        override suspend fun markEntryUndone(entryId: Long, undoneByBatchId: String) {}
    }

    private class FakeNotebookDao : NotebookDao {
        private val notebooks = MutableStateFlow<List<NotebookEntity>>(emptyList())
        private val sources = MutableStateFlow<List<NotebookSourceEntity>>(emptyList())
        private val notes = MutableStateFlow<List<NotebookNoteEntity>>(emptyList())
        override fun observeAllNotebooks(): Flow<List<NotebookEntity>> = notebooks
        override suspend fun getAllNotebooksOnce(): List<NotebookEntity> = notebooks.value
        override suspend fun findNotebookById(id: String): NotebookEntity? = null
        override fun observeNotebookCount(): Flow<Int> = notebooks.map { it.size }
        override suspend fun upsertNotebook(notebook: NotebookEntity) {}
        override suspend fun deleteNotebookById(id: String) {}
        override fun observeAllSources(): Flow<List<NotebookSourceEntity>> = sources
        override suspend fun getSourcesForNotebookOnce(notebookId: String): List<NotebookSourceEntity> = emptyList()
        override suspend fun upsertSource(source: NotebookSourceEntity) {}
        override suspend fun deleteSourceById(id: String) {}
        override suspend fun deleteSourcesByNotebookId(notebookId: String) {}
        override fun observeAllNotes(): Flow<List<NotebookNoteEntity>> = notes
        override suspend fun getNotesForNotebookOnce(notebookId: String): List<NotebookNoteEntity> = emptyList()
        override suspend fun upsertNote(note: NotebookNoteEntity) {}
        override suspend fun deleteNoteById(id: String) {}
        override suspend fun deleteNotesByNotebookId(notebookId: String) {}
    }

    private class FakeFibonacciDao : FibonacciMemoryStateDao {
        private val rows = linkedMapOf<String, FibonacciMemoryStateEntity>()
        override suspend fun getAllOnce(): List<FibonacciMemoryStateEntity> = rows.values.toList()
        override suspend fun findByMemoryId(memoryId: String): FibonacciMemoryStateEntity? = rows[memoryId]
        override suspend fun upsert(state: FibonacciMemoryStateEntity) { rows[state.memoryId] = state }
        override suspend fun deleteByMemoryId(memoryId: String) { rows.remove(memoryId) }
    }

    private class FakeSupermemorySyncOpDao : SupermemorySyncOpDao {
        private val rows = linkedMapOf<String, SupermemorySyncOpEntity>()
        override suspend fun getPendingOrFailed(limit: Int): List<SupermemorySyncOpEntity> =
            rows.values
                .filter { it.status == SupermemorySyncOpEntity.STATUS_PENDING || it.status == SupermemorySyncOpEntity.STATUS_FAILED }
                .sortedBy { it.updatedAtMs }
                .take(limit)
        override suspend fun getAllActiveOnce(): List<SupermemorySyncOpEntity> =
            rows.values
                .filter { it.status == SupermemorySyncOpEntity.STATUS_PENDING || it.status == SupermemorySyncOpEntity.STATUS_FAILED }
                .sortedBy { it.updatedAtMs }
        override suspend fun getAllOnce(): List<SupermemorySyncOpEntity> =
            rows.values.sortedByDescending { it.updatedAtMs }
        override suspend fun countByStatus(status: String): Int =
            rows.values.count { it.status == status }
        override suspend fun upsert(op: SupermemorySyncOpEntity) { rows[op.id] = op }
    }
}
