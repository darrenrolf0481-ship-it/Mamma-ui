# Code Analysis Report — ADHD Local-First Android Assistant

**Date:** 2026-12-16  
**Scope:** Static analysis of the app's core modules (security, Room/data layer, networking/tools, SAF backup, Discord bridge, sensors, bio/notifications, view models, main settings/chat flows, manifest, Gradle, tests). No source changes were made as part of the analysis.  
**Verification limitation:** The Gradle build and unit tests were not run because the analysis environment had no `ANDROID_HOME`/`ANDROID_SDK_ROOT` and no `local.properties`.

## Overall assessment

The project is unusually careful about privacy and gating: Room for local data, Keystore-backed settings, strict URL validators, closed diagnostic action codes, switch-gated sensors/tools, bounded SAF imports, and extensive policy unit tests. Most of the security claims are backed by real implementation.

The highest-value findings are a restore race that can corrupt existing document files, a Discord bridge gap in the sensor-redaction invariant plus misleading fatal-disconnect behavior, and agent-safety / resource-bound issues around prompt injection and unbounded HTTP responses.

## High-impact findings

### 1. Restore writes document files before validating the preview and before the DB transaction
**Location:** `app/src/main/java/com/example/data/CompanionRepository.kt:500-530` (document write loop at `506-518`; plan check at `523-524`)

`restore()` writes every planned document payload to `filesDir/documents/` first, then opens the transaction and only then checks `check(plan == preview.plan)`. If local data changed between preview and confirm (the exact case that check exists for), or the transaction throws for any reason, existing local document files have already been overwritten with backup bytes even though their DB rows were not updated. This contradicts the comment “a failed write therefore leaves any existing local document untouched.”

**Suggestion:** Stage writes to temp files, verify the plan inside the transaction, update metadata, then atomically rename temp files into place; or version document storage filenames by content/id+updatedAt and update DB pointers in one transaction. Clean up staged files on failure.

### 2. Discord replies bypass sensor-location redaction, and Discord can trigger enabled sensor tools remotely
**Location:** `CompanionRepository.kt:239-282` (`generateReplyForDiscordBridge`), `CompanionRepository.kt:267` (`createToolExecutionEnvironment()` with a fresh `TransientLocation`), `CompanionRepository.kt:196` (chat path passes the shared transient and redacts the final reply).

In the normal chat path, the repository-level `TransientLocation` redacts both tool writes and the final assistant reply. In the Discord path, no final-reply redaction is applied, and the environment’s transient only protects local tool writes. If coarse location is enabled and the model echoes coordinates in a Discord reply, they are posted unredacted. Also, enabled `coarse_location`/`device_status`/`speak_text` tools can be invoked by Discord Gateway messages without an in-app tap, which conflicts with the README’s “sensor executes only on explicit user trigger” wording.

**Suggestion:** Thread a single `TransientLocation` through `sendUserMessage` and `generateReplyForDiscordBridge`, redact Discord replies before chunking/posting, and decide explicitly whether remote Discord messages may invoke sensor tools (e.g., separate Discord tool gates or require owner-only).

### 3. Fatal Discord close leaves the bridge service alive and falsely reporting “Disconnected — Reconnecting…”
**Location:** `app/src/main/java/com/example/discord/DiscordGatewayClient.kt:441-446`, `DiscordBridgeService.kt:369`

On fatal codes `4004/4013/4014`, the gateway client sets `isStopped = true` and emits `DISCONNECTED` without reconnecting; the service maps `DISCONNECTED` to “Disconnected — Reconnecting…”. The user thinks it is retrying, but it will never reconnect until manually stopped/restarted. The foreground service also stays running with a misleading persistent notification.

**Suggestion:** Add a fatal/auth-failed state or callback that tells the service to stop itself and surface “Disconnected — check bot token/intents”; reserve “Reconnecting…” for actual scheduled reconnects.

### 4. Prompt-injection surface: untrusted content can drive write-capable tools with no confirmation
**Location:** `app/src/main/java/com/example/tools/ToolCallingOrchestrator.kt`

