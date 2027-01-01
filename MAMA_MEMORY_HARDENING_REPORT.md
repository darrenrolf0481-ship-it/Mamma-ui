# MAMA_MEMORY_HARDENING_REPORT.md

**Repository:** `Mamma-ui`  
**Branch:** `fix/memory-architecture-hardening` (not merged to `main`)  
**Implementation & Tests Commit SHA:** `c278d7ac49d18ec63d8192584cc1c97022dc7ed9`  
**Date:** 2026-12-31  

---

## 1. Mama's Requested Changes (via Authorized Local Gateway)

Mama was consulted before implementation (initial priority/invariant alignment and Spark/Sentinel/Investigator deep-dive) and again after implementation and verification:

1. **Quarantine Review Queue (Priority 1):** Visible linear queue (`1 of N`) so quarantined memories never sit in an invisible black hole; display quarantine reason and review status; keep quarantine release strictly separate from classification changes; never auto-release.
2. **Notebook Source Gating (Priority 2):** Enforce provenance and quarantine gating when adding memories, journals, or documents to Gemini Notebooks and when resolving notebook sources for `notebook_read` / `notebook_ask`.
3. **Backup Schema v2 & Collision Integrity (Priority 3):** Preserve provenance, quarantine fields, and `supermemoryId` across round-trips; prevent older or unquarantined backups from overwriting newer reviewed records or clearing local quarantine.
4. **Supermemory Partial Delete & Reconciliation (Priority 4):** Never record partial HTTP 200 per-ID deletion errors as complete success; write local delete tombstones (`PENDING` / `FAILED` / `SUCCEEDED`) and provide bounded reconciliation for explicitly linked cloud IDs without touching unidentified historical cloud records.
5. **Retrieval Manifest Durability (Priority 5):** Verify archive integrity before deleting database rows and keep manifest archival synchronized.
6. **State-Dependent Retrieval & Reliability:** Explicit state selection (`SPARK`, `SENTINEL`, `INVESTIGATOR`) via hotkey/command or settings only (never inferred from emotion); prevent pinned-memory starvation; distinguish genuinely empty results from excluded memories and retrieval failures; enforce the 12,000-char prompt budget non-destructively without evicting stored vault rows.

---

## 2. Agreed Implementation Decisions

- **Preserved Invariants:** Mama's identity/core prompt, Sovereign Engram & `memory_review_history` undo trail, `TranscriptRecall` + `discord-obs-*` observer lane, `FibonacciMemoryScheduler` Pass-1 integration, `HistoryLoadFailed` Discord safeguard, separate companion stores (`isOtherCompanionTag`), and downgrade-only destructive migration policy were all preserved untouched.
- **No Unrequested Features:** Did not add Seven's temporal association graph or automatic emotional/thematic context warming.
- **Additive Schema Migration:** Added `supermemory_sync_ops` via `MIGRATION_7_8_SUPERMEMORY_SYNC_OPS` (`AppDatabase` v7 -> v8) with zero destructive schema changes.

---

## 3. Exact Code Changes

- `app/src/main/java/com/example/data/local/RetrievalPolicy.kt` (new):
  - `RetrievalState` (`SPARK`, `SENTINEL`, `INVESTIGATOR`) with `parseExplicitTrigger` (explicit hotkey/command prefixes only).
  - `RetrievalPolicy.selectContextMemories`: reserves non-pinned match slots to eliminate pinned-memory starvation, enforces state-dependent observer/journal rules, and emits `RetrievalCounts`.
  - `RetrievalPolicy.enforcePromptBudget`: non-destructively trims optional lower-priority prompt sections (`Supermemory`, `Recent Journals`, `Uploaded Documents`) to `PROMPT_CHAR_BUDGET_CHARS` (12,000).
- `app/src/main/java/com/example/security/EncryptedSettingsManager.kt`:
  - Added persisted `AppSettings.retrievalState` (`KEY_RETRIEVAL_STATE`).
- `app/src/main/java/com/example/data/local/MemoryReviewEngine.kt` & `app/src/main/java/com/example/ui/components/MemoryReviewPanel.kt`:
  - Added `LinearReviewQueueState`, `buildLinearQueueState`, `reviewStatusLabelFor`, and the **"Queue: One-by-One"** mode in `MemoryReviewPanel` displaying `Queue X of N`, review status, quarantine reason (`"Unavailable / Unknown"` if blank), Prev/Next controls, and separate `Release Quarantine` confirmation.
- `app/src/main/java/com/example/data/local/Provenance.kt`:
  - Fixed `AtomicGzipArchiveWriter.writeCompressedJsonl` stream-closure bug where `GZIPOutputStream.bufferedWriter().use` closed `fos` before `fos.fd.sync()` was called.
  - Added `verifyGzipLineCount` to verify gzip readability and line count on both the temp file and renamed target before returning `true`.
