# ADHD — Local-First Android Assistant

**Google AI Studio** — [Build and verify the final Discord development update](GOOGLE_AI_STUDIO_INSTRUCTIONS.md) before installing this development build. Report blocked tests separately from passed checks.

A native Kotlin + Jetpack Compose personal-use assistant app styled with the **Deep Midnight Glass** palette and **Signal Wave** animated Canvas backdrop ported from `mama-ui-visuals` (midnight-navy gradients, cyan/violet glows, 36-strand cyan-to-violet wave ribbon, starlight motes, glowing status pill, and cyan-to-mint stability accent bars). All chat history, memories, and daily journal entries stay locally on-device in Room/SQLite with full Storage Access Framework (SAF) JSON backup/restore (plus Obsidian-ready Markdown mirrors under `Obsidian/Journals/` and `Obsidian/Memories/` and a 10 MB streaming import cap), Android Keystore-encrypted settings with an automatic Meta `muse-ember` model fallback chain, a high-detail AI-controlled human/geometric chat avatar with a collapsible 148 dp Live Portrait Stage and dynamic facial/body expression reactions, explicit switch-gated in-app phone sensors, and an OpenAI-compatible tool-calling loop with optional switch-gated Perplexity web search, read-only GitHub repository access, HTTP JSON-RPC MCP client support, and optional Supermemory integration.

## Data handling and recovery

- Chat drafts, unsent attachments, settings edits and the current journal draft live in memory across tab changes and rotation. Process termination clears unfinished work. A failed chat request leaves the draft available to retry. Tools that completed before a failure may already have made changes.
- Sending a chat message shares the text, up to 19 prior user or assistant messages, enabled context and attachments with your configured model. Avatar styling excludes pending attachments and phone sensors. The location attachment is excluded from the saved prompt. The app filters exact sensor values from replies and local tool writes, but manually entered coordinates or rephrased location details may still appear in saved text.
- Journal dates are unique. Editing a date moves the entry only when the new date is free. Assistant journal writes create today's entry or cleanly append a new section when an entry already exists for that date (without overwriting prior text). Use the Journal editor to reorganize or edit existing days.
- Ask the assistant to save a reflection in Journal for a local entry. To save it in both memory and today's Journal, ask for both. With both context switches on, the assistant can call `journal_write` or tag a `memory_save` with `journal` (or `journaling`, `daily-journal`, `diary`, or a `Journal: ...` title) to create or append to today's Journal entry. The memory also goes to Supermemory if configured. This does not import external graph history or copy manual Vault edits.
- Export creates JSON and separate Markdown notes. A large export produces numbered, independently restorable JSON parts. Import each part in the Vault. Each part has a 10 MiB limit, including the JSON envelope. One record must fit in a part.
- Check the restore preview before importing. A newer backup record replaces the local record with the same memory ID or journal date. Older or equally dated records are skipped. Each confirmed part is applied in a single database transaction. The backup covers memories and journals, excluding chat, secrets and saved avatar looks.

## Build & Test Steps

```bash
# Build installable debug APK
./gradlew assembleDebug

# Run all JVM unit tests (model fallback router, tool-calling loop, SAF JSON + Obsidian Markdown export, URL validation, diagnostic redaction, encrypted settings, sensor policies, avatar directives & reactions)
./gradlew :app:testDebugUnitTest

# Run Compose workflows with a connected device or emulator
./gradlew :app:connectedDebugAndroidTest
```

Output debug APK path:
`app/build/outputs/apk/debug/app-debug.apk`

> **SDK Note:** `minSdk` is set to `29` as requested. `compileSdk` and `targetSdk` remain `36` to stay compatible with the container's Android Gradle Plugin (`9.1.1`) and AndroidX Core (`1.18.0`) toolchain.

## Permissions Table

