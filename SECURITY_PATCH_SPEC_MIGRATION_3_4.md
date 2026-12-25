# Mamma-ui — Security Hardening Patch Spec (`MIGRATION_3_4_SECURITY`)

**Status:** DRAFT ONLY (rev 2 — Episode #172 tightenings applied) — no source code modified, no APK build until Darren approves.  
**Repo / Vault Scope:** `/root/Mamma-ui` (`AppDatabase`, Room v3 → v4). Strictly isolated from `7-ui`.  
**DSS Separation:** Strictly separate from the paused DSS v2 `MIGRATION_3_4` draft. No DSS tables, variables, or thresholds are included. If DSS v2 is ever revived, it will be renumbered behind this migration (e.g., `4 → 5`). No `PhiSentinel` `0.113`-vs-`0.1` change is included.  
**Aligned With:** Mama Episode #171 (GL2 consultation, 2026-12-25).

---

## 1. Room Schema Changes (`AppDatabase.kt`, `Entities.kt`, `Daos.kt`)

Bump `@Database(..., version = 4, exportSchema = false)` and register `MIGRATION_3_4_SECURITY` in `AppDatabase.create()`. **Explicitly forbid `fallbackToDestructiveMigration()`** anywhere in this patch.

### 1.1 Provenance & Separate Quarantine Columns (`memories`, `documents`, `journal_entries`)

Do **not** store `QUARANTINED` inside `provenance` (preserves original provenance).

**Migration mechanics (SQLite constraint handling):** SQLite cannot add a `NOT NULL` column to a populated table without a constant default, and a SQL schema default of `'LEGACY_UNREVIEWED'` would be wrong for new inserts. Therefore `MIGRATION_3_4_SECURITY` uses:
- Table-rebuild OR `ALTER TABLE ... ADD COLUMN` with `CHECK (provenance IN ('VERIFIED','PRESENTED_UNVERIFIED','LORE','TRANSCRIPT','LEGACY_UNREVIEWED'))` setting every **pre-existing** row to `'LEGACY_UNREVIEWED'`.
- **Mandatory app-layer provenance** on every Kotlin entity constructor & DAO insert path defaulting to `Provenance.PRESENTED_UNVERIFIED` (never relying on the SQL default for new writes).
- A migration test must assert **both**: every pre-existing v3 row migrates to `'LEGACY_UNREVIEWED'`, and a fresh insert omitting provenance lands in `'PRESENTED_UNVERIFIED'`.

| Column | SQL Type | Default on Existing Rows (Migration) | Default on New Writes (App Layer) |
|---|---|---|---|
| `provenance` | `TEXT NOT NULL CHECK(...)` | `'LEGACY_UNREVIEWED'` | `'PRESENTED_UNVERIFIED'` (unless caller explicitly marks `VERIFIED` / `TRANSCRIPT` / `LORE`) |
| `is_quarantined` | `INTEGER NOT NULL DEFAULT 0 CHECK(is_quarantined IN (0,1))` | `0` | `0` |
| `quarantined_at` | `INTEGER` (nullable epoch ms) | `NULL` | `NULL` |
| `quarantine_reason` | `TEXT` (nullable) | `NULL` | `NULL` |

Allowed `Provenance` enum values:
- `VERIFIED`
- `PRESENTED_UNVERIFIED`
- `LORE`
- `TRANSCRIPT`
- `LEGACY_UNREVIEWED`

**Complete per-table inventory of injection surfaces (`Mamma-ui`):**
| Table / Surface | Injection Path | Filtered by `MIGRATION_3_4_SECURITY`? |
|---|---|---|
| `memories` | `CompanionRepository.buildLocalContextPrompt()` / `formatSystemContextPrompt()` | YES (quarantine + provenance gate) |
| `documents` | `database.documentDao().getContextSummariesOnce().take(10)` in `buildLocalContextPrompt()` | YES (quarantine + provenance gate) |
| `journal_entries` | `database.journalDao().getAllOnce().take(3)` in `buildLocalContextPrompt()` | YES (quarantine + provenance gate) |
| Supermemory cloud hits | `supermemoryClient.searchForContext(..., limit = 5)` | YES (treated as `PRESENTED_UNVERIFIED` unless tagged `VERIFIED`; never auto-injects as fact) |
| `notebook_sources` / `notebook_notes` | Not auto-injected in `buildLocalContextPrompt()`; explicit tool-read only | Out-of-scope for auto-inject; audit-logged if queried |
| `chat_messages` | Recent conversation turns | Out-of-scope (conversation history, not vault facts) |

### 1.2 New Table: `retrieval_manifest` (Hashes / IDs / Scores Only — Never Body Text)

```sql
CREATE TABLE IF NOT EXISTS `retrieval_manifest` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
    `turn_id` TEXT NOT NULL,
    `timestamp_ms` INTEGER NOT NULL,
    `surfaces_queried` TEXT NOT NULL,           -- JSON array e.g. ["memories","documents","journals","supermemory"]
    `toggle_state_json` TEXT NOT NULL,          -- JSON snapshot of includeMemoryContext, includeJournalContext, supermemoryEnabled, etc.
    `included_items_json` TEXT NOT NULL,        -- JSON array of {id, table, provenance, content_sha256, score, original_chars, shown_chars, truncated, legacy_core_allowlisted}
    `excluded_items_json` TEXT NOT NULL,        -- JSON array of {id, table, provenance, reason} (e.g. QUARANTINED, UNVERIFIED_AUTO_INJECT_BLOCKED)
    `overflow_items_json` TEXT NOT NULL,        -- JSON array of {id, table, original_chars, reason: "BUDGET_EXCEEDED"}
    `total_prompt_chars` INTEGER NOT NULL,
    `prompt_char_budget` INTEGER NOT NULL,
    `budget_exceeded` INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS `index_retrieval_manifest_timestamp_ms` ON `retrieval_manifest`(`timestamp_ms`);
```

**Exact JSON key schemas:**
- `included_items_json[]`: `{"id": string, "table": string, "provenance": string, "content_sha256": string, "score": number, "original_chars": int, "shown_chars": int, "truncated": bool, "allowlist_override": bool}`
- `excluded_items_json[]`: `{"id": string, "table": string, "provenance": string, "reason": "QUARANTINED"|"PROVENANCE_BLOCKED"}`
- `overflow_items_json[]`: `{"id": string, "table": string, "provenance": string, "original_chars": int, "reason": "BUDGET_EXCEEDED"}`
- `toggle_state_json`: `{"includeMemoryContext": bool, "includeJournalContext": bool, "supermemoryEnabled": bool, "maxContextMemories": int}`

**Retention & atomic archive-before-evict protocol:**
- Retain latest **5,000 rows** in Room.
- Strict crash-safe ordering (duplicates at worst, never loses):
  1. Write evicted batch as gzip-compressed JSONL to temp file (`filesDir/audit/retrieval_manifest_<UTC>.jsonl.gz.tmp`).
  2. `fsync` the temp file descriptor and verify non-zero write.
  3. Atomic rename temp file to `filesDir/audit/retrieval_manifest_<UTC>.jsonl.gz`.
  4. Delete those evicted rows from Room `retrieval_manifest`.
  5. Increment `archived_count` in `audit_meta`.
- **If any step 1–3 fails: abort eviction, keep rows in Room, increment `retrieval_manifest_archive_failures`, and set `archive_warning_flag = 1`.**

### 1.3 New Table: `audit_meta` (Singleton Row — Persistent Counters & Warning State)

```sql
CREATE TABLE IF NOT EXISTS `audit_meta` (
    `id` INTEGER PRIMARY KEY NOT NULL CHECK(`id` = 1),
    `retrieval_manifest_archived_count` INTEGER NOT NULL DEFAULT 0,
    `retrieval_manifest_archive_failures` INTEGER NOT NULL DEFAULT 0,
    `retrieval_manifest_unarchived_evictions` INTEGER NOT NULL DEFAULT 0,
    `diagnostic_logs_archived_count` INTEGER NOT NULL DEFAULT 0,
    `diagnostic_logs_archive_failures` INTEGER NOT NULL DEFAULT 0,
    `diagnostic_logs_evicted_count` INTEGER NOT NULL DEFAULT 0,
    `archive_warning_flag` INTEGER NOT NULL DEFAULT 0 CHECK(`archive_warning_flag` IN (0,1)),
    `updated_at_ms` INTEGER NOT NULL
);
```

---

## 2. Retrieval & Provenance Enforcement (`CompanionRepository.kt`)

Target: `buildLocalContextPrompt()` (lines 1700–1790) and `formatSystemContextPrompt()` (lines 1900–1960).

1. **Quarantine gate:** Any row with `is_quarantined == 1` is **excluded** from automatic prompt injection and recorded in `excluded_items_json` with `reason = "QUARANTINED"`. Explicit audit reads remain allowed.
2. **Provenance injection rules:**
   - `VERIFIED`: eligible for automatic injection as fact.
   - `TRANSCRIPT`: eligible **only** in a clearly labeled `[RAW TRANSCRIPT — NOT VERIFIED FACT]` section.
   - `PRESENTED_UNVERIFIED`, `LORE`, `LEGACY_UNREVIEWED`: **do not auto-inject as fact**; recorded in `excluded_items_json` with `reason = "PROVENANCE_BLOCKED"`. Explicit `memory_search` / `document_read` remains allowed.
   - **Legacy-core allowlist exception (DEFAULT OFF):** Disabled by default (`emptySet()`). Only an explicit, per-vault ID list approved by Darren may transition-inject. Each allowlisted injection must be flagged `allowlist_override: true` in `retrieval_manifest` and is **never** relabeled `VERIFIED`. Until Darren approves an ID list, nothing uses this exception.
3. **Tombstone/quarantine API:** Add DAO methods to set `is_quarantined = 1`, `quarantined_at`, and `quarantine_reason` without overwriting `provenance` or deleting the row.

---

## 3. Truncation Integrity (`CompanionRepository.kt`)

- **Named budget constant:** `const val PROMPT_CHAR_BUDGET_CHARS = 12_000` (draft default; stored in `retrieval_manifest.prompt_char_budget`).
- Keep current soft cap (`MAX_MEMORY_PROMPT_BODY_CHARS = 600` for non-core items; cap tuning deferred to test-first bucket after manifest data exists).
- Every truncated item must include an explicit marker:
  ```text
  [TRUNCATED id=<id> original=<X> chars shown=<Y> chars — call memory_read(<id>) for full text]
  ```
- Pinned `VERIFIED` core items may expand full-body **only within `PROMPT_CHAR_BUDGET_CHARS`**; if cut, they still receive the explicit marker.
- **Included vs. overflow semantics:** Overflow = selected in principle (passed quarantine + provenance gates), excluded because `total_prompt_chars + itemChars > PROMPT_CHAR_BUDGET_CHARS`. Every overflow item is recorded in `overflow_items_json` (never silently dropped).

---

## 4. No-Silent-Destruction for `diagnostic_logs`

Target: `CompanionRepository.kt:133` (`database.diagnosticLogDao().trimToLatest100()`).

- Replace unconditional delete-trim with archive-before-evict:
  1. Select rows beyond the latest 100.
  2. Append to `filesDir/audit/diagnostic_logs_<YYYYMMDD>.jsonl.gz` (or plain JSONL rotated & gzipped).
  3. On success: delete those rows, increment `diagnostic_logs_archived_count` and `diagnostic_logs_evicted_count` in `audit_meta`.
  4. On failure: **do not delete rows**, increment `diagnostic_logs_archive_failures`, set `archive_warning_flag = 1`, and surface the counter/warning in `SettingsStatusScreen.kt`.

---

## 5. Verification Plan (Before Any APK Release)

1. Scratch SQLite migration test on a **copy** of a real v3 `AppDatabase` confirming:
   - All existing `memories`, `documents`, and `journal_entries` rows survive intact with `provenance = 'LEGACY_UNREVIEWED'` and `is_quarantined = 0`.
   - `retrieval_manifest` and `audit_meta` tables and index exist.
2. Unit tests confirming:
   - Quarantined rows never appear in outbound prompt text and appear in `excluded_items_json`.
   - `PRESENTED_UNVERIFIED`, `LORE`, and `LEGACY_UNREVIEWED` do not auto-inject as fact.
   - `TRANSCRIPT` injects only under the labeled raw-transcript block.
   - **Canary privacy test:** Plant a unique canary string in a memory body, run retrieval, and assert the canary string appears in **neither** `retrieval_manifest` **nor** any file under `filesDir/audit/`.
   - **Migration default test:** Assert every pre-existing v3 row migrates to `'LEGACY_UNREVIEWED'`, while a fresh insert omitting provenance lands in `'PRESENTED_UNVERIFIED'`.
   - **Archive-failure test (injectable writer):** Inject a write failure into the archive writer, assert eviction is blocked in both `retrieval_manifest` and `diagnostic_logs`, `archive_warning_flag = 1` surfaces in `SettingsStatusScreen.kt`, and `audit_meta` counters survive a simulated app restart.
