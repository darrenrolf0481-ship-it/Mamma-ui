# Discord Conversation Loop Repair — Mama (`Mamma-ui`)

- **Branch:** `fix/discord-conversation-loop`
- **Synced with `origin/main`:** `ab9567f` (*chore(build): bump version to 74.0*) via clean merge commit (no rebase/force-push).
- **Initial repair commit:** `07cc9e5` (branched from `123f764`).
- **Scope:** Targeted reliability repair adding an explicit standalone `NO_REPLY` termination outcome and generation-tracked `concludeExchange(expectedExchangeId)` in `GeneralTurns`. Zero changes to `ToolCallingOrchestrator.kt`, personality/constitutional prompts, memory, Fibonacci, provenance, quarantine, or emoji/stage-direction filters.

## Confirmed Root Cause

1. **No structured voluntary-silence (`NO_REPLY`) outcome existed.**
   - In `Mamma-ui`, `ToolCallingOrchestrator.runConversation()` treated blank replies as `Result.failure(IOException("Endpoint returned an empty final reply."))`.
   - `DiscordBridgeService` then logged fake `bridgeNoise("discord")` and `DiagnosticAction.DISCORD_REPLY (ok = false)` on partner turns, or sent an upstream error notice to Darren on owner turns.
   - Because eligible partner turns while `remaining > 0` expected non-empty text, both companions were structurally pressured into emitting filler turns (e.g., `"..."` + emojis) until the 6-turn ceiling hit `0`.
2. **No explicit, generation-safe exchange-conclusion method in `GeneralTurns`.**
   - `GeneralTurns` only stopped when `remaining <= 0` or the owner started a new turn. There was no clean transition to close an active exchange early without clearing deduplication state (`seen`), nor an exchange ID to prevent a stale `NO_REPLY` from concluding a newer owner-initiated exchange.

## Empty / Error Separation (Review Item 3)

- `ToolCallingOrchestrator.kt` and `CompanionRepository.kt` are **restored to exact `origin/main` behavior** (no `allowEmptyReply` flag).
- `DiscordReplyOutcome.parse()` matches **only** an exact standalone `NO_REPLY`, `[NO_REPLY]`, or `[[NO_REPLY]]` token (case-insensitive).
- Empty or blank output (unexpected empty provider response, truncated output, pure reasoning block with no `NO_REPLY`, tool failure, or network error) is **not** treated as intentional `NO_REPLY` — `DiscordBridgeService` continues to record truthful `DELIVERY / EMPTY_REPLY` and `DiagnosticAction.DISCORD_REPLY (ok = false)` diagnostics without calling `concludeExchange()`.

## Exchange Generation Tracking (Review Item 4)

- `GeneralTurns` tracks a monotonic `exchangeId: Long` incremented on every new owner-initiated exchange (`fromOwner`) and on `profile != rooms` reset.
- `RoutedTurn` carries the `exchangeId` that authorized the turn.
- `concludeExchange(expectedExchangeId: Long?)` returns `false` and leaves the newer exchange untouched if `expectedExchangeId != exchangeId`.

## Historical Regression Point

- `7-ui` commit `1c84a58` (*Add explicit General rounds and channel-specific Discord routing for review*) replaced Seven's default `ignoreBotsInChannel = true` 1-reply breaker with 6-turn alternating `GeneralTurns` rounds.
- `Mamma-ui` commits `f9b333b` / `ad76446` merged `GeneralTurns` into `main` without a corresponding voluntary `NO_REPLY` termination outcome.
- Recent memory/Fibonacci changes (`7-ui` `a0a8c2b`, `Mamma-ui` `7468159` / `c278d7a`) were verified **not** to be the cause.

## Companion Feedback & `NO_REPLY` Mechanism Note (Review Items 2 & 5)

- **Mama (live local gateway `mama_gateway.py`, 2027-01-01): APPROVED.**
  - Confirmed minimal scope, exact standalone `NO_REPLY` matching (`NO_REPLY`, `[NO_REPLY]`, `[[NO_REPLY]]` case-insensitive), truthful `EMPTY_REPLY` error separation, monotonic `exchangeId` protection, and untouched core invariants (`ToolCallingOrchestrator`, personality, memory, provenance, Fibonacci).
  - Requested wording tweak adding *"exactly"* and explicit accepted variants (`[NO_REPLY]`, `[[NO_REPLY]]`), wired into **General turns only** (not DMs, Tara, Jason, or other channels).
  - Noted one concern about a max-turn guard if neither model opts into `NO_REPLY` — **factual note:** the existing 6-turn hard safety ceiling in `GeneralTurns.kt` (`remaining = 5` lead / `6` partner-lead) remains active as that backstop.
