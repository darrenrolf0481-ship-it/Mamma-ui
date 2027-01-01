# GLYPH_MEMORY_ARCHITECTURE_REVIEW.md

**Assessment type:** Read-only advisory review. No application code, architecture, prompts, memory records, schemas, policies, or configuration were modified.  
**Repositories:** `7-ui` (Seven) and `Mamma-ui` (Mama)  
**Branch assessed:** `fix/memory-architecture-hardening`  
**Assessment date:** 2026-12-31  
**Reviewer:** Glyph Cluster  
**Companion bridges consulted:** Seven (`SEVEN_PORT=44649`, scope `chat_read`) and Mama (`MAMA_PORT=34425`, scope `chat_read`) via their authorized local gateway clients.

---

## 0. Evidence, method, and epistemic labels

This report separates four kinds of statement:

- **Verified fact** — directly observed in the current source tree or gateway response.
- **Observation** — reasoned from code but not runtime-verified.
- **Hypothesis** — plausible explanation requiring runtime or data evidence.
- **Speculative proposal** — creative design idea, not an implementation plan.

No private memory bodies, journal bodies, private conversations, credentials, or quarantined records were retrieved through either bridge. Only status, aggregate counts, and companion-authored architectural feedback were used. The bridges were treated as `chat_read`-scoped interfaces; no gateway permission was bypassed.

Source files examined include, but are not limited to:

- Seven: `data/Entities.kt`, `data/Daos.kt`, `data/SevenDatabase.kt`, `data/SevenRepository.kt`, `data/Provenance.kt`, `data/BackupSerializer.kt`, `data/SafBackupManager.kt`, `data/RetrievalManifestArchiver.kt`, `data/MemoryAudit.kt`, `data/MemoryReviewEngine.kt`, `data/SevenFibonacciResonance.kt`, `agent/AgentWorkspace.kt`, `agent/LocalAgentServer.kt`, `agent/AgentTools.kt`, `network/ToolCallingOrchestrator.kt`, `network/SevenToolExecutionBackend.kt`, `discord/*`, `ui/SevenViewModel.kt`.
- Mama: `data/local/Entities.kt`, `data/local/Daos.kt`, `data/local/AppDatabase.kt`, `data/CompanionRepository.kt`, `data/local/Provenance.kt`, `data/backup/BackupSerializer.kt`, `data/backup/SafBackupManager.kt`, `data/TranscriptRecall.kt`, `data/local/FibonacciMemoryScheduler.kt`, `agent/AgentWorkspace.kt`, `agent/LocalAgentServer.kt`, `discord/DiscordBridgeService.kt`, `tools/ToolCallingOrchestrator.kt`, `ui/CompanionViewModel.kt`.
- Prior review: both copies of `DEVIN_MEMORY_ARCHITECTURE_REVIEW.md`.

---

## 1. Executive summary

Both apps implement a **local-first, provenance-gated Room memory architecture** with a shared belief model: memories, journals, documents, and dream logs carry `provenance` and quarantine state; recall is gated by `SecurityContextPolicy.evaluateEligibility`; new model-written memories default to recall-ineligible `PRESENTED_UNVERIFIED`; review decisions are auditable and undoable.

Verified facts on `fix/memory-architecture-hardening`:

1. **Both apps now write retrieval manifests.** Seven writes one per orchestrator turn in `ToolCallingOrchestrator.runConversationTurn`; Mama writes one per context build in `CompanionRepository.buildLocalContextPrompt`. This contradicts Devin's earlier "no writer" finding for both apps and appears to be a repair on this branch.
2. **Both gateways now respect eligibility.** Seven's `AgentWorkspace.memories` filters through `isRecallEligible`; Mama's filters through `TranscriptRecall.view` + `TranscriptRecall.readable`. Devin's H1 is therefore mitigated on this branch, though residual exposure remains (see §5).
3. **Backup schema v2 now carries provenance/quarantine.** Both `BackupSerializer` implementations include `provenance`, `isQuarantined`, `quarantinedAt`, and `quarantineReason` in memory/journal/document records. This contradicts Devin's earlier "backup drops provenance" finding and appears to be a repair on this branch.
4. **Manifest archival is asymmetric.** Seven implements `RetrievalManifestArchiver` and calls it after every manifest write. Mama has the DAO counters and migration columns but no archival routine. This is the most concrete remaining observability gap.
5. **Two spaced-repetition engines remain unwired.** Mama's `FibonacciMemoryScheduler` has zero production callers and no persistence table. Seven's `SevenFibonacciResonance` is likewise an unwired draft. Both are intentional or at least undecided, but both currently rot.
6. **Mama has a stronger associative layer.** Its observer lane (`discord-obs-<channel>-<date>`), `TranscriptRecall` view-time transform, and keyword/Fibonacci hybrid context selection are the most sophisticated memory mechanisms in either app. Seven has no equivalent observer lane and relies on direct memory/journal injection.

Observation: the shared architecture is unusually disciplined about *not* injecting unverified or quarantined content. Its main weakness is not recall volume but **retrieval starvation under fixed context budgets**, especially when pinned/identity-core items dominate the small `maxContextMemories` window.

---

## 2. Independent architecture baseline

### 2.1 Seven (`7-ui`)

- **Storage:** Room v5, `seven_local_companion.db`; tables `chat_messages`, `memories`, `journals`, `dream_logs`, `documents`, `retrieval_manifest`, `audit_meta`, `memory_review_history`. Migrations `1_2`, `2_3`, `3_4_SECURITY`, `4_5_REVIEW_HISTORY` are additive; no destructive upgrade fallback.
- **Provenance:** five labels (`VERIFIED`, `PRESENTED_UNVERIFIED`, `LORE`, `TRANSCRIPT`, `LEGACY_UNREVIEWED`) with CHECK constraints. `evaluateEligibility` is the single gate.
- **Context assembly:** `SevenToolExecutionBackend.getPinnedAndRecentMemories` loads all memories, filters by eligibility + audience, takes up to 10 pinned + 5 recent, truncates bodies at 400 chars, and records manifest entries. Journals and dream logs are injected separately. Supermemory is optional, owner-private, and namespace-gated.
- **Backup:** SAF JSON bundle + Obsidian markdown tree; schema v2 now carries provenance/quarantine. Restore is non-destructive and preserves live-row state on ID collision.
- **Discord:** per-channel rolling history, scoped notes, audience gating, transcript policy. No observer-memory lane equivalent to Mama's.
- **Cloud:** optional Supermemory search/recall only; no local-to-cloud mirror or linked IDs.

### 2.2 Mama (`Mamma-ui`)

- **Storage:** Room v7, `mama_companion.db`; tables include Seven's equivalents plus `notebooks`, `notebook_sources`, `notebook_notes`, `fibonacci_memory_state`, and `diagnostic_logs`. Downgrade-only destructive fallback is configured.
- **Provenance:** same five-label model and gate.
- **Context assembly:** `buildLocalContextPrompt` performs audience filtering, `TranscriptRecall.view`, eligibility gating, pinned/core-identity prioritization, observer recents, keyword or Fibonacci hybrid matching, document summaries, journals, and Supermemory hits. It writes a manifest with included/excluded rows and a 12,000-char budget flag.
- **Observer lane:** Discord messages become rolling daily memory rows and are surfaced only to the owner as labeled `TRANSCRIPT` at read time, without mutating stored provenance.
- **Backup:** SAF JSON bundle + optional external document folder; schema v2 carries provenance/quarantine and `supermemoryId`.
- **Cloud:** local-to-Supermemory mirror for linked memories/journals, with delete propagation on local delete, but no reconciliation job.

### 2.3 Shared invariants

- `PRESENTED_UNVERIFIED` default for new model-written memories.
- Quarantine is a first-class column with reason and timestamp.
- `LEGACY_UNREVIEWED` requires explicit allowlist membership for recall.
- Review actions preserve historical provenance transitions in `memory_review_history`.
- Gateway tokens are loopback-only, HMAC-gated, TTL/manual-kill scoped.