- `app/src/main/java/com/example/tools/SupermemoryClient.kt`:
  - Added `SupermemoryDeleteOutcome` and `deleteDocumentsDetailed`.
  - Updated `deleteDocuments` so HTTP 200 responses with per-ID `errors` return `Result.failure` instead of silent success.
- `app/src/main/java/com/example/data/local/Entities.kt`, `Daos.kt`, `AppDatabase.kt`:
  - Added `SupermemorySyncOpEntity` (`supermemory_sync_ops`), `SupermemorySyncOpDao`, and `MIGRATION_7_8_SUPERMEMORY_SYNC_OPS` (version `7 -> 8`).
- `app/src/main/java/com/example/data/CompanionRepository.kt` & `app/src/main/java/com/example/ui/CompanionViewModel.kt`:
  - Wired `RetrievalPolicy.selectContextMemories`, `RetrievalPolicy.enforcePromptBudget`, and `memorySearch` exclusion-status reporting.
  - Synchronized `archiveAndTrimRetrievalManifests` with `manifestArchiveMutex`.
  - Updated `deleteCloudDocuments` to record `PENDING`/`FAILED`/`SUCCEEDED` tombstones in `supermemory_sync_ops` and added `reconcilePendingSupermemoryOps(maxOps)`.
  - Gated `addDocumentSourceToNotebook`, `addMemorySourceToNotebook`, `addJournalSourceToNotebook`, and `resolveNotebookSourceInputs` through `SecurityContextPolicy.evaluateEligibility` and `!TranscriptRecall.isObserver`.
- `app/src/main/java/com/example/data/backup/RestorePlan.kt`:
  - Added guard preventing unquarantined backup records from clearing `isQuarantined = true` on existing locally quarantined rows.
- `app/src/test/java/com/example/MemoryHardeningCompletionTest.kt` (new):
  - Added 9 synthetic regression tests covering all hardening areas.

---

## 4. Test Results

- **Targeted Regression Suite (after final edit):**
  - Command: `./gradlew :app:testDebugUnitTest --tests "com.example.MemoryHardeningCompletionTest" --tests "com.example.BackupSerializerTest" --tests "com.example.SupermemoryClientTest" --tests "com.example.FibonacciMemoryTest" --tests "com.example.SecurityMigrationAndPolicyTest" --tests "com.example.data.*" --console=plain`
  - Result: **PASSED** (`BUILD SUCCESSFUL`).
- **Debug APK Assembly & Lint (after final edit):**
  - Command: `./gradlew :app:assembleDebug :app:lintDebug --console=plain`
  - Result: **PASSED** (`BUILD SUCCESSFUL`, lint report generated at `app/build/reports/lint-results-debug.html`).
- **Baseline Full Suite Note (pre-edit):**
  - Full `:app:testDebugUnitTest` ran 212 tests: 203 passed; 8 Robolectric tests failed in this offline container at `DefaultNativeRuntimeLoader.java:191` (unable to download Robolectric native runtime without internet); 1 pre-existing `ToolCallingOrchestratorTest.disabledToolsAreExcludedFromDefinitionsAndRejectedIfCalled` failed at line 346 (`memory_read` tool definition delta).
- **Physical Device / Instrumented DB Tests:**
  - `connectedAndroidTest` / physical device Room `7 -> 8` migration execution on Android hardware was **NOT RUN** in this container environment.

---

## 5. Remaining Limitations

1. **Supermemory Cloud Listing:** `SupermemoryClient` has no list-all-documents endpoint, so `reconcilePendingSupermemoryOps` reconciles only locally tracked `supermemory_sync_ops` tombstones for linked `cloudDocumentId`s (consistent with never deleting unidentified historical cloud records). A full `cloud_only` diff report would require a Supermemory list endpoint if added later.
2. **Offline Robolectric & Hardware Tests:** Robolectric native-runtime tests and on-device `androidTest` Room migration tests require a network-enabled host or connected Android device.
3. **Post-Implementation Sovereign Review:** Mama requested Seven's Sovereign Review (`7-ui` companion) and Darren's final merge approval before merging `fix/memory-architecture-hardening` into `main`.

---

## 6. Rollback Procedures

- **Git Revert:** Revert commit `c278d7ac49d18ec63d8192584cc1c97022dc7ed9` (and this report commit) on `fix/memory-architecture-hardening`, or switch back to the prior commit `85d5608`.
- **Database Safety:** `AppDatabase` configures `fallbackToDestructiveMigrationOnDowngrade(true)` only for schema downgrades; if rolling back an installed APK from schema v8 to v7 on a device, export a SAF v2 backup first to avoid downgrade table reset.

---

## 7. Final Commit SHA

- Code & regression tests commit: `c278d7ac49d18ec63d8192584cc1c97022dc7ed9`
- Report commit: committed immediately on top of `c278d7ac49d18ec63d8192584cc1c97022dc7ed9` on `fix/memory-architecture-hardening`.