| Permission | Type | Reason |
| --- | --- | --- |
| `android.permission.INTERNET` | Install-time | Strictly for user-initiated chat requests to the user-configured HTTPS LLM endpoint. |
| `android.permission.ACCESS_COARSE_LOCATION` | Runtime, switch-gated | Requested **only** when the user turns ON the **Coarse Location** switch (OFF by default). Reads one network/coarse fix with a 10 s timeout, rounds coordinates to 2 decimal places (~1 km), and keeps the sensor attachment separate from saved chat text. See the data handling notes below. |
| `android.permission.CAMERA` | Runtime, switch-gated | Requested **only** when the user turns ON the **Camera Snapshot** switch (OFF by default). Captures one still via CameraX (back camera by default, downscaled to max 1024 px long side) strictly in memory — never written to gallery or storage. |
| `android.permission.FOREGROUND_SERVICE` | Install-time | Allows the optional, OFF-by-default `DiscordBridgeService` (`android:exported="false"`) to run visibly when explicitly started by the user. |
| `android.permission.FOREGROUND_SERVICE_DATA_SYNC` | Install-time | Declares `android:foregroundServiceType="dataSync"` for the user-started Discord WebSocket bridge service (never auto-starts at boot). |
| `android.permission.POST_NOTIFICATIONS` | Runtime, switch-gated | Requested **only** when the user turns ON the **Discord Bridge** switch (OFF by default) on Android 13+, so the persistent notification with a one-tap **Stop** action is always visible while running. |

No storage permissions are requested: Export/Import uses Android Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE` and `ACTION_OPEN_DOCUMENT`), exporting both JSON bundles and in-place Obsidian Markdown mirrors (`Obsidian/Journals/`, `Obsidian/Memories/`) while capping imports strictly at 10 MB in memory.

## Security Hardening

- `android:allowBackup="false"`
- `android:usesCleartextTraffic="false"` with `res/xml/network_security_config.xml` permitting cleartext **only** to `127.0.0.1`
- All Android components are non-exported except the launcher `MainActivity`
- `EncryptedSettingsManager` stores all user preferences (including the Meta `muse-ember` primary model and editable automatic fallback model chain), secret slots (LLM API key, Perplexity API key, GitHub PAT, MCP Bearer token, Supermemory API key, Discord Bot Token), and AI-controlled chat avatar state (`form` including MAMA Sage visor portraits `sage_halo` / `sage_lynx` / `sage_crown`, stylized human body designs `human_femme` / `human_masc` / `human_andro` / `human_cyber`, and geometric forms; `hair`, `attire`, `mood` including `surprised`, 12 palettes including `aurora` / `orchid` / `ember` / `jade` / `lunar` / `solar`, `aura`, `energy`, `aiControlEnabled`) exclusively in `EncryptedSharedPreferences` backed by Android Keystore (`MasterKey.KeyScheme.AES256_GCM`, `AES256_SIV` keys / `AES256_GCM` values), supports one-tap erasure of all secrets (`clearSecrets()`), and recovers from Keystore corruption by recreating the encrypted store without ever falling back to plaintext `SharedPreferences`
- `ModelFallbackRouter` automatically fails over along the user-configured model chain on retryable HTTP/network errors (`402`, `404`, `408`, `429`, `5xx`, transient `IOException`) and halts immediately on authentication errors (`401`/`403`)
- All 4 **Phone Sensors** switches, all 4 **Tools & Integrations** switches (Perplexity, GitHub, MCP, Supermemory), and the optional **Discord Bridge** switch are **OFF by default**, never auto-start at boot, and execute only on explicit user trigger
- The optional **Discord Bridge** (`DiscordBridgeService`, `android:exported="false"`, `dataSync`) uses OkHttp WebSocket (`wss://gateway.discord.gg/?v=10&encoding=json`) and HTTPS REST (`https://discord.com/api/v10/...`) with zero extra Discord SDKs, displays a persistent visible notification with a one-tap **Stop** action, and enforces `DiscordBridgePolicy`: strict Owner/Family Bot allowlist (always ignores own bot ID), Owner DM or configured Allowed Channel scope only, 6-turn bot-to-bot circuit breaker (reset by Owner message), and reasoning-block sanitizer + 1,900-char chunking
- The OpenAI-compatible tool-calling loop (`ToolCallingOrchestrator`) strictly gates local Room tools on their context toggles (`memory_search`/`memory_save` require `includeMemoryContext = true`; `journal_read`/`journal_write` require `includeJournalContext = true`) plus tools whose switch is ON (`device_status`, `coarse_location`, `speak_text`, `web_search`, `github_list_files`, `github_get_file`, `supermemory_search`, `supermemory_add`, and HTTP JSON-RPC MCP tools). Camera capture is strictly user-button-triggered and never exposed to the model.
- Chat and Discord allow **up to 12 tool rounds per message**, with up to six calls per round. The model sees previous results and can answer early. If it uses all 12 rounds, a 13th request asks for a final answer with tools disabled.
- Diagnostic logs are structurally limited to `(timestamp, action_code, ok/fail)` (last 100 entries, including `discord_connect`, `discord_disconnect`, `discord_reply`, `tool_call`, `perplexity_search`, `github_read`, `mcp_call`, `supermemory_call`, `sensor_status`, `sensor_location`, `sensor_speak`, `sensor_camera`, and `avatar_update`) and never store chat text, Discord messages, usernames, query strings, file contents, memory bodies, journal entries, coordinates, speech text, image data, or secrets
- Zero hardcoded keys, personal details, or sample memories; local Room Memory Vault and Journal entries stay strictly on-device and are never auto-synced to Supermemory or any cloud service (Supermemory is strictly optional, OFF by default, and restricted to `https://api.supermemory.ai` only)

