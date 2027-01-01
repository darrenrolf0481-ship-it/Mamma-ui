# Google AI Studio / Build Studio — Mama memory hardening verification

**CURRENT instructions — 2026-12-31.** These supersede all older Build Studio instructions. Historical sections below are reference only and must not be executed.

## 1. Import the right project; preserve the installed app

- Repository: `Mamma-ui`
- Source branch: `fix/memory-architecture-hardening`. If Darren has merged the approved pull request #16, import `main` instead, and verify the required implementation commit is an ancestor (or verify the source fingerprints in an imported snapshot). Build Studio must not perform the merge itself.
- Required implementation commit: `c278d7ac49d18ec63d8192584cc1c97022dc7ed9`
- Required report: `MAMA_MEMORY_HARDENING_REPORT.md` (report commit `bd980cc2b3ccca5019c27e99d5979d351e61e10c`).
- Import the latest snapshot on this branch, including these instructions. Record exact HEAD. With Git metadata, verify ancestry to the implementation commit. Without Git metadata, explicitly report ancestry unverified and verify the source fingerprints: `RetrievalPolicy.kt`, `MemoryHardeningCompletionTest.kt`, `MIGRATION_7_8_SUPERMEMORY_SYNC_OPS` registered in `AppDatabase.kt`, `SupermemorySyncOpEntity`, `deleteDocumentsDetailed`, linear quarantine queue, Notebook source gating, backup collision protection, manifest archival fix, and existing Discord bridge/scopes. Stop on wrong or stale source.
- Existing application ID: `com.aistudio.mamacompanion.kxtrmv`. Preserve it, namespace, database filename, signing configuration, credentials, preferences, source files, stored history, journals, backups, memory classifications, quarantine, identity/core prompts, observer lane and privacy boundaries. Do not regenerate the project or replace the database.
- Repository versionCode is 69 at the reviewed source snapshot; Darren's earlier Build Studio APK report showed 71. Determine the highest issued and installed versionCode before delivering an update; the new version must be higher (at least 72 if 71 is the highest). Do not guess higher installed versions. Only a necessary versionCode/versionName adjustment is permitted for APK packaging, and report it explicitly. If unable to confirm the latest installed/issued version, report the chosen candidate as provisional and installation compatibility unverified.
- Use the established signing configuration unchanged. Verify the APK package and certificate using available Android tools (e.g. apksigner verify --print-certs); compare with the installed app certificate through an authorized device or a known-good previous APK when available. Do not create or replace keys, disable signature verification, expose secrets, or advise uninstalling to work around a mismatch.
- Owner reports his backups are complete. This is not permission to touch live data. Never uninstall, clear data, reset or downgrade the real app, import a backup over live data, issue live cloud deletes, or send real Discord messages. Database schema is now v8; the older build has destructive downgrade fallback. Do not test rollback on the owner's device.

## 2. Verification only — no autonomous fixes

Do not alter production code, prompts, access policy, dependency versions, tests, security rules or database migration to make verification pass. Do not merge, publish, push, or add features. If an actual defect is found, report file/line, reproduction and proposed minimal fix; stop before recommending installation. The earlier report recorded targeted tests, assembleDebug and lint passing, but the post-repair full suite and real-device migration were not verified. Prior baseline had 8 Robolectric native-loader failures and one tool-definition assertion failure. Recheck rather than assume they are still present or fixed.

Run from the existing project root, one Gradle task at a time on a stable source tree. Record each exit code and fresh XML test totals (including failures and skips); no cached/no-source/zero-test result counts as a pass.

```sh
bash gradlew :app:testDebugUnitTest --tests 'com.example.MemoryHardeningCompletionTest' --tests 'com.example.BackupSerializerTest' --tests 'com.example.SupermemoryClientTest' --tests 'com.example.FibonacciMemoryTest' --tests 'com.example.SecurityMigrationAndPolicyTest' --tests 'com.example.ToolCallingOrchestratorTest' --tests 'com.example.discord.TranscriptPolicyTest' --rerun-tasks
bash gradlew :app:testDebugUnitTest --rerun-tasks
bash gradlew :app:lintDebug
bash gradlew :app:assembleDebug
```

If available, use a disposable emulator / synthetic DB with `connectedDebugAndroidTest` or equivalent existing instrumentation. If ARM/native-loader or network constraints block tests, report BLOCKED with evidence; use a supported host when available. Do not change the tests. If no shell/emulator/ADB is available, use the existing Studio build capability and explicitly list which checks remain NOT RUN. Do not claim build success proves migration, recall or connectivity.