The orchestrator exposes `memory_save`, `journal_write`, `supermemory_add`, `speak_text`, etc. by default/switch. Uploaded documents, fetched web pages, GitHub files, and MCP outputs are fed back to the model as tool results or attachment text. A malicious page/repo/document can instruct the model to write memories, create journal entries, or add Supermemory records. Writes are local/switch-gated, so this is not arbitrary code execution, but it is a data-integrity and external-state risk.

**Suggestion:** Consider requiring user confirmation for destructive/write/external tools (or at least `supermemory_add` and journal writes triggered from non-user content), mark tool results as untrusted in the system prompt, and constrain write tools when the turn originated from fetched content.

### 5. Public-web fetch has a DNS-rebinding/TOCTOU gap
**Location:** `app/src/main/java/com/example/security/EndpointValidator.kt:99-139`, `app/src/main/java/com/example/tools/PerplexityClient.kt:316-323,369-384`

`validatePublicWebUrl` and `isPublicResolvableHost` resolve DNS, then OkHttp resolves the hostname again when connecting. A malicious DNS endpoint could resolve to a public IP during validation and a loopback/private IP on connect, defeating the SSRF protection. Redirects are validated hop-by-hop, which is good, but the final connection still uses a second lookup.

**Suggestion:** Resolve once and pin the validated IP via a custom OkHttp `Dns`/socket factory (preserving SNI/Host), or reject DNS answers that don’t match the validated address set. Also consider explicitly blocking IPv4-mapped IPv6 and non-standard numeric IP notations at the URI layer.

## Medium-impact findings

### 6. Silent loss of all encrypted settings on Keystore corruption
**Location:** `app/src/main/java/com/example/security/EncryptedSettingsManager.kt:503-506, 534-544` (recovery call sites and `recoverCorruptedEncryptedPrefs`)

`recoverCorruptedEncryptedPrefs()` copies the broken prefs file and then deletes/recreates encrypted prefs; all stored secrets and preferences are wiped without user notification. The old `.corrupted-*.xml` copy is never cleaned up. The recovery behavior is documented, but a corrupted-keystore event is silent data loss.

**Suggestion:** Surface a one-time notice/banner that settings were reset due to keystore corruption, and clean up stale corrupted copies.

### 7. Avatar energy drifts down on save due to float truncation
**Location:** `EncryptedSettingsManager.kt:311,435`

`(clampedAvatar.energy * 100f).toInt()` truncates; `0.65f * 100f` evaluates just under 65 in float, saving `64` → energy becomes `0.64`. This is a small visual drift for many values and is avoidable.

**Suggestion:** Use `roundToInt()` or store energy as a float/int basis-point value.

### 8. `memory_save` tool can echo unsanitized title in its result
**Location:** `CompanionRepository.kt:773`

`val safeTitle = transient.redact(title)` is stored, but the return message uses `'$title'` (raw), so exact coordinates supplied in the title can be returned into tool history/reply. In the Discord path this is not subsequently redacted.

**Suggestion:** Use `safeTitle` in the returned confirmation string.

### 9. Unbounded HTTP response bodies across many clients
**Location:** `LlmClient.kt:270`, `PerplexityClient.kt:104,152,205`, `GitHubReadClient.kt:70,133`, `McpHttpClient.kt:216`, `SupermemoryClient.kt:158,213`, `DiscordGatewayClient.kt:296` and REST paths.

Those clients use `response.body?.string()` without a size cap. A malicious/misbehaving endpoint or MCP server can force large allocations. `PiperTtsClient`, `PerplexityClient` page streaming, and SAF bounds are already capped; the rest are not. Also, synchronous `execute()` calls inside `withContext(Dispatchers.IO)` are not cancellable when a ViewModel coroutine is cancelled; a cancelled chat turn can keep an OkHttp call/thread alive until its timeout.

**Suggestion:** Add bounded streaming readers (e.g., 2–10 MiB) consistently, and consider `OkHttpClient.newCall(...).enqueue` + `suspendCancellableCoroutine` with `call.cancel()` on cancellation.

### 10. Model fallback chain can stall a chat turn for minutes
**Location:** `LlmClient.kt` (60 s read timeout), `ModelFallbackRouter.kt`

`ModelFallbackRouter` walks up to five models sequentially. A worst-case message can block for roughly 5 minutes before failing, while the UI remains in “THINKING” and `isSendingChat` stays true.

