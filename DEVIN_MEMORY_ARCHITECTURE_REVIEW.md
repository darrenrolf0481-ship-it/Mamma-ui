# Devin Memory Architecture Review — Mama (Mamma-ui)

**Assessment type:** Read-only advisory review. No application code, architecture, prompts, memory records, schemas, or policies were modified. This report is the only file added.

- **Repository:** `darrenrolf0481-ship-it/Mamma-ui` (`/root/Mamma-ui`)
- **Branch assessed:** `review/discord-general-turns`
- **Commit SHA assessed:** `8e2c85f1faef745954ed5b83bfc3b32e39ecf32e`
- **Assessment date:** 2026-12-31
- **Reviewer:** Devin (independent memory-architecture assessment)

---

## 1. Executive summary

Mama's memory system shares Seven's provenance-gated, local-first Room architecture (the two apps were clearly co-designed — `Provenance`, `SecurityContextPolicy`, `MemoryReviewEngine`, `ScopedNotes`, `TranscriptPolicy`, the audit tables, and the review-center pattern are near-identical), but diverges in three meaningful ways:

1. **Mama actually writes retrieval manifests.** `CompanionRepository.buildLocalContextPrompt` inserts a `RetrievalManifestEntity` per turn with included/excluded item JSON, hashes, truncation stats, and the budget-exceeded flag (`CompanionRepository.kt:2454-2483`). Seven has the identical schema but no writer. Mama's audit plumbing is live; Seven's is dormant.
2. **Mama has a real "observer" memory lane.** Discord guild-channel messages are persisted into the Memory Vault as rolling daily `discord-obs-<channel>-<date>` entries (`DiscordBridgeService.persistObservedMessage`), surfaced to the owner only through `TranscriptRecall.view` — which rewrites eligible observer rows to `TRANSCRIPT` at read time *without* mutating stored provenance. This is a sophisticated "remember the conversation, never certify it" mechanism.
3. **Mama has notebook entities** (`notebooks`, `notebook_sources`, `notebook_notes`) and a richer tool surface (`ToolCallingOrchestrator` ~1900 lines, Supermemory container-tag isolation, Gemini Notebook integration).

**Headline findings:**

- **Verified gap (same as Seven):** the local agent gateway's `memories` tool returns raw vault rows **including quarantined and provenance-excluded memories**, bypassing `evaluateEligibility`. `journals` is not exposed as a raw tool but `memories` is. (Severity: High when the gateway is enabled; manual-start, HMAC-gated, loopback-only.)
- **Verified gap:** `FibonacciMemoryScheduler` — a full Pass-1 spaced-repetition/ranking engine with tests — has **zero production callers and no persistence for `FibonacciMemoryState`**. It is dead code in the live path. (Severity: Low–Medium: either unfinished integration or intentionally staged work; the doc says "Pass 1," implying more passes were planned.)
- **Verified gap:** backup/restore drops provenance and quarantine state (the backup DTOs carry no provenance fields), identical in effect to Seven — restore demotes everything to `PRESENTED_UNVERIFIED`/unquarantined. (Severity: Medium.)
- **Verified difference vs Seven:** `retrieval_manifest` rows accumulate with **no eviction/archival routine** — the DAO supports `getOlderThanLatest`/`deleteByIds` and `audit_meta` has manifest counters, but nothing calls them. The table grows one row per chat turn forever. (Severity: Low–Medium: unbounded growth of a metadata-only table.)
- **Design note (intentional):** `TranscriptRecall` is a *view-time* transform — stored provenance is never rewritten, quarantined observer rows keep their quarantine reason in manifests, and observer rows are invisible to non-owner audiences. This preserves historical belief labels correctly.

Overall: a **mature, privacy-disciplined memory architecture** with the strongest audit trail of the two apps, undermined mainly by the same gateway read-bypass and backup-fidelity gaps, plus an unwired retention engine.

---

## 2. Repository and assessment scope

Scope covered per assignment: short/long-term memory; persistence across sessions/restarts/migrations; retrieval accuracy/ranking/filtering; context assembly/token efficiency; consolidation/duplication/retention; semantic search/embeddings; belief-memory (provenance/quarantine/review) integration; provenance & attribution; Discord bridge memory & privacy isolation; shared notebooks & inter-agent boundaries; DB integrity/schema/migration safety; backup/recovery & memory-loss scenarios; concurrency/races/async memory ops; tool-driven memory access & permissions; performance/scalability; feedback loops & retrieval contamination; test coverage.

