package com.example.agent

import com.example.data.TranscriptRecall
import com.example.data.local.ChatMessageEntity
import com.example.data.local.EligibilityDecision
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryAuditRunner
import com.example.data.local.MemoryAuditState
import com.example.data.local.MemoryEntity
import com.example.data.local.SecurityContextPolicy
import com.example.ui.CompanionViewModel

internal interface MamaGatewayBackend {
    fun isSending(): Boolean
    suspend fun messages(limit: Int = 50): List<ChatMessageEntity>
    suspend fun memories(): List<MemoryEntity>
    suspend fun memoryAudit(): MemoryAuditState = MemoryAuditRunner.run(
        readRows = {
            memories().map {
                com.example.data.local.MemoryAuditProjection(
                    id = it.id,
                    provenance = it.provenance,
                    isQuarantined = it.isQuarantined,
                    pinned = it.pinned,
                )
            }
        }
    )
    suspend fun journals(): List<JournalEntryEntity>
    fun cancelActiveChat()
    suspend fun sendChat(prompt: String): Result<String>
}

internal class ViewModelMamaGatewayBackend(private val vm: CompanionViewModel) : MamaGatewayBackend {
    override fun isSending(): Boolean = vm.isSendingChat.value
    override suspend fun messages(limit: Int): List<ChatMessageEntity> = vm.gatewayMessagesSnapshot(limit)
    override suspend fun memories(): List<MemoryEntity> = vm.gatewayMemoriesSnapshot()
    override suspend fun memoryAudit(): MemoryAuditState = vm.gatewayMemoryAudit()
    override suspend fun journals(): List<JournalEntryEntity> = vm.gatewayJournalsSnapshot()
    override fun cancelActiveChat() = vm.cancelActiveChatTurn()
    override suspend fun sendChat(prompt: String): Result<String> = vm.sendGatewayChat(prompt)
}