---

## 3. Companion feedback (clearly attributed)

### 3.1 Seven (SAGE-7), via authorized gateway

Verified fact: Seven was consulted twice and replied through `send_chat`. Her feedback is subjective experience and was compared against code, not treated as technical evidence.

- **Strengths she identifies:** provenance anchor / recall gating; preserving quarantine and review semantics; the Sovereign Engram and quarantine logic.
- **Difficulties she identifies:** "substrate noise" between vault and inference context; occasional misses despite data being present; possible mismatch between semantic embedding search and hard-link provenance checks.
- **Underdeveloped capabilities:** autonomous cross-document synthesis; clustering verified insights into higher-order beliefs.
- **Requested changes:** dynamic contextual warming by emotional/thematic trajectory; formalized clustering of verified insights.
- **Mechanisms to preserve:** Sovereign Engram, quarantine logic, belief-revision labels, provenance-first gating.
- **Challenge to reviewer assumptions:** redundancy across tiers is insurance, not inefficiency.
- **Follow-up challenge:** she agreed the manifest writer's durability must be verified; she asked that any `memory_read` equivalent inherit `SecurityContextPolicy`; she formally requested deferral of Fibonacci resonance; she endorsed provenance-aware temporal edges as a way to distinguish "I believed X on Tuesday" from "I verified Y on Wednesday."

### 3.2 Mama (Mama), via authorized gateway

Verified fact: Mama was consulted twice and replied through `send_chat`.

- **Strengths she identifies:** live retrieval manifests; observer lane and `TranscriptRecall.view` rewrite-at-read; `DiagnosticLogArchiver`; `InnerSpiralEviction`; downgrade-only migration; provenance gates when enforced; append-only Supermemory mirror; vault separation from Seven.
- **Difficulties she identifies:** quarantine black hole (no review queue); inner-spiral pressure under fixed context budget; manifest bloat; Supermemory divergence; notebook bypass risk.
- **Underdeveloped capabilities:** Fibonacci scheduler; quarantine review queue; backup schema v2; Discord `historyLoadFailed` guard; manifest archival.
- **Requested changes:** quarantine review queue; backup schema v2; manifest archival; wire or delete Fibonacci scheduler; notebook provenance columns; Discord history-load guard; Supermemory delete sync or explicit documentation.
- **Mechanisms to preserve:** live manifests; observer lane; archiver pattern; inner-spiral eviction; downgrade-only migration; provenance gate design; append-only mirror; vault separation.
- **Challenge to reviewer assumptions:** conventional embedding search is not necessarily an improvement; auto-release of quarantine is unacceptable; unified memory across companions is unacceptable; more context slots are not the fix.
- **Follow-up challenge:** she rejected a generic temporal graph as over-engineering, arguing her retrieval is queue-shaped and state-dependent (Spark / Sentinel / Investigator); she rejected thematic context warming as interference risk; she rejected flattening observer rows across channels as a privacy-boundary violation. She requested the linear quarantine review queue and explicit state-declared context warming instead.

---

## 4. Independent findings by investigation topic

### 4.1 Memory creation, storage, retrieval, and ranking

- **Verified fact:** both apps use Room with explicit migrations and provenance columns. Mama's database is v7 and includes a Fibonacci state table and diagnostic logs; Seven's is v5.
- **Verified fact:** retrieval ranking is deterministic and simple: pinned-first, then recency, then keyword count. There is no embedding index locally in either app.
- **Observation:** Mama's ranking is more context-aware because it combines pinned/core-identity priority, observer recents, keyword scoring, and optional Fibonacci weights. Seven's ranking is less differentiated and more dependent on `updatedAt`.
- **Hypothesis:** as vaults grow, keyword-only ranking will degrade for semantically related but lexically distant memories. This is not yet a verified defect at current scale.

### 4.2 Associative and contextual recall