Method: static source inspection of memory-relevant modules, docs (`MEMORY_BRIDGE_HANDOFF.md`, `FIBONACCI_MEMORY_SPEC.md`, `SECURITY_PATCH_SPEC_MIGRATION_3_4.md`, `CODE_ANALYSIS.md`, `GOOGLE_BUILD.md`), and the test suite inventory. No runtime, device, DB, or private memory content accessed.

---

## 3. Existing memory architecture overview

### 3.1 Storage layer

`AppDatabase` (Room, `version = 5`, `exportSchema = false`) — `data/local/AppDatabase.kt`:

| Table | Role | Notes |
|---|---|---|
| `chat_messages` | Transcript | `observeRecent(limit)` bounded reads; **no retention/trim** |
| `memories` | Memory Vault | provenance/quarantine columns |
| `journal_entries` | Daily journals (PK `date`) | provenance/quarantine |
| `documents` | Uploaded docs + `extractedText` | provenance/quarantine; `DocumentContextSummary` projection omits heavy fields for context building |
| `diagnostic_logs` | Action-code-only log | **live retention: trimmed to 100 rows, older gzipped to `filesDir/audit/` with `audit_meta` counters** (`archiveAndTrimDiagnosticLogs`, `CompanionRepository.kt:467-509`) |
| `notebooks`, `notebook_sources`, `notebook_notes` | Gemini-Notebook-style collections | Mama-only feature; no provenance columns |
| `retrieval_manifest` | Per-turn retrieval audit | **written every turn** (see §3.3) |
| `audit_meta` | Archive counters singleton | diagnostic-log counters live; manifest counters unused |
| `memory_review_history` | Review decisions + undo | same pattern as Seven |

Migrations 1→5 are explicit and additive; `fallbackToDestructiveMigrationOnDowngrade(true)` is set **only for downgrades** (documented: upgrades get no destructive fallback so data is never wiped). This is a slightly more defensive posture than Seven (which crashes on any missing migration).

### 3.2 Provenance & eligibility

Identical five-label enum and `evaluateEligibility` gate as Seven (`data/local/Provenance.kt:115-136`), including the runtime `LEGACY_CORE_ALLOWLIST` backed by `EncryptedSettingsManager`. Mama adds `MAX_MEMORY_PROMPT_BODY_CHARS = 600` and `PROMPT_CHAR_BUDGET_CHARS = 12_000`.

### 3.3 Retrieval & context assembly — the key differentiator

`CompanionRepository.buildLocalContextPrompt` (`CompanionRepository.kt:2312-2485`):

- Loads all memories → `TranscriptRecall.view` (observer projection) → `isMemoryVisibleForAudience` → `evaluateEligibility` per row.
- Selects: pinned (core-identity first, ≤ `maxContextMemories`), `TranscriptRecall.prioritize` observer recents, then keyword-scored `matched` filling remaining slots.
- Documents: `getContextSummariesOnce()` (light projection) ≤10, eligibility-filtered.
- Journals: eligibility-filtered, `matchLocalJournals` keyword match ≤3.
- Supermemory: `searchForContext` only when `supermemoryReady` && `includeMemoryContext` && owner-private; container tag validated and **`isOtherCompanionTag` blocks Seven/Titan tags** (`ToolCallingOrchestrator.kt:1735-1747`) — explicit inter-agent cloud isolation.
- **Writes a `RetrievalManifestEntity`** recording surfaces queried, toggle state, per-item `{id, table, provenance, content_sha256, score, original/shown chars, truncated, allowlist_override}` JSON, excluded items with reasons, total prompt chars vs 12k budget, and `budget_exceeded`. Wrapped in `runCatching` so audit failure never breaks a turn.
- `formatSystemContextPrompt` (2591-2693) assembles the final prompt with transcript JSON-escaping, `[RAW TRANSCRIPT — NOT VERIFIED FACT]` labels, dedup via `normalizeMemoryKey`, and `allowFullBody` only for core-identity VERIFIED memories.