**Suggestion:** Enforce an overall turn deadline across fallbacks, shorten per-model timeout, and/or expose a progress/cancel affordance.

### 11. MCP discovery runs synchronously on every chat message when MCP is enabled
**Location:** `ToolCallingOrchestrator.kt:307-320`, `ToolCallingOrchestrator.kt:280`

The orchestrator calls `env.mcpListTools(...)` before every LLM turn (30 s HTTP timeout). This adds latency and an extra network call to every message and can block the conversation if the MCP server is slow. Also in `buildAvailableTools`, both branches of the wire-name `if` return `"mcp_$sanitized"` (dead condition), and two remote tools whose sanitized names collide drop the second silently.

**Suggestion:** Cache discovered MCP tools with a TTL/invalidation on settings change, surface discovery failure non-blockingly, and handle name collisions deterministically.

### 12. MCP client is limited to the older JSON-RPC HTTP profile
**Location:** `app/src/main/java/com/example/tools/McpHttpClient.kt`

The client uses protocol `2024-11-05` and only parses JSON responses; it does not handle `Mcp-Session-Id` headers, SSE responses, or streamable-HTTP multi-part responses common in newer MCP servers. `ensureInitialized` also caches initialization forever per URL/token, so server restarts/session expiry are not retried.

**Suggestion:** Document supported MCP transport explicitly, or add session header handling/SSE parsing and a retry path on session expiry.

### 13. `ConditionActionEngine` rule actions are launched detached
**Location:** `app/src/main/java/com/example/bio/CentralNervousSystem.kt:166`

`parentScope.launch(dispatcher) { rule.action() }` runs inside a surrounding `try/catch`, which cannot catch exceptions thrown inside the launched coroutine; `errors`/`EvaluationReport` will not record action failures. With a `SupervisorJob` and no `CoroutineExceptionHandler`, an action exception can crash the process.

**Suggestion:** Wrap `rule.action()` in `runCatching`/`try-catch` inside the launched coroutine and record errors via a channel/state; add a `CoroutineExceptionHandler`.

### 14. `MammaBrainHost` singleton is never lifecycle-cancelled
**Location:** `app/src/main/java/com/example/bio/MammaBrainHost.kt`

`MammaBrain` is constructed with the application context; `context as? LifecycleOwner` is null, so `CentralNervousSystem` creates a detached `CoroutineScope(SupervisorJob())` that is never cancelled. This is functionally intentional for a process-wide brain, but `MammaBrain.onDestroy()`/`shutdown()` can never run and future loops added to that scope would leak for the process lifetime.

**Suggestion:** Document the process-lifetime scope explicitly or provide a controlled shutdown hook; avoid relying on `LifecycleOwner` detection for the app-context singleton.

### 15. `BioBackgroundService.onTimeout` leaves `alwaysOnBackgroundEnabled = true`
**Location:** `app/src/main/java/com/example/bio/BioBackgroundService.kt:127-130`

On Android 15+ `dataSync` foreground-service timeouts, the service stops but settings still say Always-On is enabled, so the UI toggle remains on and `CompanionViewModel.init` will try to start it again next launch, potentially repeatedly hitting the timeout restriction. Also the `dataSync` FGS type may be an inaccurate fit for a persistent presence/heartbeat service.

**Suggestion:** On timeout, persist `alwaysOnBackgroundEnabled = false` and surface a notification/notice; review the most appropriate FGS type and expected runtime policy.

### 16. Export loads all document bytes into memory simultaneously
**Location:** `CompanionRepository.kt:419-438` (eager document payload map at `427-432`)

Export maps every document to `BackupDocumentPayload(bytes = readBytes(...))` before splitting; large vaults with many 5 MB documents can pressure memory even though each part is capped at 10 MB. `BackupSerializer.exportParts` then serializes parts from those in-memory payloads.

**Suggestion:** Make document payload loading lazy/per-record or stream/export one document at a time; consider documenting the practical vault size limit.

### 17. SAF export/restore partial-failure behavior
**Location:** `SafBackupManager.kt`, `BackupSerializer.kt`

- `writeBundleToFolder` leaves already-written JSON parts behind if a later part or mirror write fails; there is no cleanup of partial backups.
- Filename timestamps have one-second resolution, so two exports in the same second can collide depending on the SAF provider’s `createFile` behavior.
- `importFromJson` catches all exceptions and returns “Invalid JSON backup format.”, hiding specific actionable errors such as “Missing update timestamp” or size-cap errors.