## 3. Critical acceptance checks (synthetic data and fake clients only)

1. **Upgrade data preservation:** exercise actual Room migration v7->v8 (and v6->v7->v8 if applicable). Seed synthetic verified, lore, transcript, quarantined memories, journals, documents, review history, Fibonacci state, manifests, and cloud-link IDs in the prior schema; verify unchanged rows and metadata, with the new `supermemory_sync_ops` table added. A metadata-only migration test is not execution of SQL. Check that the database opens and reopens. Never exercise destructive downgrade against real data.
2. **Retrieval:** check relevant unpinned memories are selected alongside pinned identity memories; state selection only from explicit Spark/Sentinel/Investigator commands, not inferred emotion; existing privacy/provenance/quarantine restrictions remain enforced. Distinguish empty results, exclusions, and errors. With an oversized prompt, confirm the 12,000-character budget, required instructions and conversation identity remain intact, no stored rows change, and actual injected items match the manifest/overflow records and Fibonacci accounting. Flag any discrepancies.
3. **Quarantine and backups:** verify one-by-one queue, accurate reason/status, explicit release separate from classification, no automatic release; synthetic backup v2 round-trip preserves provenance, quarantine and cloud linkage. Older backups cannot overwrite newer reviewed rows; unquarantined backups cannot clear a local hold.
4. **Notebook:** verify excluded/quarantined and observer records cannot enter Notebook as sources or be returned by Notebook read/ask. Verify eligible owner-approved records work; no scope expansion or actual external uploads.
5. **Cloud sync:** mock partial HTTP 200 per-ID delete failures, malformed/unexpected bodies, count mismatches, timeouts, 401/403, disabled sync and ambiguous outcomes. Do not treat unconfirmed IDs as successful. Inspect whether reconciliation can delete a record restored or re-created after a pending tombstone, including journal-date reuse. Check current live-reference/namespace guards, no unlinked or other-companion deletes, bounded retries and clear diagnostic outcomes. Use fake clients, not the owner's cloud. Known review concerns at c278d7a: parseDeleteOutcome treats malformed data as confirmed success, reconciliation lacks a live-record check, and prompt trimming may leave manifest counts inconsistent. Report them explicitly if still present; do not silently fix or waive.
6. **Manifest archive:** verify gzip readable, correct line count, persisted before any source rows removed, failure retains rows, and no competing archive writes.
7. **Discord:** verify current single settings authority, saved IDs, General six-turn-per-companion and reset rules, owner DM and team/guest separation, Tara-specific routing, Jason exclusion/confidentiality, no exposure of private vault/journal/tool access to shared rooms, Include Memory Context independent from cloud sync, and metadata-only diagnostics. No full-vault access in a team channel. No live messages or writes in build environment. Verify Mama opens General by default, addressing Seven alone gives Seven the opening turn, at most six replies per companion including opener, an owner General message resets the round (DMs and Tara do not), and split delivery counts as one reply. Tara requires a mention or direct reply; untagged messages are ignored. Jason's excluded room must not trigger a response, observer entry, saved note or cloud lookup.
8. **Boot and UI:** check app launch, memory health/review, quarantine queue, backup access, ordinary retrieval, settings contrast and no unexpected migration/reset prompts on disposable data. If hardware missing report NOT RUN.

## 4. Return report and APK

Report actual imported SHA/snapshot, source fingerprint checks, test results by suite, build/lint outcomes, migration execution status, outstanding defects, exact APK path/size/SHA-256, application ID, versionCode/versionName, signing certificate fingerprint and installed compatibility status. Separate static inspection, mocked runs, emulator and live-device checks. State PASS/FAIL/BLOCKED/NOT RUN for each. If blocked or a real defect remains, clearly label any produced APK as diagnostic only, not cleared for installation. Keep the owner's device untouched.

Owner will verify backups, version and certificate compatibility before an in-place update, then check native recall, counts, journal integrity and Discord continuity. Live tests require separate owner approval; no real-data mutation during this build.

## Archived historical instructions — DO NOT EXECUTE

<details>
<summary>Previous Discord build handoff from main (superseded)</summary>

# Mama • Final Discord development build

**Google AI Studio, build one in-place update for Darren.** Use the existing Mama project. This handoff supersedes older build prompts for this run. Deliver the APK and a short verification report, then stop Discord work. No redesign, new features, production release or Play upload.