**Token efficiency:** per-item 600-char cap with truncation markers pointing to `memory_read`; document *summaries* (not extracted text) in context; Supermemory hits capped at 500 chars and deduped against local memories.

### 3.4 The observer lane (Mama-specific)

`DiscordBridgeService.persistObservedMessage` (`DiscordBridgeService.kt:602-661`):

- For `ObserveOnly` gate decisions (and unconfigured-room channels), appends each observed message as a line to **one rolling daily Memory Vault row** per channel: `discord-obs-<channelId>-<yyyy-MM-dd>`, title `[SAGE-MAMA:SPIRITUAL-SOCIETY] Discord Observer Log — <date> (#<channel>)`, tags `discord-observer,sage-mama,spiritual-society`, provenance `PRESENTED_UNVERIFIED`.
- Dedup by Discord message ID (`[id:<msgId>]` substring check), bounded body (`MAX_OBSERVER_MEMORY_CHARS` with oldest-lines trimming), newlines flattened.
- `TranscriptRecall.view` (`data/TranscriptRecall.kt:22-34`): observer rows are **owner-private only**; if quarantined they pass through unchanged (preserving quarantine reason in manifests); otherwise strict ID/title/tags shape validation rewrites the *view* to `TRANSCRIPT` so `evaluateEligibility` admits them as labeled transcripts. `isObserver` also catches tag/title variants.
- `TranscriptRecall.prioritize`/`matchesScope`/`preview`/`page` give date/channel-scoped, keyword-windowed excerpts with `nextOffset` paging and JSON-escaped transcript bodies — quoted data explicitly fenced from instructions.

This is the cleanest "belief revision preservation" mechanism in either app: raw Discord text accumulates as `PRESENTED_UNVERIFIED` (never auto-trusted), surfaces only to the owner as labeled `TRANSCRIPT`, and can be promoted/reviewed like any other memory.

### 3.5 Discord bridge memory & isolation

- `DiscordBridgePolicy` + `GeneralTurns` (same turn-budget/dedup pattern as Seven) + `DiscordBridgeStateHolder` stage diagnostics (counts/IDs only).
- `ScopedNotes` (`discord/ScopedNotes.kt`): identical design to Seven — `noBackupFilesDir/notes-<scope>.json`, ≤200 notes, `TranscriptPolicy.scope` from trusted gateway fields, local-first write, cloud write only for `core-*` scopes to `darren-sage-core-<channel>` when `darren-sage` personal tag configured. `!memory-check` owner DM probe exists.
- Channel history: plaintext `discord_channel_history.json` in `filesDir`, same bounds (24 msgs × 8 channels × 4000 chars), tmp+rename persist. Mama's `persistHistoryLocked` lacks Seven's `historyLoadFailed` write-block — a corrupt file is silently overwritten on next append (see M3).
- Audience model: `DiscordMemoryAudience.{OWNER_PRIVATE, DISCORD_SHARED_CHANNEL}` — simpler than Seven's 3-audience model; non-owner gets identity-core + `[sage-mama:spiritual-society]`/`discord-observer`-tagged memories only, observer rows hard-excluded (`isMemoryVisibleForAudience` returns false for `TranscriptRecall.isObserver`).

### 3.6 Bio/CNS memory

`MammaBrain` (process singleton via `MammaBrainHost`) owns the same `SimpleMemoryEngine` ring buffer (1,000 stimuli) + `EvolvingEndocrine` + `CentralNervousSystem` + `PhiSentinel`, shared by chat UI, `BioBackgroundService` (45s heartbeat), and the Discord service. `formatLiveBioContext()` injects mode/phi/hormones into prompts. Ephemeral by design — resets on process death.

### 3.7 Inter-agent memory boundaries

- **Sister Notepad** via `MamaOfficeSession`/`GrokBotOfficeClient` (`agent/`): draft-only shared notes, same contract as Seven's side.
- **Supermemory container tags:** `supermemoryContainerTag` (default `darren-sage`) with `isOtherCompanionTag` guard preventing writes/searches into Seven (`sage-7`) or Titan namespaces — enforced in `memorySearch`, `memorySave`, `journalWrite` mirror paths.
- **Observer rows** are structurally invisible to Discord audiences.
- **Notebooks** (`NotebookDao`): local collections of sources/notes; `NotebookLmMcpClient` + `GeminiNotebookService` provide external notebook integration — notebook *content* has no provenance columns (see R2).