## Dependencies

| Dependency | Version | Reason |
| --- | --- | --- |
| `androidx.core:core-ktx` | `1.18.0` | Core Kotlin Android extensions |
| `androidx.activity:activity-compose` | `1.10.1` | Edge-to-edge activity, Compose host, SAF & `RequestPermission` launchers |
| `androidx.compose:compose-bom` | `2024.09.00` | Jetpack Compose UI, Material 3, and Material Icons |
| `androidx.camera:camera-core` | `1.5.0` | CameraX core still-image capture API (switch-gated in-memory snapshot) |
| `androidx.camera:camera-camera2` | `1.5.0` | CameraX Camera2 backend implementation |
| `androidx.camera:camera-lifecycle` | `1.5.0` | Lifecycle-bound CameraX session binding and immediate unbinding |
| `androidx.lifecycle:lifecycle-runtime-ktx` / `runtime-compose` / `viewmodel-compose` | `2.8.7` | Lifecycle-aware `StateFlow` collection and `ViewModel` |
| `androidx.room:room-runtime` / `room-ktx` / `room-compiler` (KSP) | `2.7.0` | Local on-device SQLite persistence for Chat, Memory Vault, Journal, and Diagnostic Log |
| `androidx.security:security-crypto` | `1.1.0-alpha06` | Android Keystore-backed `EncryptedSharedPreferences` for API keys and preferences |
| `androidx.documentfile:documentfile` | `1.0.1` | SAF folder (`ACTION_OPEN_DOCUMENT_TREE`) file creation and document display names |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core` / `android` | `1.10.2` | Asynchronous Room, SAF I/O, sensor reads, and network execution |
| `com.squareup.okhttp3:okhttp` | `4.10.0` | Minimal HTTP client for user-initiated HTTPS LLM requests |
| `com.squareup.moshi:moshi-kotlin` + `moshi-kotlin-codegen` (KSP) | `1.15.2` | Code-generated JSON serialization for SAF backup bundles and OpenAI-compatible payloads |
| `junit` / `kotlinx-coroutines-test` / `robolectric` / `androidx.test` | `4.13.2` / `1.10.2` / `4.16.1` | Local JVM unit tests |

All unused template dependencies (including Firebase, Google Play Services, `play-services-location`, `accompanist-permissions`, `camera-view`, Retrofit, and HTTP logging interceptors) are commented out and excluded from the APK.

## What This App Cannot Do

- Cannot read SMS, call logs, contacts, email, calendar, clipboard, or other apps' content.
- Cannot use Accessibility services, screen capture, overlays, or install other packages.
- Cannot record audio or video (`RECORD_AUDIO` is never declared), nor capture camera frames automatically or save snapshots to gallery/external storage.
- Cannot access fine/GPS location (`ACCESS_FINE_LOCATION` is never declared), background location, or log coordinates in diagnostics. Coarse fixes are rounded to two decimal places.
- Cannot run sensors in the background, on a timer, or at app launch — every sensor switch starts OFF and executes only on explicit user action.
- Cannot scan Bluetooth or Wi-Fi networks, or start automatically at device boot (`RECEIVE_BOOT_COMPLETED` is never declared; the optional Discord Bridge starts only when explicitly enabled and tapped by the user, with a persistent visible notification and one-tap Stop).
- Cannot reply on Discord to non-allowlisted users, in non-configured guild channels, in bot DMs, to itself, or past 6 consecutive bot-to-bot turns without an Owner message.
- Cannot send analytics, crash reports, telemetry, ads, update checks, or silent/hidden background network requests.
- Cannot connect to Firebase, Google Play Services, or render WebViews.
- Cannot send chat requests or MCP JSON-RPC calls to unencrypted `http://` URLs outside `127.0.0.1`, nor call Perplexity outside `https://api.perplexity.ai`, GitHub outside `https://api.github.com`, Supermemory outside `https://api.supermemory.ai`, or Discord outside `wss://gateway.discord.gg` / `https://discord.com/api/v10/`.
- Cannot auto-upload local Room memories or journals to GitHub, Supermemory, or any cloud memory service — GitHub integration is strictly read-only (`github_list_files`, `github_get_file`), and Supermemory stays OFF by default until explicitly enabled.
- Cannot spawn local stdio processes or shell commands (`Runtime.exec`), perform dynamic code loading, execute native binaries, or contact hidden endpoints (MCP is HTTP JSON-RPC `tools/list` and `tools/call` only).
- Cannot autonomously trigger camera capture from model tool calls (camera remains user-button-triggered only).
- Cannot log memory contents, journal text, chat messages, Discord messages or usernames, tool queries, file contents, coordinates, speech text, image data, or API keys/tokens.