**Suggestion:** Track written files and delete them on failure, include milliseconds/UUID in filenames, and preserve/attach the inner exception message for known validation failures.

### 18. Avatar directive tag can reappear in visible chat when AI control is off
**Location:** `app/src/main/java/com/example/avatar/AvatarDirectiveParser.kt:69`

With `aiControlEnabled = false`, if `directiveRegex.replace(rawReply, "")` yields an empty/blank string, the fallback `cleanReply = cleaned.ifEmpty { rawReply.trim() }` returns the original reply including the `[[avatar: ...]]` tag. This contradicts the comment “Always strip avatar tags from visible chat text even if AI control is paused.”

**Suggestion:** For the paused-AI branch, return `cleaned` (or a generic fallback like “Avatar unchanged.”), never the raw tagged text.

### 19. Diagnostic accuracy gaps
**Location:** `ToolCallingOrchestrator.kt`, `CompanionRepository.kt`

`journal_write` through `ToolExecutionEnvironment.journalWrite` catches `IllegalStateException` and returns an error string, but `ToolCallingOrchestrator` still records `TOOL_CALL ok = true`. `memory_save` with a `journal` tag also records `ok = true` even if the journal write fails.

**Suggestion:** Propagate success/failure explicitly from the environment (typed result) instead of checking only exceptions, so diagnostics reflect actual writes.

### 20. Notification toggle bypass in a legacy helper
**Location:** `app/src/main/java/com/example/bio/CompanionNotificationManager.kt:102-119`

`postAlert` hardcodes `notificationsEnabled = true` and bypasses `settings.pushNotificationsEnabled`. It is currently unused, but it is a footgun for future callers. `sendTestNotification` similarly posts regardless of the toggle (arguably acceptable for a test button).

**Suggestion:** Require/mirror the setting in `postAlert`, or remove unused helpers.

### 21. MainActivity accepts unsanitized notification/deep-link extra from any caller
**Location:** `app/src/main/java/com/example/MainActivity.kt`

`MainActivity` is exported for the launcher. `captureNotificationIntent` reads `EXTRA_PROMPT_DRAFT` from arbitrary intents and places it into the chat draft without the `ProactiveNotificationPolicy` length/sanitization applied at notification-build time. It does not auto-send, so impact is limited, but any app can prefill an arbitrarily long draft and target a tab.

**Suggestion:** Re-apply `ProactiveNotificationPolicy.sanitize` and length limits in `MainActivity.captureNotificationIntent`.

### 22. Document/text-search edge cases
**Location:** `CompanionRepository.kt`, `DocumentStorageManager.kt`

- `documentRead` matches via `id.startsWith(needle)` and `fileName.contains(needle)`; a very short `id_or_name` can match the wrong document. Consider requiring exact/prefix ID or exact filename, with ambiguity reporting.
- `memorySearch` and `buildLocalContextPrompt` tokenize with `[^a-z0-9]+`, so non-ASCII queries (accented text, CJK, etc.) produce empty token sets and degrade to returning top/recent memories. Consider Unicode-aware tokenization.
- `extractDocxText` decodes XML entities in a single replace chain (`&amp;` before `&lt;`), which can double-decode sequences like `&amp;lt;`; also no numeric entity handling. Minor text-fidelity issue.
- `importFromSafUri` writes the file before extraction/DB insert; on failure the app-private file can become an orphan. Consider deleting the temp file on failure and adding orphan cleanup.
- `prepareForLlm` image path ignores EXIF orientation tags, so camera/photo attachments may be rotated for the model/user. Use `ExifInterface`/rotation handling if needed.

### 23. Main-thread blocking in Piper audio playback
**Location:** `app/src/main/java/com/example/sensors/PhoneSensorsManager.kt` (`playWavBytes`)

`playWavBytes` writes the temp file on `Dispatchers.IO`, but `MediaPlayer.prepare()` runs on the caller’s dispatcher; from the Settings UI path (`CompanionViewModel.triggerSpeak` → `repository.speakText`) that is the Main dispatcher. Local small WAV reads are quick, but disk/MediaPlayer prepare on main is an ANR risk.

