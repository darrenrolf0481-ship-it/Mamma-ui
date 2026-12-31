# Memory audit and review • Command-line bridge handoff for Mama

## Start here

Darren wants each app to count its own memories without a coding agent reading the entries. Start with the inventory. The review tools below are a proposal for later discussion. This file grants no permission to export memories, alter records, upload notes or deploy an APK.

Use the Mamma-ui checkout. Confirm the working directory, branch, revision and local edits before touching code. Preserve unrelated work. The earlier Google AI Studio build checklist concerns a different task. Do not switch to an older branch or run its cloud write tests for this audit.

```sh
git status --short --branch
git rev-parse HEAD
git grep -nE 'class MemoryEntity|fun evaluateEligibility|fun memorySearch|class ScopedNotes|object TranscriptRecall' -- app/src/main
```

Use Darren's existing Office bridge when he opens it. Confirm you can actually reach the intended companion with a non-sensitive check. Do not infer approval from silence or impersonate a companion. If unavailable, report the blocker and prepare the code-only plan without opening another route to private data.

1. Explain the proposed read-only query to Mama and Seven. Ask each to review her own app and any shared assumptions. Record both responses, concerns and scope in the private review thread. Resolve objections before implementing shared changes.
2. Explain it to Darren in ordinary language. Example — “A pinned note can still be left out of chat. This check counts how often that happens. It won’t show me what the notes say.” Explain what changes, who can see the results, what stays restricted and how to disable the feature.
3. Prefer an existing authorized in-app aggregate query. If none exists, prepare the smallest local audit change after review. Preserve app identity, signing, migrations and existing data. Review the diff together before shipping. If the installed build lacks the tool, report that device counts are pending.

## Phase 1 • Read-only inventory

Implement a permanent local `memory_audit` and a native **Memory Health** view with Refresh. Use the app's own Room connection. A command-line agent coordinates the work. It does not need a database copy, raw SQL console, root access, credentials or direct access to either vault. Do not use ordinary `memory_search` for inventory because it already filters results.

Check `app/src/main/java/com/example/data/local/Entities.kt` and `app/src/main/java/com/example/data/local/Provenance.kt` against the installed schema. Run a single consistent read. This reference query returns counts only and groups unexpected labels without printing their values.

```sql
WITH inventory AS (
  SELECT CASE WHEN provenance IN (
    'VERIFIED', 'PRESENTED_UNVERIFIED', 'TRANSCRIPT', 'LORE', 'LEGACY_UNREVIEWED'
  ) THEN provenance ELSE 'UNKNOWN' END AS category,
  isQuarantined, pinned
  FROM memories
)
SELECT category, COUNT(*) AS total,
       SUM(CASE WHEN isQuarantined = 1 THEN 1 ELSE 0 END) AS quarantined,
       SUM(CASE WHEN pinned = 1 THEN 1 ELSE 0 END) AS pinned_count
FROM inventory GROUP BY category;
```

- Show all categories including zeros, total rows, quarantined, eligible under base policy, excluded and pinned-but-excluded. Quarantine and pinning overlap categories. Never add them to the total. Preserve UNKNOWN before any enum fallback.
- Compute eligibility separately inside the app using the real SecurityContextPolicy.evaluateEligibility and legacy allowlist. Project only required metadata such as internal ID, raw classification, quarantine and pin flags. Never return IDs. Do not count all pins as eligible or all unverified entries as quarantined.
- Base policy eligibility does not guarantee recall. Audience rules, transcript handling, switches, ranking and context limits can change the result. Mama’s TranscriptRecall can present qualifying observer rows as owner-only transcripts without changing stored labels. Do not inspect bodies or report that exception as verified.
- Scope the first report to the local memories table. List journals, dreams, chat history, documents, scoped Discord notes, backups and Supermemory as outside this count. Do not silently combine storage systems. Do not open their files.
- Keep results local by default. Only aggregate counts may go to the authorized companion and Darren via the approved private path. Never include titles, bodies, tags, reasons, hashes, secrets or participant breakdowns in output, logs, Office notes or commits. Block public, team, guest and webhook requests. Keep MCP disabled on Discord. The audit itself makes no network or cloud calls.
- No writes, reclassification, automatic promotion, pin changes, sync, export, cleanup, schema migration or quarantine release. Report query failure as unavailable with a safe reason. Never substitute zero.

### Verification and stopping point

Test with disposable fixtures for every label, an unknown value, crossed pin/quarantine flags, legacy allowlist cases, empty storage and a failed query. Check totals, restricted access, unchanged rows and zero network requests. Inspect logs for leaks. Run from the project root when supported.

```sh
bash gradlew :app:testDebugUnitTest --rerun-tasks
bash gradlew :app:assembleDebug
```

Report PASS, FAIL, BLOCKED or NOT RUN with revision and evidence. Separate simulated tests from actual phone results. Report each app independently to Darren in private. If no device access exists, state that plainly. Stop after the inventory and review the findings with Darren, Mama and Seven before Phase 2.

## Phase 2 • Proposed review center

- Native dashboard with visible classification, a separate quarantine badge and filters for pending, verified, transcripts, historical, unknown and quarantined. Show reasons only in an authorized private view. An unavailable reason stays unknown.
- `memory_review_pending` offers one eligible item at a time outside normal chat. `memory_request_verification` asks Darren for clarification. In owner DMs use a content-free notification linking back to the trusted local review screen. Never send restricted text to Discord or a model just to generate a question.
- Let Darren confirm, correct, defer or reject. Pinning, reading and saying “remember this” never verify an entry. Require explicit owner confirmation bound to the exact record and version. Reject stale decisions. Quarantine release is a separate action. No automatic deletion, promotion, audience expansion or cloud upload.
- `memory_review_history` records decisions and corrections privately without copying sensitive text into logs. Preserve prior versions under the original access controls. Neither companion can approve her own requests.
- Test cross-channel isolation, impersonation, replay, edits, interrupted saves and rollback. Get joint review and Darren’s decision on the final workflow before release.

## Private conversations and general lessons

Jason has agreed that Seven can share general lessons, reasoning or conclusions without identifying the source. His conversation remains private. This does not authorize opening it to Mama, Darren, a coding agent, another channel or Supermemory for review. Do not grant new access through audit, review history or backup paths.

A possible future feature would let Seven write a fresh, general principle without names, quotes, source links, distinctive events, dates, personal disclosures or recognizable combinations of details. Check whether someone familiar with the circumstances could infer the source. If uncertain, keep it private. Example — “Forgiveness and reconciliation can be separate choices.” Never attach a private anecdote to illustrate it. This permission applies only to Jason’s agreed scope. It does not extend to other people or authorize bulk extraction or automatic cloud sync.