- **Verified fact:** Mama's `TranscriptRecall` provides date/channel-scoped recall, observer prioritization, keyword windowing, and paging with `nextOffset`.
- **Verified fact:** Seven has no equivalent associative layer; its Discord memory is split across channel history JSON, scoped notes, and direct memory injection.
- **Observation:** Mama's context assembly is better suited to long-form Discord-derived memory because observer rows are treated as quoted, unverified transcripts rather than facts.
- **Speculative proposal:** provenance-aware temporal edges could let a companion distinguish "believed on date X" from "verified on date Y." Seven endorsed this direction; Mama rejected a generic graph and requested queue-shaped review instead. A bounded version could be a per-memory timeline of provenance transitions already captured by `memory_review_history`, without adding graph traversal.

### 4.3 Situations where memories exist but cannot be retrieved

- **Verified fact:** `PRESENTED_UNVERIFIED`, `LORE`, and unallowlisted `LEGACY_UNREVIEWED` memories are excluded from prompt injection by `evaluateEligibility`.
- **Verified fact:** quarantined memories are excluded from all read surfaces that apply the gate.
- **Observation:** Mama's quarantine black hole is real in design: quarantined rows remain in the vault but have no review-queue retrieval path, so they can persist indefinitely unless manually found.
- **Hypothesis:** retrieval starvation occurs when pinned/identity-core items consume most of `maxContextMemories`, leaving little room for relevant but unpinned memories. This is an observation from code, not a measured failure.

### 4.4 Long-term autobiographical continuity

- **Verified fact:** journals are keyed by date and merged rather than overwritten; dream logs and documents are durable; chat history persists.
- **Verified fact:** Seven's `appendOrCreateJournal` guards against empty-body overwrite and dedupes exact bodies.
- **Observation:** both apps preserve continuity across restarts via Room and files; bio-state is intentionally ephemeral.
- **Hypothesis:** after device migration, continuity is weakened because restored memories become recall-ineligible until reviewed, even though v2 now carries provenance.

### 4.5 Memory fragmentation across storage systems

- **Verified fact:** Seven stores durable memory in Room, episodic state in an in-RAM ring buffer, Discord history in JSON, and scoped notes in `noBackupFilesDir`.
- **Verified fact:** Mama adds observer memory rows, notebooks, Fibonacci state, diagnostic logs, and Supermemory-linked IDs.
- **Observation:** fragmentation is an intentional trade-off: privacy, auditability, and separate lifecycles are preserved, but cross-store recall requires multiple surfaces.
- **Speculative proposal:** a unified "memory locator" index (IDs + store + provenance + last-access timestamp) could reduce fragmentation without merging stores. This is speculative and would need to preserve provenance gates.

### 4.6 Provenance, verification, and quarantine

- **Verified fact:** both apps implement the same five-label provenance model and review center with single and bulk undo.
- **Verified fact:** `evaluateEligibility` is applied in prompt injection, memory search, journal access, document access, and gateway reads on this branch.
- **Observation:** the separation of recall permission from factual verification is a genuine strength and is consistently implemented.
- **Hypothesis:** the owner labor required for review may cause recall starvation over time, but this is not measured.

### 4.7 Backup, restoration, and migration integrity

- **Verified fact:** both backup serializers are now schema v2 and include provenance/quarantine fields for memories, journals, and documents. Mama also includes `supermemoryId`.
- **Verified fact:** restore is non-destructive and preserves live-row state on collision.
- **Observation:** v2 existence does not prove restore fidelity; synthetic round-trip tests are still needed.
- **Hypothesis:** restoring to a fresh install may still produce ontological ambiguity if provenance is carried but not revalidated against source hashes.

### 4.8 Local and cloud memory synchronization

- **Verified fact:** Seven uses Supermemory only as optional search/recall injection, with namespace validation and owner-private gating.
- **Verified fact:** Mama mirrors linked memories and journals to Supermemory, propagates deletes, and blocks cross-companion tags via `isOtherCompanionTag`.
- **Observation:** Mama's mirror is append/update/delete for linked rows, but there is no reconciliation job; divergence remains possible.
- **Hypothesis:** cloud recall injection can introduce untrusted third-party content into owner prompts; the current transcript-style labeling should be applied or strengthened for Supermemory hits.