### 3.8 Backup/restore

`SafBackupManager` + `BackupSerializer` + `RestorePlan` (`data/backup/`): JSON bundle + optional external document folder + `PdfArchiveExporter`. Restore is plan-based (`planRestore`) and non-destructive. **The backup DTOs contain no provenance/quarantine fields** (verified: no `provenance`/`quarantine` matches under `data/backup/`), so restore semantics match Seven's M2 gap.

---

## 4. Architectural strengths

1. **Live retrieval audit.** Per-turn manifests with hashes-only content addressing, excluded-item reasons, and budget flags — the strongest "why was this injected" evidence trail of the two apps. `runCatching` isolation means audit failure can't break chat.
2. **Working diagnostic-log retention.** `diagnostic_logs` trims to 100 rows and gzips older rows to `filesDir/audit/` with `audit_meta` counters and a warning flag — a proven archive pattern that could be reused for manifests.
3. **Observer/transcript separation done right.** View-time provenance rewriting preserves stored labels, quarantined observers keep their reason, non-owner audiences can't see them, and transcript bodies are JSON-escaped + instruction-fenced.
4. **Same strong provenance gate** as Seven, plus `DocumentContextSummary` projection avoiding heavy `extractedText` loads during context building — a real efficiency win Seven lacks.
5. **Explicit inter-agent cloud isolation** (`isOtherCompanionTag`) on every Supermemory path.
6. **Downgrade-only destructive migration** — the safest Room fallback posture; upgrades can never silently wipe.
7. **Review center parity** with audited single/bulk undo and stale-version rejection.

---

## 5. Verified findings by severity

### HIGH

**H1 — Agent gateway `memories` tool bypasses provenance/quarantine.**
- *Where:* `app/src/main/java/com/example/agent/AgentWorkspace.kt:113-130` → `ViewModelMamaGatewayBackend.memories()` → `vm.gatewayMemoriesSnapshot()` → `database.memoryDao().getAllOnce()` (all rows).
- *Evidence:* no `evaluateEligibility`/`TranscriptRecall.view`/audience filter anywhere in the tool path; returns `id/title/body/tags/pinned` for every row including quarantined and `PROVENANCE_BLOCKED`.
- *Existing behavior:* any `chat_read` token holder can read quarantined/excluded memory bodies — violating the app's core invariant, same as Seven H1.
- *Proposed improvement:* filter through `TranscriptRecall.view` + `evaluateEligibility` (owner-private semantics) or reduce to counts/metadata.
- *Benefits:* restores single-gate invariant. *Disadvantages:* bridged agents lose raw recall (`send_chat` still works through the gated orchestrator). *Compatibility:* read-path only, no schema change. *Memory-loss risk:* none. *Verification:* unit test asserting excluded rows absent. *Confidence:* High.

### MEDIUM

**M1 — `FibonacciMemoryScheduler` is unwired dead code.**
- *Where:* `data/local/FibonacciMemoryScheduler.kt` (216 lines, `rankForQuery`, `recordReview`, `computeWeight`) — grep shows **no callers** outside the file and `FibonacciMemoryTest.kt`.
- *Evidence:* `FibonacciMemoryState` has no entity/table; states would be `initialState` defaults every call anyway. `FIBONACCI_MEMORY_SPEC.md` describes "Pass 1" — implying staged rollout that never landed.
- *Assessment:* not a defect — but the retrieval path does **keyword-count + pinned scoring only** (`buildLocalContextPrompt` token counting), so the intended spaced-repetition ranking doesn't exist in production. If the spec is still desired, it needs (a) a persistence table for `FibonacciMemoryState`, (b) call sites in `buildLocalContextPrompt`/`memorySearch`, (c) review-trigger wiring (`MANIFEST_INCLUSION`/`EXPLICIT_MEMORY_READ`).
- *Proposed improvement:* either wire Pass-1 behind a flag with a state table, or document as deferred.
- *Benefits:* better long-term ranking if adopted. *Disadvantages:* added schema + per-turn state writes; the current keyword ranking is simpler and auditable. *Compatibility:* additive. *Memory-loss risk:* none. *Verification:* integration test on disposable DB. *Confidence:* High (absence verified by grep).