internal class AgentWorkspace(
    private val backend: MamaGatewayBackend,
    val breaker: AgentCircuitBreaker = AgentCircuitBreaker(onTrip = { backend.cancelActiveChat() }),
    private val onRevokeChatToken: ((String) -> String)? = null,
    private val ttlRemainingProvider: (() -> Long)? = null,
    private val lastIncidentLogProvider: (() -> String)? = null
) {
    private val tools = AgentTools()

    init {
        tools.tool(
            "memory_audit",
            "Read-only aggregate inventory of Mama's local memories table (counts only; no IDs, titles, bodies, or raw unknown labels).",
            requiredScope = TokenScope.READ_CHAT
        ) { _ ->
            when (val state = backend.memoryAudit()) {
                is MemoryAuditState.Ready -> state.report.toAggregateJsonMap()
                is MemoryAuditState.Unavailable -> throw AgentError(
                    "audit_unavailable",
                    "Audit unavailable: ${state.safeReason}",
                    503
                )
                MemoryAuditState.Idle,
                MemoryAuditState.Loading -> throw AgentError(
                    "audit_unavailable",
                    "Audit unavailable: not_ready",
                    503
                )
            }
        }

        tools.tool(
            "status",
            "Inspect Mama's gateway scope, TTL, turn guard, and counts (never exposes secrets).",
            requiredScope = TokenScope.READ_CHAT
        ) { callerScope ->
            val snap = breaker.snapshot()
            json(
                "companion" to "Mama",
                "tokenScope" to callerScope.wireName,
                "ttlRemainingSec" to (ttlRemainingProvider?.invoke() ?: 0L),
                "isSending" to backend.isSending(),
                "messageCount" to backend.messages(60).size,
                "memoryCount" to backend.memories().size,
                "journalCount" to backend.journals().size,
                "lastIncidentLog" to (lastIncidentLogProvider?.invoke() ?: ""),
                "breaker" to json(
                    "turnsUsed" to snap.turnsUsed,
                    "maxTurns" to snap.maxTurns,
                    "burstCount" to snap.burstCount,
                    "burstLimit" to snap.burstLimit,
                    "tripped" to snap.tripped,
                    "tripReason" to snap.tripReason
                )
            )
        }

        tools.tool(
            "messages",
            "Read recent Mama chat messages.",
            count("limit", min = 1, max = 50, required = false),
            requiredScope = TokenScope.READ_CHAT
        ) { _ ->
            val limit = optInt("limit", 20)
            json(
                "messages" to backend.messages(limit).takeLast(limit).map { m ->
                    json("id" to m.id, "role" to m.role, "content" to m.content, "createdAt" to m.createdAt)
                }
            )
        }

        tools.tool(
            "memories",
            "Read or search Mama's local Memory Vault (read-only).",
            string("query", required = false, max = 200),
            count("limit", min = 1, max = 50, required = false),
            requiredScope = TokenScope.READ_CHAT
        ) { _ ->
            val q = optString("query", "").trim().lowercase()
            val limit = optInt("limit", 20)
            // Owner-private gateway context: apply the TranscriptRecall view (observer
            // rows surface as labeled TRANSCRIPT) then the same eligibility gate used
            // by prompt injection. Quarantined/blocked rows never leave the vault.
            val rows = backend.memories()
                .mapNotNull { TranscriptRecall.view(it, ownerPrivate = true) }
                .filter { TranscriptRecall.readable(it) }
                .filter {
                    q.isEmpty() || it.title.lowercase().contains(q) || it.body.lowercase().contains(q) || it.tags.lowercase().contains(q)
                }.take(limit)
            json(
                "memories" to rows.map { m ->
                    val body = if (TranscriptRecall.isTranscript(m)) "${TranscriptRecall.LABEL} ${m.body}" else m.body
                    json("id" to m.id, "title" to m.title, "body" to body, "tags" to m.tags, "pinned" to m.pinned, "provenance" to m.provenance)
                }
            )
        }

        tools.tool(
            "journals",
            "Read recent Mama daily journal entries (read-only).",
            count("limit", min = 1, max = 30, required = false),
            requiredScope = TokenScope.READ_CHAT
        ) { _ ->
            val limit = optInt("limit", 10)
            json(
                "journals" to backend.journals()
                    .filter {
                        SecurityContextPolicy.evaluateEligibility(it.date, it.provenance, it.isQuarantined) !is EligibilityDecision.Exclude
                    }
                    .take(limit).map { j ->
                        val body = if (j.provenance == com.example.data.local.Provenance.TRANSCRIPT.name) {
                            "${TranscriptRecall.LABEL} ${j.body}"
                        } else j.body
                        json("date" to j.date, "title" to j.title, "body" to body, "updatedAt" to j.updatedAt, "provenance" to j.provenance)
                    }
            )
        }

        tools.tool(
            "send_chat",
            "Send a direct chat turn to Mama (loop-guarded, single-flight, no autonomous sensors).",
            string("prompt", required = true, max = 8_000),
            requiredScope = TokenScope.READ_CHAT
        ) { _ ->
            if (backend.isSending()) throw AgentError("busy", "Mama is already replying.", 409)
            breaker.acquireTurn()
            val result = backend.sendChat(reqString("prompt"))
            result.fold(
                onSuccess = { reply ->
                    breaker.recordOutcome(true)
                    json("reply" to reply)
                },
                onFailure = { err ->
                    breaker.recordOutcome(false)
                    throw AgentError("chat_failed", err.message ?: "Chat turn failed.", 502)
                }
            )
        }

        tools.tool(
            "stop_chat",
            "Cancel an active Mama chat turn.",
            requiredScope = TokenScope.READ_CHAT
        ) { _ ->
            backend.cancelActiveChat()
            json("stopped" to true)
        }

        tools.tool(
            "revoke_chat_token",
            "Operator kill switch: hard-revoke ONLY the bridged chat_read token (instant 401).",
            string("reason", required = false, max = 120),
            requiredScope = TokenScope.ADMIN_CLI
        ) { _ ->
            val reason = optString("reason", "operator_yanked_chat").ifBlank { "operator_yanked_chat" }
            val logPath = onRevokeChatToken?.invoke(reason) ?: ""
            json("revoked" to true, "scope" to TokenScope.READ_CHAT.wireName, "incidentLog" to logPath)
        }
    }

    suspend fun dispatch(request: Map<String, Any?>, callerScope: TokenScope = TokenScope.ADMIN_CLI): Map<String, Any?> =
        tools.dispatch(request, callerScope)
}