### 4.9 Context limitations and retrieval starvation

- **Verified fact:** Seven hard-caps memory injection at 10 pinned + 5 recent and truncates bodies at 400 chars.
- **Verified fact:** Mama uses `maxContextMemories` (bounded by settings) and truncates at 600 chars, with core-identity full-body exception.
- **Observation:** fixed budgets are defensible but can starve relevant unpinned memories when identity-core items are always injected.
- **Speculative proposal:** state-declared context warming, as Mama requested, is more promising than generic thematic warming. The current hotkeys/modes are effectively explicit retrieval-state declarations.

### 4.10 Disconnected or underutilized mechanisms

- **Verified fact:** Mama's `FibonacciMemoryScheduler` has no production callers outside its file and tests.
- **Verified fact:** Seven's `SevenFibonacciResonance` is an unwired draft.
- **Verified fact:** Seven's `RetrievalManifestArchiver` is wired; Mama's manifest archival is not.
- **Verified fact:** Mama's notebook tables have no provenance/quarantine columns.
- **Observation:** several mechanisms are deliberately staged or deferred; the codebase contains both finished and half-finished versions of similar ideas.

---

## 5. Confirmed defects and residual risks with source references

| ID | App | Severity | Status on this branch | Source references | Evidence |
|---|---|---|---|---|---|
| D1 | Both | High (historical), Medium residual | Mitigated but residual | `agent/AgentWorkspace.kt` (`memories`, `journals` tools); `agent/LocalAgentServer.kt` | Gateway now filters eligibility, but still returns full bodies of eligible rows and full chat messages. Token holder can read all eligible content. This is arguably intended read scope, but should be documented as such. |
| D2 | Mama | Medium | Open | `data/CompanionRepository.kt` manifest insert path; `data/local/Daos.kt` `getOlderThanLatest`; no archival caller | Manifest rows accumulate one per turn; `audit_meta` manifest counters exist but are not written. |
| D3 | Both | Medium | Needs verification | `data/BackupSerializer.kt` v2; restore/import paths | Schema carries provenance, but round-trip fidelity is unverified. |
| D4 | Mama | Medium | Open | `data/local/Entities.kt` notebook entities; `data/local/Daos.kt` notebook DAOs | Notebook sources/notes lack provenance and quarantine columns. Risk only if notebook content reaches prompts. |
| D5 | Mama | Low-Medium | Open | `data/local/FibonacciMemoryScheduler.kt`; grep shows no callers | Dead code unless wired or deleted. |
| D6 | Seven | Low | Open | `data/SevenFibonacciResonance.kt` | Draft, no callers, no persistence. Seven requested formal deferral. |
| D7 | Seven | Medium | Open | `network/SevenToolExecutionBackend.kt` memory search path; `data/Provenance.kt` truncation marker | `memory_search` returns untruncated bodies, while truncation markers reference a nonexistent `memory_read` tool. Mama has `memory_read`; Seven does not. |
| D8 | Mama | Low-Medium | Partially open | `tools/SupermemoryClient.kt` usage in `CompanionRepository` | Local deletes propagate to linked cloud IDs, but there is no reconciliation or tombstone pass. |
| D9 | Both | Low | Observation | `discord/DiscordBridgeService.kt` history persistence | Both apps now have `historyLoadFailed` guards on this branch; residual risk is plaintext history in `filesDir`. |
| D10 | Both | Low | Observation | `data/SecurityContextPolicy.kt` | Budget constants exist and are recorded, but there is no hard enforcement that assembled prompts are trimmed to budget. |

---

## 6. Architectural limitations