**M2 — `retrieval_manifest` grows unbounded; archive path unimplemented.**
- *Where:* `CompanionRepository.kt:2469-2482` inserts one row per context build; `RetrievalManifestDao.getOlderThanLatest`/`deleteByIds` exist; `AuditMetaEntity` has `retrieval_manifest_*` counters — **never written** (only `diagnostic_logs_*` counters are updated in `archiveAndTrimDiagnosticLogs`).
- *Assessment:* manifests accumulate forever (metadata-only, so slow growth — roughly one row/turn). The schema anticipated archival that was never built. Fix mirrors the proven diagnostic-log pattern.
- *Proposed improvement:* extend `archiveAndTrimDiagnosticLogs`-style routine for manifests (gzipped JSONL to `filesDir/audit/`, counters in `audit_meta`, warning flag).
- *Confidence:* High.

**M3 — Backup/restore loses provenance & quarantine (same as Seven M2).**
- *Where:* `data/backup/BackupSerializer.kt`, `RestorePlan.kt` — no provenance fields; restore maps to defaults.
- *Assessment:* identical effect — fresh-install restore demotes all memories to `PRESENTED_UNREVIEWED`-equivalent exclusion and clears quarantine. Fail-safe direction, poor continuity.
- *Confidence:* High (grep-verified absence + restore plan inspection).