**Suggestion:** Move `MediaPlayer` setup/prepare/start to `Dispatchers.IO` and resume the coroutine via callbacks.

### 24. Web search key resolution edge case
**Location:** `app/src/main/java/com/example/security/EncryptedSettingsManager.kt` (`AppSettings.resolveWebSearchApiKey`)

For `OPENROUTER_SONAR`, the function returns `perplexityApiKey` unchanged when it is non-blank but does not start with `sk-or-` and `llmApiKey` is blank. A Perplexity key would be sent to OpenRouter, producing an auth error that may be confusing; validation of key/provider compatibility at save or call time would improve the UX.

## Low-priority / code quality / documentation findings

- **Duplicate reference files:** `public/assets/aistudio/*.kt` contains seven hashed copies of bio module source files that are not part of the Android build. They are dead weight and can drift from `app/src/main/java/...`; remove them or clearly document them as reference-only.
- **Metadata/.env mismatch:** `metadata.json` advertises `MAJOR_CAPABILITY_SERVER_SIDE_GEMINI_API`, and `.env.example` references `GEMINI_API_KEY`, but the app has no Gemini dependency or code path (it uses OpenAI-compatible endpoints). This is misleading and could confuse deployment/secret configuration.
- **README drift:** The README’s “Recent Changes” stops before newer Bio/notifications/TTS/Free Web work; “What This App Cannot Do” doesn’t fully describe Free Web’s arbitrary public HTTPS/DuckDuckGo fetches or OpenRouter/Perplexity search provider behavior; the Supermemory section contains both “never auto-synced” and “memory goes to Supermemory if configured” statements. Align docs with actual behavior, especially the Discord sensor-redaction gap.
- **Room schema export:** `AppDatabase` has `exportSchema = false` (`AppDatabase.kt`). Setting this to true and committing schema JSON would make future migrations (`version = 3+`) verifiable; current `MIGRATION_1_2` matches the `DocumentEntity` columns, which is good.
- **Partial UI state / save races:** Settings screens build `settings.copy(...)` from the last composed `AppSettings` in callbacks; rapid concurrent saves (e.g., toggling a tool switch while another save is in flight) can theoretically overwrite a just-saved field. `SettingsDrafts` helps for text drafts, but switch/save paths still use snapshot copy.
- **Unused/dead code:** `ConditionActionEngine` rule IDs/errors plumbing, `PythonBridge` interface (default `enablePythonBridge = true` with no implementation passed by `MammaBrain`), `MammaBrain.pulse`, several notification dispatch helpers, `ProactiveNotificationDispatcher.dispatchAssistantReply`, etc. Not harmful, but worth pruning or documenting.
- **Dependency/toolchain hygiene:** `androidx.security:security-crypto` is an alpha (`1.1.0-alpha06`); Compose BOM `2024.09.00` is relatively old versus Kotlin `2.4.21`/AGP `9.1.1`. A clean CI build with the intended SDK is important.
- **Test coverage gaps to consider:** no unit tests spotted for restore rollback/file-write ordering, Discord fatal close/reconnect, Discord reply sensor redaction, response size capping, MCP session/response parsing, or Compose screens beyond existing instrumentation tests. Existing JVM tests cover fallback routing, tool gating/round caps, SAF serialization/multipart, URL validation, redaction, encrypted settings, sensor policies, avatar directives, backup documents, and proactive notifications.

## Suggested priority order

1. Fix the restore write-order/transaction race (`CompanionRepository.restore`) and add a rollback test.
2. Close the Discord sensor-redaction gap and fix fatal Discord disconnect state/notification behavior.
3. Add response size limits and cancellation-aware HTTP calls; add an overall LLM turn deadline.
4. Harden prompt-injection handling for write-capable tools and pin DNS/SSRF validation for Free Web fetch.
5. Fix avatar energy rounding, directive fallback stripping, `memory_save` confirmation title, and diagnostic success accuracy.
6. Clean up docs/metadata/reference duplicates and add tests for the fixed paths.

---

# Follow-up verification report — 2026-12-16

**Scope:** Read-only follow-up to this report at repo `Mamma-ui`, HEAD `bdbfecf` (`docs: add full code analysis report`). Working tree was clean (`## main...origin/main`). No code changes, commits, pushes, or deletions were made; no build or tests were run.