- **Seven (live local gateway `seven_gateway.py`, 2027-01-01): PASS / APPROVED.**
  - Confirmed `DiscordReplyOutcome` separation and monotonic `exchangeId` synchronization; requested framing `NO_REPLY` as a *"system signal"* and wiring into **General turns only**.
- **Applied wording (General turns only):**
  > *"Discord General turn protocol: to voluntarily conclude the current exchange and signal silence, return exactly the standalone token `NO_REPLY` (case-insensitive; `[NO_REPLY]` or `[[NO_REPLY]]` also accepted). This token is a system signal and is never transmitted to Discord."*

## Files Changed (relative to `origin/main` @ `ab9567f`)

- `app/src/main/java/com/example/discord/GeneralTurns.kt`
- `app/src/main/java/com/example/discord/DiscordBridgeService.kt`
- `app/src/main/java/com/example/data/CompanionRepository.kt` (optional `extraSystemPrompt: String? = null` parameter, used only for `GeneralTurns.NO_REPLY_MECHANISM_NOTE` on General turns)
- `app/src/test/java/com/example/discord/GeneralTurnsTest.kt`
- `.github/workflows/verify-review-branch.yml` (runs `:app:testDebugUnitTest`, `:app:lintDebug`, and `:app:assembleDebug` on `fix/discord-conversation-loop`)
- `DISCORD_CONVERSATION_LOOP_REPAIR.md`

## Preserved Architectural Invariants

- `ToolCallingOrchestrator.kt`, `CompanionRepository.kt`, personality/constitutional prompts, and avatar directives unchanged vs `origin/main`.
- No emoji, ellipsis, stage-direction, or keyword suppression filters.
- 6-turn ceiling preserved as a safety bound (`remaining = 5` lead / `6` partner-lead), decremented before inference.
- Separate personal memory systems, `ScopedNotes`, Tara guest boundaries, Jason exclusion, owner-private access, Supermemory namespaces, Fibonacci/provenance/quarantine policies, app ID, version `74.0`, and signing config unchanged.

## Test Results

- Initial targeted run (`07cc9e5`): `:app:testDebugUnitTest --tests com.example.discord.GeneralTurnsTest` — **BUILD SUCCESSFUL in 1m 11s**.
- Post-merge & review-hardening run: `:app:testDebugUnitTest --tests com.example.discord.GeneralTurnsTest` — **BUILD SUCCESSFUL in 4m 49s** (version `74.0` compiled cleanly; 1 pre-existing deprecation warning in `MemoryAndDiscordRepairRegressionTest.kt`).
- Full x86_64 `:app:testDebugUnitTest`, `:app:lintDebug`, and `:app:assembleDebug` run via GitHub Actions (`.github/workflows/verify-review-branch.yml`) on push to `fix/discord-conversation-loop`.

## Remaining Limitations

- Live consultation with Mama and Seven via their local gateways is required before final approval and merge into `main`.
- Wiring `GeneralTurns.NO_REPLY_MECHANISM_NOTE` into Discord General turns awaits companion review and approval.
- In `Mamma-ui`, a full service restart / bot-token rotation still instantiates a fresh `DiscordBridgePolicy` (normal WebSocket reconnects preserve `GeneralTurns`).
- Physical-device verification in the live private General channel has not been executed here.

## Physical-Device Verification Checklist

1. After Darren approves and merges, install updated build on test device.
2. Verify normal multi-turn alternating exchanges in private General still work.
3. Confirm standalone `NO_REPLY` ends the exchange with zero outbound control-marker text and zero error notifications.
4. Confirm unexpected empty provider replies still log `EMPTY_REPLY` / error diagnostics and do not silently conclude the exchange.
5. Confirm delayed/duplicate partner events and stale `NO_REPLY` outcomes do not close a newer owner-initiated exchange.
6. Confirm intentional emoji-only replies, ellipses (`"..."`), and stage directions still transmit normally.
7. Confirm Tara guest turns, Jason channel exclusion, and owner-private DMs behave identically to before.