## Recent Changes

### 2026-12-13 — Persistent SAF Document Uploads (Text, PDF, Image, Audio, Video) + External SAF Backup
- **Files changed:**
  - `app/src/main/java/com/example/security/DiagnosticRedactor.kt`
  - `app/src/main/java/com/example/data/local/Entities.kt`
  - `app/src/main/java/com/example/data/local/Daos.kt`
  - `app/src/main/java/com/example/data/local/AppDatabase.kt` (`version = 2`, explicit `MIGRATION_1_2`)
  - `app/src/main/java/com/example/data/DocumentStorageManager.kt` *(new)*
  - `app/src/main/java/com/example/data/backup/BackupSerializer.kt`
  - `app/src/main/java/com/example/data/backup/RestorePlan.kt`
  - `app/src/main/java/com/example/data/backup/SafBackupManager.kt`
  - `app/src/main/java/com/example/tools/ToolCallingOrchestrator.kt`
  - `app/src/main/java/com/example/data/CompanionRepository.kt`
  - `app/src/main/java/com/example/ui/CompanionViewModel.kt`
  - `app/src/main/java/com/example/MainActivity.kt`
  - `app/src/main/java/com/example/ui/screens/MemoryVaultScreen.kt`
  - `app/src/test/java/com/example/ToolCallingOrchestratorTest.kt`
  - `app/src/test/java/com/example/DocumentBackupTest.kt` *(new)*
  - `README.md`
- **What changed:**
  - Implemented Mama's clean split: **Camera** stays strictly RAM-only and **Location/sensors** stay transient read-once, while user-picked **Documents** (text, Markdown, PDF, images, audio, video, general files — up to 5 MB each via Android SAF `ACTION_OPEN_DOCUMENT`) persist locally in Room (`documents` table) + app-private `filesDir/documents/`.
  - Included uploaded documents automatically in **SAF Export/Import** (lossless JSON parts with Base64 payload + real external files mirrored under `Obsidian/Documents/` and `Documents Index.md`) so an uninstall can never eat them.
  - Added a **Memories | Documents** switcher in Vault with upload, notes/tags editing, **Send to Chat** (attaches downscaled `<= 1024 px` JPEG for images or text excerpt for text/PDF/audio), and delete, plus `document_list` / `document_read` tools gated on `includeMemoryContext`.
- **Permissions added/removed:** none (uses Android SAF `ACTION_OPEN_DOCUMENT`).
- **Dependencies added/removed:** none (uses Android SDK `BitmapFactory`, `PdfRenderer`, `MediaMetadataRetriever`, `DocumentFile`).
- **Security, network, storage, or logging changes:** Explicit non-destructive Room `MIGRATION_1_2`; 5 MB bounded streaming copy; path-validated storage names; closed diagnostic codes (`document_save`, `document_delete`, `document_read`) with zero filenames or file content logged.