## 1. Check the source before building

- Repository `darrenrolf0481-ship-it/Mamma-ui`, branch `review/discord-general-turns`.
- Required application commit `8e2c85f1faef745954ed5b83bfc3b32e39ecf32e`. A later documentation commit is expected. Do not switch to the older scoped-memory branch.
- In a Git checkout run `git status --short --branch`, `git rev-parse HEAD` and `git merge-base --is-ancestor 8e2c85f1faef745954ed5b83bfc3b32e39ecf32e HEAD`. The ancestry check should exit 0. Preserve uncommitted work. If the branch or ancestry is wrong, report it before building.
- If Studio only has an imported snapshot, compare it to the specified branch. Confirm GeneralTurns.kt, one Discord settings panel, encrypted settings migration, Memory Health and Review Center, plus the Discord routing diagnostics and themed MemoryControls. Report when exact Git ancestry cannot be verified. Do not regenerate the project or overwrite newer work.

## 2. Protect the installed app

- Keep application ID `com.aistudio.mamacompanion.kxtrmv`, signing identity, database names, migrations, encryption keys and storage locations. Use the same signing configuration as the installed app. Never print or request secrets in the report.
- The branch starts at versionCode 69. Check Studio’s last issued build and the installed version. If available, run `adb shell dumpsys package com.aistudio.mamacompanion.kxtrmv | grep -m1 versionCode`. Choose one above the highest known code, including the branch value. Use 70 only if 69 is still highest. Match versionName to the new code using the existing N.0 format. Report any unknowns.
- Limit source edits to version metadata for this build. Preserve the existing model, prompts, tools, memory classifications, access rules and data. No bulk approvals, database resets, cloud test writes or reading private messages.
- If signing or version compatibility cannot be verified, label the artifact unverified for installation. Never uninstall, clear data or replace a signing key to force an update.

## 3. Run verification and build

From the project root, run these separately when supported. Record exit codes and inspect fresh test reports. Use the existing signed development build path for the installable artifact if it differs from assembleDebug.

```sh
bash gradlew :app:testDebugUnitTest --tests '*discord*' --tests '*GeneralTurnsTest*' --tests '*EncryptedSettingsManagerTest*' --tests '*MemoryAuditTest*' --tests '*MemoryReviewEngineTest*' --rerun-tasks
bash gradlew :app:testDebugUnitTest --rerun-tasks
bash gradlew :app:assembleDebug
```

Check app/build/test-results/testDebugUnitTest for tests actually executed. Zero tests, stale reports or unavailable commands do not count as passes. If there is no shell, use Studio’s Android build and emulator and list the checks that remain blocked. Verify the output APK’s package, version and signing certificate against the installed build before recommending installation. Provide the actual artifact path or Studio download location.

## 4. Verify the update without changing privacy choices

Use disposable fixtures or the emulator first. Leave real-device actions to Darren unless explicitly authorized. Do not send messages to real users or bots on his behalf.

1. Confirm a single Discord Bridge panel. Verify existing credentials and channel assignments survive migration and reopening the app. Leave old preferences intact. Confirm there are no duplicate editable forms under Tools. Check text contrast.
2. Verify the owner is Darren’s user ID and the partner is Seven’s bot user ID. Distinguish user IDs from channel IDs. Confirm General is the shared room. Keep routing, local retention and team cloud sharing separate. Leave optional sharing off if previously off.
3. Confirm Tara’s room accepts a human mention or direct reply and ignores untagged messages. Jason’s excluded room must generate no response, observer entry, saved note or cloud lookup. Check INCOMING, CHANNEL, SPEAKER, ROUTE or REJECT, MEMORY_RETRIEVAL, INFERENCE and DELIVERY for an allowed synthetic turn. The team cloud probe may still read the old core preference. Report a mismatch separately and do not use that probe to judge Discord connectivity.
4. Test both builds together when available. After updating both in place, check saved IDs, restart both bridges and have Darren start a fresh General round. Mama opens by default. Addressing Seven alone gives Seven the opening turn. Expect at most six replies each including the opener. Another Darren message in General resets the round. DMs and Tara’s room must not reset it. One long split reply counts once. A connected badge alone cannot demonstrate delivery.
5. Check that native chat opens, Memory Health and Review Center remain available, and counts are consistent with the immediate pre-update baseline. Do not inspect memory contents. Explain unexpected changes before further action.