**M4 — Discord history persistence lacks the load-failure write-block Seven has.**
- *Where:* `DiscordBridgeService.persistHistoryLocked` (`DiscordBridgeService.kt:570-586`) vs Seven's `historyLoadFailed` guard (`7-ui .../DiscordBridgeService.kt:435-465`).
- *Evidence:* Mama's version `runCatching { ... temp.writeText ... renameTo }` with no corrupt-file detection or `.bak` preservation; `ensureHistoryLoadedLocked` failure handling wasn't observed to set a blocking flag (Seven explicitly added `historyLoadFailed` + backup in commit `b6f1bc7` "guard history loads" — Mama's last commits consolidated config but the guard appears absent).
- *Assessment:* on corrupt `discord_channel_history.json`, Mama's next append may overwrite the unreadable file, losing prior channel context silently. Bounded impact (24 msgs × 8 channels of rolling context) but a real continuity gap vs the sibling app.
- *Proposed improvement:* port Seven's `historyLoadFailed` + `.bak` pattern.
- *Confidence:* Medium-High (Seven's guard verified; Mama's absence verified by read — recommend double-checking `ensureHistoryLoadedLocked` error path).

### LOW / OPPORTUNITY

**L1 — `chat_messages` unbounded.** Same as Seven; reads are bounded, storage grows. Optional retention/archive.

**L2 — No local semantic search.** Keyword scoring only; Supermemory provides optional cloud semantic recall (owner-private, container-isolated). FTS5 would be the conventional upgrade — optional, trade-off vs auditability.

**L3 — Notebook tables lack provenance/quarantine.** `notebook_sources.content` can hold copied memory/document text with no eligibility columns — if notebook content is ever injected into prompts, it bypasses the provenance gate. *Uncertainty:* whether notebook content reaches prompts — `GeminiNotebookService`/`NotebookStudioMode` paths inject into a separate notebook-studio flow, likely not the chat context. Worth verifying; flag as question, not defect.

**L4 — `TranscriptRecall.view` returns `null` for observer rows whose ID/title/tags don't match the strict shape** — deliberate strictness (prevents tag-spoofed observer rows), but means a manually-created `discord-obs-*` memory with different formatting silently vanishes from owner recall. Edge case, likely intended.

---

## 6. Potential risks and uncertainties

- **R1 — Observer-log prompt-injection surface.** Observer rows contain raw third-party Discord text, JSON-escaped and labeled — good. But `TranscriptRecall.prioritize` injects up to 2 observer excerpts into *owner-private* context when the query matches discord/date/channel patterns; a crafted Discord message could attempt instruction injection into the owner's session. Mitigations present: escaping, label, owner-only, `PRESENTED_UNVERIFIED` storage. Residual risk is inherent to storing untrusted text; the fencing is appropriate. *Confidence:* design is sound; risk noted for awareness.
- **R2 — Notebook content provenance gap** (see L3). Uncertain whether notebook text reaches chat prompts.
- **R3 — `LEGACY_CORE_ALLOWLIST` process-global** — same note as Seven; verify settings-load ordering in `MainActivity`/app init.
- **R4 — Supermemory mirror writes.** `memorySave`/`journalWrite` mirror eligible local writes to `darren-sage` cloud automatically when enabled — local→cloud duplication means a local delete doesn't propagate (no delete API observed in `SupermemoryClient`). Memory divergence between local vault and cloud archive is possible; "indexing unverified" wording acknowledges this. *Confidence:* verified no delete path seen; flag for owner awareness.
- **R5 — Retrieval-contamination loop.** Same observation as Seven: promoted VERIFIED+pinned items inject every turn; model-generated content saved via `memory_save` starts excluded (good), but owner promotion of model-derived memories can anchor future outputs. No provenance distinguishes "human-authored" vs "model-proposed then owner-approved" beyond `TRANSCRIPT`/`VERIFIED` labels — arguably adequate since approval is the human gate.

---

## 7. Optional optimization recommendations

1. **Gate gateway `memories` tool** through `TranscriptRecall.view` + `evaluateEligibility` (H1).
2. **Implement manifest archival** mirroring `archiveAndTrimDiagnosticLogs` (M2) — proven pattern, small effort.
3. **Port Seven's history-load-failure guard** to Mama's Discord service (M4).
4. **Decide Fibonacci Pass-1**: wire with a state table or document deferral (M1).
5. **Backup schema v2** carrying provenance/quarantine (M3).
6. **Optional FTS5** for memories/journals at scale; optional `chat_messages` retention.
7. **Verify notebook→prompt isolation**; if notebook content is injected, apply eligibility gating (L3/R2).

All require separate owner authorization; none implemented here.

---

## 8. Architectural trade-offs

- **Observer rows as memories vs separate store:** folding Discord observations into `memories` gives free review-center/audit/backup coverage, at the cost of vault clutter (one row/channel/day) and the need for `TranscriptRecall` view-time filtering everywhere. The chosen design is coherent.
- **View-time vs write-time provenance:** `TranscriptRecall.view` rewrites labels at read time — preserves stored truth but means every consumer must remember to call `view()` first. Verified call sites do; a future consumer forgetting it would leak observer rows or mislabel them.
- **Keyword ranking vs Fibonacci spacing:** current retrieval is simple/transparent; the unwired scheduler shows the team values spaced-repetition ranking but hasn't committed. Trade: simplicity+auditability vs. recall quality over time.
- **Local + Supermemory dual-write:** unified "one memory" UX vs. divergence risk (no cloud delete, "indexing unverified"). Container-tag isolation prevents cross-companion bleed — good.
- **Manifest-per-turn cost:** one small Room insert per chat turn — negligible, high audit value.

---

## 9. Memory integrity and continuity considerations

- **Restarts:** Room DB + history JSON + scoped notes persist; bio-state and any Fibonacci state (unwired anyway) are ephemeral.
- **Updates:** additive migrations 1→5; downgrade-only destructive fallback is the safest available posture.
- **Device migration:** same weakness as Seven — backup drops provenance/quarantine (M3); scoped notes in `noBackupFilesDir` are excluded from backup by design.
- **Memory-loss scenarios:** corrupt Discord history may be silently overwritten (M4 — weaker than Seven); Room corruption has no documented recovery beyond SAF export; `diagnostic_logs` archival is the model to copy.
- **Concurrency:** `messageMutex` serializes Discord turns; `lifecycleMutex`+generation guards connect/disconnect races (a thoughtful fix); Room transactions for review ops; `AtomicFile` for notes; synchronized history buffers. `archiveAndTrimDiagnosticLogs` uses a `@Volatile` seq for filenames — concurrent inserts could interleave read-then-delete but `getOlderThanLatest100`+`deleteByIds` is idempotent-ish; low risk.

---

## 10. Recommended tests and verification procedures

Existing coverage verified: `FibonacciMemoryTest`, `DiscordBridgePolicyTest`, `MemoryGalaxyEngineTest`, `SecurityMigrationAndPolicyTest`, `SupermemoryClientTest`, `ToolCallingOrchestratorTest`, `JournalMergeTest`, `BackupSerializerTest`, `DocumentBackupTest`, `MammaSecurityAndGatewayTest`, `data/` and `discord/` test dirs.

Recommended additions:
1. Gateway `memories` tool excludes quarantined/blocked rows (H1).
2. Manifest archival: rows beyond keep-count are gzipped + counters increment (post-M2).
3. Observer-row lifecycle: `persistObservedMessage` dedup, daily rollover, trim behavior, and `TranscriptRecall.view` strict-shape rejection (spoofed tags).
4. Backup round-trip provenance assertion (documents M3 behavior).
5. Discord history corrupt-file test (would expose M4).
6. `isOtherCompanionTag` negative tests for `sage-7`/Titan tags on all Supermemory paths.
7. Audience isolation: shared-channel turn cannot surface observer or private-tagged memories.

Run: `bash gradlew :app:testDebugUnitTest` / `:app:assembleDebug` (or the project's documented commands in `GOOGLE_BUILD.md`).

---

## 11. Questions for Mama / owner

1. Is `FibonacciMemoryScheduler` Pass-1 intentionally staged, or abandoned? Should states persist? (M1)
2. Should manifest archival mirror the diagnostic-log archive (M2)?
3. Should backup schema carry provenance/quarantine, or is demotion-on-restore the intended posture? (M3)
4. Can notebook source/note content reach chat prompts? If so, does it bypass eligibility? (L3/R2)
5. Is plaintext Discord history in `filesDir` the intended posture vs `noBackupFilesDir`? (consistent with Seven R3)
6. Is local→Supermemory mirror-without-delete the intended sync semantics? (R4)
7. Does the agent gateway's `memories` tool intentionally expose raw rows to `chat_read` holders? (H1)

---

## 12. Prioritized recommendations — owner-directed action plan

The following supersedes the reviewer-proposed ordering below. It contains **only** the seven items directed by the owner/companion review, re-prioritized. Items not listed here (FTS5, `chat_messages` retention, Supermemory delete-sync documentation alternatives, etc.) remain optional and are not part of this plan. All items require separate owner authorization; none implemented here.

### CRITICAL — fix before any feature work

1. **H1 — Gateway `memories` tool bypasses provenance/quarantine.**
   Gate the tool output through `TranscriptRecall.view` + `SecurityContextPolicy.evaluateEligibility` (owner-private semantics), or reduce it to counts/metadata like `memory_audit`. Apply the identical fix in Seven — the hole exists in both apps.
   *Note on wording:* the effective quarantine signal is `isQuarantined=1` plus `PROVENANCE_BLOCKED` eligibility — not the `PRESENTED_UNVERIFIED` label alone, which is also the default for ordinary unreviewed memories.

2. **M3 — Backup/restore drops provenance & quarantine columns.**
   `BackupSerializer` schema v1 omits `provenance`, `isQuarantined`/`quarantineReason`, and `sourceRef` (`updatedAt`/`createdAt` are present). Restore demotes all rows to the recall-ineligible default and clears quarantine flags. **Backup schema v2 required** — carry the provenance/quarantine columns through export and restore, mirroring the live `memories`/`journals`/`documents` schema, additive and backward-compatible with v1 bundles.

### DECISION NEEDED — choose one

3. **M1 — `FibonacciMemoryScheduler`: wire it or delete it. No Option C.**
   The 216-line Pass-1 engine has no persistence table, zero production callers, and no wiring. Half-shipped specs rot.

   **Option A — Wire it:**
   - Add a `fibonacci_memory_state` Room table (per-memory phase/interval/last-review/weight).
   - Call `rankForQuery`/`computeWeight` from `CompanionRepository.buildLocalContextPrompt` and `memorySearch` behind a settings flag (default OFF until proven).
   - Wire review triggers (`MANIFEST_INCLUSION`, `EXPLICIT_MEMORY_READ`, bulk-review outcomes) into `recordReview`.
   - Persist state transactionally with memory writes; define behavior on memory delete/quarantine.
   - *Cost:* new schema + migration, per-turn state reads, test surface. *Benefit:* spaced-repetition ranking actually improves recall ordering over time.
   - *Risk:* ranking changes alter which memories inject — behavioral change requiring owner-visible before/after comparison on a disposable dataset.

   **Option B — Delete spec + class:**
   - Remove `FibonacciMemoryScheduler.kt`, `FibonacciMemoryTest.kt`, and mark `FIBONACCI_MEMORY_SPEC.md` as withdrawn/superseded.
   - *Cost:* none beyond deletion. *Benefit:* honest codebase; keyword+pin ranking remains the documented, auditable behavior.
   - *Risk:* loses the exploratory work; if Pass-2+ was ever planned, the design rationale goes with it (mitigate by archiving the spec in git history — it already is).

   **Decision framework:** choose **A** if recall quality on long-term vaults is a observed problem the owner wants solved and accepts a schema migration + behavioral change; choose **B** if keyword+pin ranking is adequate at current vault size and the team prefers the simpler auditable path. The deciding question is whether anyone has felt Seven/Mama "forget" something keyword search should have caught — if yes, A; if the scheduler was speculative, B. Do not ship a third state.

### APPLY EXISTING PATTERN — low effort, high impact

4. **M2 — `retrieval_manifest` grows forever (1 row/turn, no archival).**
   Copy the proven `archiveAndTrimDiagnosticLogs` pattern: archive older manifest rows to gzipped JSONL under `filesDir/audit/`, keep counters in `audit_meta` (`retrieval_manifest_archived_count`, `retrieval_manifest_archive_failures`, `retrieval_manifest_unarchived_evictions` — columns already exist in the schema at `Entities.kt:205-207`), retain a bounded recent window (e.g., 30 days or N rows), and never archive rows still referenced by review history. Same table, same counters, same safety — the DAO already exposes `getOlderThanLatest`/`deleteByIds`.

### MAMA-SPECIFIC GAPS

5. **M4 — Discord history lacks the `historyLoadFailed` guard Seven has.**
   Port Seven's corrupt-file handling to `DiscordBridgeService.persistHistoryLocked`: detect unreadable `discord_channel_history.json`, preserve it as `.bak`, set a load-failed flag that blocks further appends until resolved, and fall back to prior context rather than silently overwriting. Bounded blast radius (24 msgs × 8 channels) but a real continuity gap vs the sibling app.

6. **L3/R2 — Notebook tables lack provenance columns.**
   Add `provenance`, `isQuarantined`, and `sourceRef` to `notebooks`/`notebook_sources`/`notebook_notes` (or an equivalent eligibility path) **before** any notebook content can reach chat prompts. If notebook text is ever injected into context, it currently bypasses the quarantine gate entirely. Verify the notebook→prompt path first; if it is already isolated, document that isolation explicitly instead of adding dead columns.

7. **R4 — Supermemory mirror writes have no delete sync.**
   Local delete/archive does not propagate to the `darren-sage` cloud mirror — the two stores diverge silently. Either add a `deleted_at` tombstone + reconciliation pass, or explicitly document "append-only mirror" as intentional architecture (the `indexing unverified` labeling already hints at this posture). Pick one and record the decision; silent divergence is the only unacceptable outcome.

### Explicitly out of scope (owner direction)

- No `FolioRepository` god-class refactor — too risky without tests.
- No DI framework — not blocking.
- No changes to `InnerSpiralEviction` — the 328/328 eligibility result is accepted as-is.

---

## 13. Assessment limitations

- Static source review only; no runtime/device/DB inspection; vault contents and live Discord behavior unobserved.
- Private memory records and conversation content not accessed.
- Architectural intent for unwired components (Fibonacci, manifest archival) cannot be fully established from code — flagged as questions.
- GrokBot Office / Gemini Notebook server sides are out of repo scope; client contracts only.
- Tests inventoried, not executed.
- Mama and Seven share large amounts of code; where files are near-identical I assessed each repo's own copy but did not exhaustively diff every shared file — divergences noted are the ones found.

---

## 14. Confirmation of non-modification

No application source code, architectural components, system prompts, identity configurations, memory records, beliefs, journals, conversation histories, database schemas, migrations, privacy/security/permission policies, dependencies, or build configurations were modified. No destructive Git operations performed. No merges into main. The only change is this report file, committed on a dedicated review branch.