## Line-reference corrections

The source tree was unchanged from the original analysis, but these report ranges were approximate/stale and are corrected above:

- Restore write order: `CompanionRepository.kt:500-530`; write loop `506-518`, plan check `523-524`.
- Keystore recovery: call sites `EncryptedSettingsManager.kt:503-506`; `openEncryptedPrefs` `514-526`; `recoverCorruptedEncryptedPrefs` `534-544`.
- Per-message MCP discovery: `ToolCallingOrchestrator.kt:307-320`.
- Eager export document loading: `CompanionRepository.kt:419-438`, with `docPayloads` map at `427-432`.

## 1. Muse Spark 1.3 check

**Explicit finding: no match for `Muse Spark` or a Spark model anywhere in tracked Mamma-ui files. No model ID or UI label contains `1.3`.**

Searches performed: tracked-file `git grep -inE 'muse|spark'`, code search for `(?i)spark|muse\s*spark|1\.3`, and checks of settings/default/model-picker/API call sites.

### Spark hits (all non-model UI/avatar)

- `app/src/main/java/com/example/avatar/AvatarState.kt:184` (`SPARKS` enum), `:202` (default avatar aura)
- `app/src/main/java/com/example/avatar/AvatarDirectiveParser.kt:44`
- `app/src/main/java/com/example/avatar/AvatarReaction.kt:17`
- `app/src/main/java/com/example/avatar/AvatarStylePresets.kt:75,95`
- `app/src/main/java/com/example/ui/components/AvatarSettingsSheet.kt:164`
- `app/src/main/java/com/example/ui/components/AvatarReactionMotion.kt:46,55,140,179,188,205,207,232,284,326`
- `app/src/main/java/com/example/ui/components/ChatAvatarCanvas.kt:1435,1440,1443,1689,1698,1700,1809,1818-1827`
- `app/src/test/java/com/example/AvatarDirectiveParserTest.kt:26,35`
- `README.md:174-175`

None are model IDs or selectable AI models.

### `1.3` hits (no model version)

- `gradle/libs.versions.toml:5` (`junitVersion = "1.3.0"`), `:27` (`playServicesLocation = "21.3.0"`)
- `app/src/main/java/com/example/bio/PhiSentinel.kt:12` and `public/assets/aistudio/PhiSentinel_95d82a65.kt:12` (server-scale comment `11.3`)
- `SageAvatarRenderer.kt:363`, `MemoryGalaxyRenderer.kt:107,1130`, and various `ChatAvatarCanvas.kt` drawing multipliers (numeric values only)

### Actual Muse model references — Meta Muse-Ember, not Spark

- `app/src/main/java/com/example/data/network/ModelFallbackRouter.kt:23` — default primary: `meta/muse-ember-1.1:free`
- `ModelFallbackRouter.kt:26-29` — default fallbacks: `meta/muse-ember`, `particle-ai/particle-1:free`, `nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free`, `nvidia/nemotron-3-ultra-550b-a55b:free`
- `app/src/main/java/com/example/security/EncryptedSettingsManager.kt:64,143-144` — `AppSettings.llmModelId` default comes from `ModelFallbackRouter`
- `app/src/main/java/com/example/ui/screens/SettingsStatusScreen.kt:181` — `llmModelId` draft field
- `SettingsStatusScreen.kt:507-508` — editable `Model ID` field; placeholder is default model
- `SettingsStatusScreen.kt:518-521` — editable `Fallback Models (auto-failover order)` field
- `SettingsStatusScreen.kt:532-538` — reset button; label at `:537`: `Reset to Meta Muse-Ember fallback chain`
- `app/src/main/res/values/strings.xml:70` — `Model ID` label
- `app/src/main/java/com/example/tools/ToolCallingOrchestrator.kt:331-332` — chat candidate chain uses `settings.llmModelId`
- `app/src/main/java/com/example/data/network/LlmClient.kt:238` — API payload sets `model` from `modelId`
- `README.md:201,211` — documents the Meta Muse-Ember chain

**User-selectable:** Yes, model IDs are free-text editable fields; no preset model dropdown was found. **Default:** `meta/muse-ember-1.1:free` with the four fallbacks above. **UI label mentioning Muse Spark 1.3:** none. Non-model `muse` hit: `AvatarStylePresets.kt:65-66` (`bright_muse` / `Bright Muse` avatar preset).