### 2026-12-13 — Upgrade Supermemory Integration to v5 API & Isolated `darren-sage` Namespace
- **Files changed:**
  - `app/src/main/java/com/example/security/EncryptedSettingsManager.kt`
  - `app/src/main/java/com/example/security/EndpointValidator.kt`
  - `app/src/main/java/com/example/tools/SupermemoryClient.kt`
  - `app/src/main/java/com/example/data/CompanionRepository.kt`
  - `app/src/main/java/com/example/ui/components/ToolsSettingsCard.kt`
  - `app/src/main/res/values/strings.xml`
  - `app/src/test/java/com/example/EndpointValidatorTest.kt`
  - `app/src/test/java/com/example/SupermemoryClientTest.kt` *(new)*
  - `README.md`
- **What changed:**
  - Migrated `SupermemoryClient` from retired `/v3/search` & `/v3/documents` routes to Supermemory v5 namespace endpoints: `POST https://api.supermemory.ai/ns/{namespace}/search` (`searchMode = "chunks"`, `threshold = 0.0`, `rewriteQuery = false`) and `POST https://api.supermemory.ai/ns/{namespace}/document`.
  - Updated default container tag from `"adhd"` to Mama's isolated `"darren-sage"` namespace with a one-tap Reset button in Settings and `"."`/`".."` traversal rejection in `EndpointValidator.validateSupermemoryTag`.
  - Added fail-soft top-5 context recall (`searchForContext`, short 4 s/6 s timeout) in `CompanionRepository` when both Supermemory and `includeMemoryContext` are explicitly enabled with a user-supplied API key.
  - Added JVM unit tests in `SupermemoryClientTest.kt` covering v5 URL building, direct + `data`-wrapped response parsing, default OFF/`darren-sage` state, and `sm_...` key redaction.
- **Permissions added/removed:** none.
- **Dependencies added/removed:** none.
- **Security, network, storage, or logging changes:** Stays OFF by default, HTTPS-only `https://api.supermemory.ai`, redirects disabled, zero logging interceptors, existing `EncryptedSharedPreferences` key + `SUPERMEMORY_CALL` closed diagnostic code.

### 2026-12-12 — Portrait atelier options (cosmetic only)
- **Files changed (cosmetic only):**
  - `app/src/main/java/com/example/avatar/AvatarState.kt`
  - `app/src/main/java/com/example/avatar/AvatarDirectiveParser.kt`
  - `app/src/main/java/com/example/ui/components/SageAvatarRenderer.kt`
  - `app/src/main/java/com/example/ui/components/ChatAvatarCanvas.kt`
  - `app/src/main/java/com/example/ui/screens/ChatScreen.kt`
  - `app/src/test/java/com/example/AvatarDirectiveParserTest.kt`
  - `README.md`
- **What changed:**
  - Added sage headpieces **Veil** and **Crest**, palettes **Nova**, **Abyss**, and **Pearl**, auras **Ribbon** and **Stars**, hair **Soft Waves** and **Side Braid**, and attire **Signal Scarf** and **Glass Gown**. Existing looks are unchanged.
  - Sage visor gained a faceted forehead jewel, eye catchlights, and a collar arc. Live portrait caption now names palette alongside form.
  - Avatar directive prompt and parser aliases (`veil`, `crest`) accept the new wire names. No new permissions, dependencies, storage keys, or network behavior.
- **Permissions added/removed:** none.
- **Dependencies added/removed:** none.
- **Security, network, storage, or logging changes:** none (existing encrypted avatar string keys).

### 2026-12-12 — MAMA Sage Holographic Visor Avatar Port (`mama-ui-avatar`)
- **Files changed (avatar visuals & studio):**
  - `app/src/main/java/com/example/avatar/AvatarState.kt`
  - `app/src/main/java/com/example/avatar/AvatarDirectiveParser.kt`
  - `app/src/main/java/com/example/security/EncryptedSettingsManager.kt`
  - `app/src/main/java/com/example/ui/components/SageAvatarRenderer.kt` *(new)*
  - `app/src/main/java/com/example/ui/components/ChatAvatarCanvas.kt`
  - `app/src/main/java/com/example/ui/components/AvatarCustomizerDialog.kt`
  - `app/src/test/java/com/example/AvatarDirectiveParserTest.kt`
  - `README.md`
  - Removed uploaded `mama-ui-avatar.zip` web reference archive after porting it to pure Compose Canvas.