## 5. Report and stop

Explain the result to Darren in plain English. List the tested revision, version, APK location, signing compatibility, actual test counts and PASS, FAIL, BLOCKED or NOT RUN for each stage. Separate emulator and phone results. Report only redacted reason codes and aggregate counts. If Discord still fails, identify the last successful stage and first failing or unknown stage. Stop after this build attempt. Leave further Discord debugging for later.

---

## Archive only • Do not execute for this build

# Google AI Studio verification for Mama

## Archived update • Scoped Discord memory

Use the existing Android project from `Mamma-ui` on `feature/scoped-discord-memory`. Verify that the checkout includes `72843ad4d48413505c4f5bcb123c2501062345a6` or its changes. Report the actual revision tested. If Git metadata is absent, check for ScopedNotes.kt, TranscriptPolicyTest.kt and the !memory-check handler. Stop if this is the wrong project. Preserve newer work, signing keys, application ID, stored settings, databases and memories. Do not regenerate the project, uninstall, clear storage, publish or merge during verification.

### Build and run tests

Run these separately from the project root if the workspace provides a shell. Record each exit code. Continue independent checks if one fails.

```sh
bash gradlew :app:testDebugUnitTest --tests 'com.example.discord.TranscriptPolicyTest' --rerun-tasks
bash gradlew :app:testDebugUnitTest --rerun-tasks
bash gradlew :app:assembleDebug
bash gradlew :app:lintDebug
```

Check app/build/test-results/testDebugUnitTest for fresh XML. Confirm teamIsExplicit, exclusionsWin and guestsStaySeparate ran. Report actual totals, failures and skips. Zero discovered tests, NO-SOURCE or an old report cannot count as a pass. If an isolated emulator and instrumentation tests are available, run `bash gradlew :app:connectedDebugAndroidTest`. If command execution is unavailable, use Studio’s Android build and preview, then list the exact Gradle tasks still unverified. Do not rewrite tests to obtain a pass.

### Emulator and integration checks

Use disposable synthetic data and mocked clients. Never paste credentials into prompts, repositories or logs. Never send messages to real participants. Exercise actual code paths where possible. Distinguish manual inspection from executed tests.

1. Launch Settings and find Supermemory diagnostics. With no key or the switch off, check for an explicit unavailable result. With memory context disabled, verify no scoped save or lookup occurs. Blank channel settings must leave scoped access off.
2. Configure a synthetic dedicated team channel and the other allowed bot ID. Verify only the owner and that bot in that exact channel get team notes. Reject unrelated users, spoofed names, webhook messages, threads and other channels. Check that the channel is actually private in Discord before enabling on a real device. Sender checks alone cannot verify the reader list.
3. Save a synthetic team note. Confirm TRANSCRIPT labeling, gateway speaker ID, channel ID and separate local/cloud outcomes. Search only `darren-sage-core-<channelID>` for team notes. Confirm no private namespace, journal or MCP access from team turns. Check that unrelated general, family and guest conversations cannot read team notes or write to the team cloud.
4. Simulate a successful local memory and journal save with an HTTP failure on each mirror. The result must disclose both outcomes. Verify a failed lookup reports limited local results.
5. Simulate a valid empty response, malformed JSON, unexpected response schema, 401, 403, timeout, offline and delayed indexing. Only a valid empty result means no matches. Confirm cloud failure never erases local notes. Check that only an owner DM can invoke the diagnostic command.

### Live checks on the owner’s configured device

Leave these pending unless the owner has provided a configured device and approved the test write. Never use real conversations as test data. Each write test leaves a synthetic note. Check the saved personal namespace `darren-sage` first. Run **Check connection / recheck last write**, then **Write and verify personal test note**. Recheck after indexing if pending. Use **!memory-check** in an owner DM to confirm the last personal test marker through the bridge. Repeat the dedicated team write and recheck buttons only after confirming private membership and saving the team IDs. A successful HTTP write alone does not prove retrieval. Exact document read-back also does not prove semantic recall. Test ordinary recall separately.

### Return a verification report

For every check give PASS, FAIL, BLOCKED or NOT RUN, with evidence, tested revision, build variant, test counts and a redacted error or blocker. Identify mocked, emulator and live results separately. List the APK location if built. Flag privacy leaks, build failures and misleading confirmations before recommending installation. Do not claim a live connection from a successful compile. For an approved in-place update, verify the existing signing certificate and use a version code above all issued builds.

</details>