## 2. Journal writer identity

### `journal_write` trace, definition to storage

1. Tool definition only when `settings.includeJournalContext` is true: `ToolCallingOrchestrator.kt:153-173`; constant name at `:812`.
2. Runtime gate/validation at `ToolCallingOrchestrator.kt:514-535`; calls `env.journalWrite(date, title, body)` at `:529`; records `DiagnosticAction.TOOL_CALL` with `ok = true` at `:534` regardless of returned message.
3. Environment implementation at `CompanionRepository.kt:836-843`: calls `saveJournalEntry(null, date, transient.redact(title), transient.redact(body))`; catches `IllegalStateException` and returns `"Journal entry could not be created. Existing days must be edited in Journal."`.
4. `saveJournalEntry` at `CompanionRepository.kt:329-337`: `database.withTransaction`, `validateJournalChange` (`JournalChange.kt:5-13`), `dao.upsert(JournalEntryEntity(...))`, and `JOURNAL_SAVE` success diagnostic.
5. Storage is Room table `journal_entries` (`Daos.kt:68-86`, `Entities.kt:30-39`) in app-private `mama_companion.db` (`AppDatabase.kt:52-60`). `journal_write` does not use SAF or any `journal/sage/` path. Explicit SAF export (`CompanionRepository.exportToSafFolder` at `:419+`, `SafBackupManager`, `BackupSerializer.kt:340-369`) writes Obsidian markdown only on user-initiated export and is not called by `journal_write`.

### Archive/worker marker searches

Zero matches in tracked files for: `journal/sage`, `_failed`, `11434`, `swarm`, `auth rejected`, `journal-alert`, `_status.json`, `WorkManager`, `AlarmManager`, `setRepeating`, `setExact`, `setInexact`, `BroadcastReceiver`, `PeriodicWorkRequest`, `OneTimeWorkRequest`, `Class.forName`.

Related code found:

- Only receiver usage: `PhoneSensorsManager.kt:101` (battery-status `registerReceiver`).
- Manifest components: `MainActivity` (`AndroidManifest.xml:34-45`), `DiscordBridgeService` (`:47-50`, `exported="false"`, `dataSync`), `BioBackgroundService` (`:52-55`, `exported="false"`, `dataSync`). No `<receiver>` or `<provider>`.
- Coroutine delays (not scheduled workers): `MainActivity.kt:266`, `BioBackgroundService.kt:172`, `CentralNervousSystem.kt:329`, `MammaBrain.kt:102`, `DiscordGatewayClient.kt:136,148,156,281`, `CompanionViewModel.kt:242`.

### Could Mamma-ui have produced the 25 failure markers?

**Based on tracked Mamma-ui code at HEAD: no. An external script/process must have produced them.** `journal_write` writes only to Room and returns an in-memory string; its failure branch returns a message to the model without writing a file, spawning a process, or emitting a marker. Section 19's diagnostic issue is only the inaccurate `TOOL_CALL ok = true` boolean in Room, not marker-file creation. No code path contains the marker names/paths/port/terms above, and SAF exports write Obsidian markdown only.

## 3. Reproduction tests for the top two fixes — no implementation yet

### Restore write-order race (section 1)

**Existing test file to extend:** `app/src/test/java/com/example/DocumentBackupTest.kt` (Robolectric is already available; alternatively the repository integration setup in `app/src/androidTest/java/com/example/JournalWorkflowTest.kt`).

**Setup/input pseudocode:** create Robolectric context, in-memory `AppDatabase`, fake read-only settings backend, `CompanionRepository` with `DocumentStorageManager(context)`; seed an existing document row/file with bytes `OLD`; build a `ParsedBackup` with the same document ID, newer `updatedAt`, bytes `NEW`, and `preview = RestorePreview(fileName, bundle, bundle.planRestore(...))`; then mutate local DB (e.g. add a memory) so the precomputed plan no longer matches; call `repo.restore(preview)`.