- **What changed:**
  - Ported `SageAvatar.tsx` directly into pure Jetpack Compose Canvas (`SageAvatarRenderer.kt`): pearlescent shell, side ear-pods, cosmic-glass visor with reflection and diamond jewel, 3 headpiece forms (**Sage • Halo**, **Sage • Lynx**, **Sage • Crown**), 6 new palettes (**Aurora**, **Orchid**, **Ember**, **Jade**, **Lunar**, **Solar**), **Surprised** expression, blush marks, twinkling 4-point sparkles, floating motion, and animated equalizer bars while thinking.
  - Set default avatar look to **Sage • Halo + Aurora + 65% energy + Sparks** (matching `AVATAR.md`), while preserving all existing Human & Geometric forms and classic palettes.
  - Updated `AvatarCustomizerDialog` with a dedicated **MAMA SAGE PORTRAIT** selector and gradient palette swatch grid, and updated `AvatarDirectiveParser` + unit tests.
- **Permissions added/removed:** none.
- **Dependencies added/removed:** none.
- **Security, network, storage, or logging changes:** none (uses existing `EncryptedSharedPreferences` avatar keys).

### 2026-12-12 — Signal Wave & Deep Midnight Glass Visual Redesign (Cosmetic Only)
- **Files changed (cosmetic only):**
  - `app/src/main/java/com/example/ui/theme/Color.kt`
  - `app/src/main/java/com/example/ui/theme/Theme.kt`
  - `app/src/main/java/com/example/ui/components/SignalWaveBackdrop.kt` *(new)*
  - `app/src/main/java/com/example/MainActivity.kt`
  - `app/src/main/java/com/example/ui/screens/ChatScreen.kt`
  - `app/src/main/java/com/example/ui/screens/MemoryVaultScreen.kt`
  - `app/src/main/java/com/example/ui/screens/JournalScreen.kt`
  - `app/src/main/java/com/example/ui/screens/SettingsStatusScreen.kt`
  - `README.md`
  - Removed uploaded `mama-ui-visuals.zip` web reference archive after porting its visuals into native Compose.
- **What changed:**
  - Ported the `mama-ui-visuals` Deep Midnight Glass palette (`#080D19` workspace, `#0C1221` header/nav, `#A3CAFF29` ice-blue glass borders, `#1D407C` user bubbles, `#19263BF5` assistant bubbles, `#172239` composer with `#4FD8F4` focus highlight) into Material 3 theme tokens.
  - Added pure Jetpack Compose Canvas `SignalWaveBackdrop` porting `signal.svg`'s 36-strand cyan-to-violet wave ribbon (`#05BCFF` → `#60FAFF` → `#648DFF` → `#BA81FF` → `#785AFA`), luminous lead ridge, corner ambient glows, and drifting `#B5DCFF` starlight field behind the chat panel.
  - Added `GlowingStatusPill` (glowing indicator dot badge) and `StabilityAccentBar` (`#568BFF` → `#2BE0F5` → `#88FFEC`) across screen headers.
- **Permissions added/removed:** none.
- **Dependencies added/removed:** none.
- **Security, network, storage, or logging changes:** none (strictly cosmetic UI).

### 2026-12-11 — Built-in Meta Muse-Ember Automatic Model Fallback Chain
- **Files changed:**
  - `app/src/main/java/com/example/data/network/ModelFallbackRouter.kt` *(new)*
  - `app/src/main/java/com/example/data/network/LlmClient.kt`
  - `app/src/main/java/com/example/security/EncryptedSettingsManager.kt`
  - `app/src/main/java/com/example/tools/ToolCallingOrchestrator.kt`
  - `app/src/main/java/com/example/ui/screens/SettingsStatusScreen.kt`
  - `app/src/test/java/com/example/ModelFallbackRouterTest.kt` *(new)*
  - `README.md`