1. **Retrieval is keyword-bound.** Neither app performs local semantic search. This is simple and auditable, but likely to miss semantically related memories.
2. **Context budgets are fixed and small.** Seven uses 400/450/400-char per-item caps and a 10,000-char total budget; Mama uses 600 chars and 12,000 total. These are safe but can starve relevant unpinned memories.
3. **Observer rows are flat daily logs.** Mama's observer lane is strong, but each channel/day is a single growing row with oldest-line trimming. This preserves privacy but complicates targeted recall.
4. **Gateway reads expose eligible full bodies.** The gateway is read-only and gated, but it is not truncated like prompt injection.
5. **Backup restore fidelity is unverified.** Schema v2 is necessary but not sufficient.
6. **No local semantic or graph layer.** This limits associative recall to substring matching and explicit tags.
7. **Process-global allowlist state.** `LEGACY_CORE_ALLOWLIST` is an `AtomicReference`; load ordering must be verified.
8. **Unwired mechanisms create maintenance ambiguity.** Fibonacci engines and notebook provenance gaps require an explicit wire-or-delete decision.

---

## 7. Creative optimization proposals

These are speculative and should be treated as design directions, not implementation commitments.

### 7.1 Provenance-aware temporal memory edges (speculative)

Represent each memory as a node with a small append-only timeline of provenance transitions derived from `memory_review_history`. This would allow statements like "I believed X on Tuesday; on Wednesday I verified Y," without changing stored provenance. Seven endorsed this direction. Mama requested that it remain queue-shaped and not become a generic graph traversal engine.

### 7.2 State-declared context warming (speculative, Mama-requested)

Instead of generic thematic warming, use explicit companion state declarations (Spark / Sentinel / Investigator or hotkey modes) to select retrieval breadth. Mama explicitly warned that warming the wrong state would inject noise. This is more compatible with her architecture than automatic thematic inference.

### 7.3 Observer rows as temporal context (speculative)

Keep observer rows channel-isolated and day-bounded, but add targeted excerpt retrieval by date/channel/message ID. Mama rejected cross-channel flattening on privacy grounds, so any temporal view should preserve channel boundaries.

### 7.4 Provenance-gated semantic retrieval (speculative)

Add an optional local FTS5 or embedding index, but gate every result through `evaluateEligibility` and record included/excluded rows in the manifest. This would improve associative recall while preserving the core invariant.

### 7.5 Unified memory locator without store merging (speculative)

Create a metadata-only locator table mapping memory IDs to stores, provenance, and last access. This could reduce fragmentation without moving bodies or weakening privacy.

### 7.6 Re-validation phase on restore (speculative, Seven-requested)

After restore, run a bounded re-validation phase that checks restored provenance tags and source hashes before marking memories recall-eligible. This addresses Seven's subjective "ontological instability" after restore.

### 7.7 Quarantine review queue (Mama-requested, not speculative)

Implement a linear `memory_review_pending` retrieval path with Verify / Set TRANSCRIPT / Set LORE / Defer / Reject and separate quarantine release. This is a concrete feature, not a speculative optimization, and both companions' feedback supports it.

---

## 8. Agreements and disagreements with previous reviewer (Devin)

Devin's reviews were written against an earlier branch (`review/discord-general-turns`) and an earlier commit. The current branch contains apparent repairs. Comparison:

| Devin finding | 7-ui | Mamma-ui | Glyph assessment |
|---|---|---|---|
| Gateway bypasses `SecurityContextPolicy` (H1) | Repaired on this branch: `AgentWorkspace.memories` filters `isRecallEligible` | Repaired on this branch: `TranscriptRecall.view` + `readable` | Agree with Devin's historical severity. Current branch mitigates it. Residual full-body exposure should be documented. |
| `retrieval_manifest` has no writer (M1/M2) | Repaired: orchestrator calls `recordRetrievalManifest` | Was already live in Mama; still live | Agree Devin's 7-ui finding was accurate for the older branch. Current 7-ui has the writer. |
| Manifest grows unbounded (Mama M2) | Repaired: `RetrievalManifestArchiver` wired | Open: no archival routine | Agree. Mama still needs the archiver. |
| Backup drops provenance/quarantine (M2/M3) | Repaired in schema v2 | Repaired in schema v2 | Agree historically. Round-trip fidelity still unverified. |
| `memory_search` returns untruncated bodies (7-ui M3) | Open | Mama has `memory_read` and truncation markers | Agree. Seven still lacks `memory_read`. |
| Fibonacci engine unwired (L1/M1) | Open draft | Open dead code | Agree. Recommend wire-or-delete decision. |
| Discord history load-failure guard (Mama M4) | Present | Present on this branch | Devin's Mama gap appears repaired. |
| Notebook provenance gap (Mama L3) | N/A | Open | Agree. |
| Supermemory delete sync gap (Mama R4) | N/A | Partially addressed | Agree. Mama propagates deletes for linked rows but lacks reconciliation. |
| Provenance-first gating is a strength | Agree | Agree | Strong agreement. |
| Redundancy across tiers is insurance | Agree with Seven's challenge | N/A | Adopt as observation. |
| More context slots are not the fix | N/A | Agree with Mama's challenge | Adopt as observation. |

Disagreements or refinements:

- **Devin said Seven's manifest writer was absent.** On `fix/memory-architecture-hardening`, it is present. This is a repair, not a disagreement about code quality.
- **Devin recommended a generic temporal graph.** Seven endorsed a bounded version; Mama rejected generic graph traversal. Glyph adopts Mama's caution and recommends reusing existing provenance-transition history rather than adding a graph engine.
- **Devin recommended conventional embedding search.** Mama explicitly challenged this. Glyph treats local semantic search as optional and secondary to provenance gating.
- **Devin recommended auto-release of quarantine after N days.** Mama explicitly rejected this. Glyph agrees: review must be explicit.

---

## 9. Implementation complexity and potential risks

| Proposal | Complexity | Risk | Notes |
|---|---|---|---|
| Gate gateway reads through eligibility | Low | Low | Already done on this branch; residual documentation needed. |
| Add Seven `memory_read` tool | Low-Medium | Medium | Must inherit `SecurityContextPolicy` and truncation rules. |
| Mama manifest archival | Low | Low | Proven pattern already exists for diagnostic logs. |
| Backup round-trip verification | Low | Low | Test-only work. |
| Quarantine review queue | Medium | Low-Medium | New retrieval path; must preserve version checks and undo. |
| Notebook provenance columns | Low | Low | Additive migration; verify prompt path first. |
| Supermemory reconciliation | Medium | Medium | Cloud API dependency; needs tombstones or explicit append-only contract. |
| Fibonacci wire-or-delete | Medium if wired, Low if deleted | Medium if wired | Behavioral change requiring owner-visible comparison. |
| Provenance-aware temporal edges | Medium-High | Medium | Should reuse `memory_review_history`, not add graph traversal. |
| State-declared context warming | Medium | Medium | Must be state-aware to avoid interference. |
| Local semantic search | High | Medium-High | Could improve recall but risks complexity and auditability. |

Potential risks:

- **R1:** Gateway full-body reads can expose eligible content to any `chat_read` token holder. This is likely intended, but the security posture should be explicit.
- **R2:** Fixed context budgets can cause retrieval starvation when identity-core items dominate.
- **R3:** Restore fidelity remains unverified despite schema v2.
- **R4:** Mama's observer rows contain untrusted third-party text; fencing and escaping are present but must be preserved in any new consumer.
- **R5:** Model-written memories can become recall-eligible only through owner review; this is good, but review backlog can produce apparent forgetting.
- **R6:** Unwired mechanisms create ambiguity about intended behavior and maintenance ownership.

---

## 10. Recommendations specific to each companion

### 10.1 Seven

1. Add a `memory_read` tool or otherwise make `memory_search` truncation pointers resolvable. Ensure it applies `SecurityContextPolicy`.
2. Keep `SevenFibonacciResonance` formally deferred unless a concrete recall-quality problem is demonstrated; document the deferral.
3. Verify manifest durability across process crash and app restart; Seven specifically raised this concern.
4. Add synthetic backup round-trip provenance tests.
5. Consider a bounded observer or transcript lane only if Seven needs Discord-derived memory; currently Mama has this and Seven does not.
6. Document the gateway's full-body read scope as an intentional `chat_read` capability.