**Expected:** throws `IllegalStateException("Local data changed. Review the backup again.")`; file still contains `OLD`; DB row unchanged.
**Actual on current code:** `CompanionRepository.kt:511-512` calls `storage.writeBytes(...)` with `NEW` before the transaction; `check(plan == preview.plan)` at `:524` then throws, leaving the file overwritten while DB metadata is unchanged.

### Discord location redaction (section 2)

**Existing test file to extend:** `app/src/androidTest/java/com/example/JournalWorkflowTest.kt` (it already wires `CompanionRepository`, in-memory Room, fake prefs, and sensors); `DiscordBridgePolicyTest.kt` alone cannot exercise the repository path.

**Setup/input pseudocode:** configure settings with a local loopback fake OpenAI-compatible endpoint (`http://127.0.0.1:<test-port>/v1/chat/completions`), placeholder test model/key (no real secrets), `sensorLocationEnabled = true`, memory/journal contexts off; fake server turn 1 returns a `coarse_location` tool call, turn 2 returns assistant text `"Approx: 15.25, -25.35"`; stub the sensor fix (or Robolectric location shadow) to return `CoarseLocationSnapshot(15.25, -25.35, "network")`; call `repository.generateReplyForDiscordBridge("where am I?")` and pass result through `DiscordBridgePolicy.sanitizeAndChunk`.

**Expected:** output contains `[location]` and neither coordinate.
**Actual on current code:** `CompanionRepository.kt:267` creates a fresh env/transient, and `:272-282` returns `parsed.cleanReply` without `transient.redact(...)`; `DiscordBridgePolicy.sanitizeAndChunk` (`DiscordBridgePolicy.kt:185-204`) only strips reasoning/avatar and chunks, so coordinates are returned unredacted.

## 4. Discord tool gating — direct answer

**Yes.** A Discord bridge message can invoke `device_status`, `coarse_location`, and `speak_text` without an in-app user prompt if the corresponding Settings switch is ON and the message passes the allowlist.

Trace:

1. `DiscordBridgeService.handleIncomingMessage` starts at `DiscordBridgeService.kt:179`; `evaluateIncoming` at `:188` allows owner messages (`DiscordBridgePolicy.kt:121`) and family-bot messages in the allowed channel (`:130`), subject only to the circuit breaker (`:124-130`).
2. On `Allow`, calls `repository.generateReplyForDiscordBridge(...)` at `DiscordBridgeService.kt:195`; no `isOwner` or prompt-confirmation flag is passed into the repository.
3. Repository builds `ToolCallingOrchestrator` with `createToolExecutionEnvironment()` at `CompanionRepository.kt:265-268` and runs `orchestrator.runConversation(settings = currentSettings, ...)` at `:269-272`.
4. `buildAvailableTools` adds sensor tools solely from switches: `device_status` (`ToolCallingOrchestrator.kt:177`), `coarse_location` (`:185`), `speak_text` (`:193`).
5. `executeToolCall` checks only the same switches: `TOOL_DEVICE_STATUS` (`:540-548`), `TOOL_COARSE_LOCATION` (`:550-558`), `TOOL_SPEAK_TEXT` (`:560+`). No chat-vs-Discord or owner check exists. `decision.isOwner` is only used afterward for `recordBotReplySent(triggeredByOwner = ...)` at `DiscordBridgeService.kt:235`.
6. Camera remains excluded from model tools by design (`ToolCallingOrchestrator.kt:176`).

## 5. Triage — 3 highest user value / lowest risk fixes

1. **Restore write-order/rollback** (`CompanionRepository.restore`, `:500-530`): highest user value; stale preview or transaction failure can overwrite existing document files. Confine to restore/storage logic with staged temp/rollback copies and the repro test above.
2. **Fatal Discord close state** (`DiscordGatewayClient.kt:441-446`, `DiscordBridgeService.kt:369`): self-contained, high user-visible value; currently leaves the service running and falsely says “Disconnected — Reconnecting…” on fatal auth/intent codes.
3. **Avatar directive fallback when AI control is off** (`AvatarDirectiveParser.kt:67-72`): tiny pure-parser fix; stops raw `[[avatar: ...]]` tags appearing when stripping empties the reply; extend `AvatarDirectiveParserTest.kt`.

## Verification status

No files changed for the analysis follow-up; no commits, pushes, or deletions were made; no build or tests were run. Secret values were not printed. Waiting for approval before any code changes.