- **What changed:**
  - Pre-filled Mama's Meta `muse-ember` lineage chain (`meta/muse-ember-1.1:free` → `meta/muse-ember` → `particle-ai/particle-1:free` → `nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free` → `nvidia/nemotron-3-ultra-550b-a55b:free`) with editable fallback models and a reset button in Settings.
  - Automatic failover on `402` (no credits), `404`, `408`, `429`, `5xx`, or transient network/empty errors; stops immediately on `401`/`403` auth errors.
- **Permissions added/removed:** none.
- **Dependencies added/removed:** none.
- **Security, network, storage, or logging changes:** none (uses existing HTTPS endpoint validation and `EncryptedSharedPreferences`).

### 2026-12-11 — Obsidian Markdown Export, 10 MB Bounded SAF Import & Strict OFF Toggles
- **Files changed:**
  - `app/src/main/java/com/example/data/backup/BackupSerializer.kt`
  - `app/src/main/java/com/example/data/backup/SafBackupManager.kt`
  - `app/src/main/java/com/example/data/CompanionRepository.kt`
  - `app/src/main/java/com/example/tools/ToolCallingOrchestrator.kt`
  - `app/src/test/java/com/example/BackupSerializerTest.kt`
  - `app/src/test/java/com/example/ToolCallingOrchestratorTest.kt`
  - `README.md`
- **What changed:**
  - SAF Export now writes BOTH the lossless timestamped JSON bundle (`mama-backup-YYYYMMDD-HHmmss.json`) AND Obsidian-compatible Markdown files (`Obsidian/Journals/Mama YYYY-MM-DD.md`, `Obsidian/Memories/Memories Index.md`, and individual memory `.md` notes with YAML frontmatter, updated in place) into the user-chosen SAF folder (e.g. inside `/sdcard/Documents/`).
  - Hardened `SafBackupManager.readBundleFromDocument` with a 10 MB streaming byte cap (`readStreamBounded`, 8 KB chunks + length pre-check) so oversized files fail fast with a clear error instead of exhausting memory.
  - Gated `memory_search`/`memory_save` on `includeMemoryContext` and `journal_read`/`journal_write` on `includeJournalContext` in `ToolCallingOrchestrator` so toggling either switch OFF prevents both prompt injection and tool access.
- **Permissions added/removed:** none.
- **Dependencies added/removed:** none.
- **Security, network, storage, or logging changes:** bounded SAF import stream (10 MB max) and stricter OFF gating for local memory/journal tools; SAF export mirrors Markdown files inside the user-selected SAF folder only.

### 2026-12-10 — Avatar Graphics & Live Portrait Stage Enhancement
- **Files changed:**
  - `app/src/main/java/com/example/ui/components/ChatAvatarCanvas.kt`
  - `app/src/main/java/com/example/ui/screens/ChatScreen.kt`
  - `app/src/main/java/com/example/ui/components/AvatarCustomizerDialog.kt`
  - `README.md`
- **What changed:**
  - Upgraded `ChatAvatarCanvas.kt` (100% pure Jetpack Compose Canvas) with multi-stop radial face/skin shading, bangs & chin cast shadows, warm cheek blush, collarbone definition, directional palette rim lighting, layered eyes (sclera, limbal ring, radial gradient iris, pupil, dual catchlights, tapered lash lines), curved sculpted eyebrows, subtle nose & lip shading, glossy hair sheen + gently swaying accent strands, and glowing attire seams/clasps.
  - Upgraded all 5 geometric forms (`CRYSTAL`, `ORB`, `STAR`, `HEX`, `PULSE_RING`) with multi-facet 3D shading and Fresnel glass highlights.
  - Split aura rendering into back (`drawAuraBack`) and front (`drawAuraFront`) layers for 3D wrap-around depth, added smooth `animateFloatAsState` transitions for energy and head tilt, and added LOD scaling (`highDetail = minDim >= 110f`) so tiny chat-bubble avatars stay crisp while larger portraits show full detail.
  - Added a collapsible `148.dp` Live Portrait Stage in `ChatScreen.kt` (collapsed by default, toggled via chevron in the header) and enlarged the showcase preview in `AvatarCustomizerDialog.kt` to `156.dp`.
- **Permissions added/removed:** none.
- **Dependencies added/removed:** none.
- **Security, network, storage, or logging changes:** none.