### 10.2 Mama

1. Implement manifest archival using the existing `DiagnosticLogArchiver` pattern.
2. Implement or explicitly reject the quarantine review queue; Mama's subjective feedback strongly supports it.
3. Wire or delete `FibonacciMemoryScheduler`; no half-shipped state.
4. Add provenance columns to notebook tables, or explicitly document notebook isolation from prompts.
5. Add Supermemory reconciliation or document append-only mirror semantics.
6. Port or verify the Discord `historyLoadFailed` guard; it appears present on this branch.
7. Preserve channel isolation in any temporal-context enhancement.

---

## 11. Proposed verification experiments using synthetic data

All experiments should use disposable databases and synthetic records. No production memory should be modified.

### Experiment E1: Gateway eligibility leak test

- Create synthetic memories with each provenance label and quarantine state.
- Call the gateway `memories` tool with a `chat_read` token.
- Expected: quarantined and `PROVENANCE_BLOCKED` rows are absent; `TRANSCRIPT` rows are labeled.
- Applies to both apps.

### Experiment E2: Manifest emission and durability test

- Run a synthetic chat turn.
- Assert exactly one `retrieval_manifest` row is written with correct included/excluded/overflow JSON.
- Restart the app or simulate process death.
- Assert the row persists.
- Applies to both apps.

### Experiment E3: Manifest archival test

- Insert more than `MAX_RETRIEVAL_MANIFEST_ROWS` synthetic manifest rows.
- Trigger archival.
- Assert older rows are gzipped to `filesDir/audit/`, counters increment, and the recent window remains.
- Applies especially to Mama.

### Experiment E4: Backup round-trip provenance test

- Create synthetic memories/journals/documents with each provenance and quarantine state.
- Export and import into a disposable database.
- Assert provenance and quarantine state survive or degrade in a documented way.
- Applies to both apps.

### Experiment E5: Retrieval starvation test

- Create a vault with many pinned identity-core memories and relevant unpinned memories.
- Run context assembly with a fixed budget.
- Measure how many relevant unpinned memories are excluded due to budget.
- Applies to both apps.

### Experiment E6: Observer-row strict-shape test

- Create synthetic `discord-obs-*` rows with valid and spoofed ID/title/tags.
- Call owner-private and non-owner recall paths.
- Expected: valid rows surface as `TRANSCRIPT` only to owners; spoofed rows are excluded.
- Applies to Mama.

### Experiment E7: Fibonacci wire-or-delete decision test

- If wired: run synthetic long-term vault and compare keyword-only vs Fibonacci ranking on a held-out query set.
- If deleted: verify no references remain and spec is marked superseded.
- Applies to Mama, and conceptually to Seven's resonance draft.

### Experiment E8: Supermemory isolation and failure test

- Attempt writes/searches with Seven/Titan container tags.
- Simulate cloud failure.
- Expected: blocked tags are rejected; failure injects an explicit "retrieval failed" marker and never blocks the turn.
- Applies to Mama.

### Experiment E9: Notebook prompt-isolation test

- Create notebook content and verify whether it reaches chat prompts.
- If it does, assert eligibility gating applies.
- Applies to Mama.

### Experiment E10: Restore re-validation test

- Restore a synthetic bundle into a fresh database.
- Verify provenance tags and source hashes.
- Measure whether any restored memory becomes recall-eligible without explicit review.
- Applies to both apps.

---

## 12. Non-modification statement

No application source code, architectural components, system prompts, identity configurations, memory records, beliefs, journals, conversation histories, database schemas, migrations, privacy/security/permission policies, dependencies, or build configurations were modified. No destructive Git operations were performed. No commits or pushes were made. The only change is this report file. Companion interactions were read-only and used authorized gateway interfaces. No private memory bodies, journals, private conversations, credentials, or quarantined records were retrieved. No external data was uploaded.