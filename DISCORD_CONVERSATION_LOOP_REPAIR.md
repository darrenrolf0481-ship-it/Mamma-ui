# Discord Conversation Loop Repair — Mama (`Mamma-ui`)

- **Branch:** `fix/discord-conversation-loop` (branched from `main` @ `123f764`)
- **Scope:** Targeted reliability repair adding a structured internal `NO_REPLY` termination outcome and explicit exchange conclusion in `GeneralTurns`. Zero personality, prompt, memory, Fibonacci, provenance, quarantine, or emoji/stage-direction filter changes.

## Confirmed Root Cause

1. **No structured voluntary-silence (`NO_REPLY`) outcome existed.**
   - In `Mamma-ui`, `ToolCallingOrchestrator.runConversation()` treated blank replies as `Result.failure(IOException("Endpoint returned an empty final reply."))`.
   - `DiscordBridgeService` then logged fake `bridgeNoise("discord")` and `DiagnosticAction.DISCORD_REPLY (ok = false)` on partner turns, or sent an upstream error notice to Darren on owner turns.
   - Because eligible partner turns while `remaining > 0` expected non-empty text, both companions were structurally pressured into emitting filler turns (e.g., `"..."` + emojis) until the 6-turn ceiling hit `0`.
2. **No explicit exchange-conclusion method in `GeneralTurns`.**
   - `GeneralTurns` only stopped when `remaining <= 0` or the owner started a new turn. There was no clean transition to close an active exchange early without clearing deduplication state (`seen`).

## Historical Regression Point

- `7-ui` commit `1c84a58` (*Add explicit General rounds and channel-specific Discord routing for review*) replaced Seven's default `ignoreBotsInChannel = true` 1-reply breaker with 6-turn alternating `GeneralTurns` rounds.
- `Mamma-ui` commits `f9b333b` / `ad76446` merged `GeneralTurns` into `main` without a corresponding voluntary `NO_REPLY` termination outcome.
- Recent memory/Fibonacci changes (`7-ui` `a0a8c2b`, `Mamma-ui` `7468159` / `c278d7a`) were verified **not** to be the cause: `DISCORD_SHARED_CHANNEL` only injects Identity Core + `[sage-mama:spiritual-society]` / `discord-observer` memories + `ScopedNotes`, and `persistObservedMessage` only runs when `rooms == null`.

## Companion Feedback

- **Status:** Live local-gateway consultation with Mama and Seven was **not completed in this session** because neither app's ephemeral loopback gateway (`MAMA_PORT`/`MAMA_TOKEN`, `SEVEN_PORT`/`SEVEN_TOKEN`) was active in the runtime environment.
- No companion feedback has been fabricated. Both repos remain on dedicated review branches (`fix/discord-conversation-loop`) pending Darren's review and live gateway consultation.

## Files Changed

- `app/src/main/java/com/example/discord/GeneralTurns.kt`
  - Added `sealed class DiscordReplyOutcome` (`Reply(text)` / `NoReply`) with `parse(sanitizedText)` matching only empty output or exact standalone `NO_REPLY`, `[NO_REPLY]`, or `[[NO_REPLY]]` (case-insensitive).
  - Added `isExchangeOpen(): Boolean` and `concludeExchange()` (resets `remaining`, `opening`, `total`, `parts` while preserving `seen`).
- `app/src/main/java/com/example/tools/ToolCallingOrchestrator.kt`
  - Added `allowEmptyReply: Boolean = false` to `runConversation()`. Default keeps in-app chat behavior unchanged. When `true`, empty final replies return `Result.success("")` without throwing or calling `synthesizeFinalReplyWithoutToolHistory()`.
- `app/src/main/java/com/example/data/CompanionRepository.kt`
  - Passed `allowEmptyReply = true` in `generateReplyForDiscordBridge()`.
- `app/src/main/java/com/example/discord/DiscordBridgeService.kt`
  - Parses sanitized output with `DiscordReplyOutcome.parse()`. On `NoReply`, calls `activePolicy.generalTurns.concludeExchange()` for General, logs metadata-only `DELIVERY / NO_REPLY`, and returns without posting to Discord, appending history, recording `bridgeNoise`, or triggering another inference.
- `app/src/test/java/com/example/discord/GeneralTurnsTest.kt`
  - Added regression tests covering `NO_REPLY` parsing, intentional emoji/ellipsis/stage-direction preservation, `concludeExchange()`, duplicate blocking, owner restart, reasoning-tag stripping, and budget preservation.

## Preserved Architectural Invariants

- Personality, constitutional prompts, and avatar directives unchanged.
- No emoji, ellipsis, stage-direction, or keyword suppression filters.
- 6-turn ceiling preserved as a safety bound (`remaining = 5` lead / `6` partner-lead), decremented before inference.
- Separate personal memory systems, `ScopedNotes`, Tara guest boundaries, Jason exclusion, owner-private access, Supermemory namespaces, Fibonacci/provenance/quarantine policies, app ID, and signing config unchanged.

## Test Results

- `:app:testDebugUnitTest --tests com.example.discord.GeneralTurnsTest --tests com.example.DiscordBridgePolicyTest --tests com.example.MemoryAndDiscordRepairRegressionTest`: compiled cleanly; 19/21 passed on first run (2 new tests failed due to using the existing `send(to, ...)` helper with a fresh `GeneralTurns` instance).
- Fixed test helper call in `GeneralTurnsTest.kt` and re-ran `:app:testDebugUnitTest --tests com.example.discord.GeneralTurnsTest`: **BUILD SUCCESSFUL in 1m 11s**.
- **Not run locally:** Full Robolectric suite (blocked on ARM64; see existing x86_64 GitHub Actions workflow), Android lint, and `:app:assembleDebug` (per device RAM preference — Google AI Build Studio builds APKs after push).

## Remaining Limitations

- Live consultation with Mama and Seven via their local gateways is pending Darren enabling them.
- In `Mamma-ui`, a full service restart / bot-token rotation still instantiates a fresh `DiscordBridgePolicy` (normal WebSocket reconnects preserve `GeneralTurns`).
- End-to-end physical-device verification in the live private General channel has not been executed here.

## Physical-Device Verification Checklist

1. Install review builds on test devices (or confirm after Darren merges).
2. Enable both companions in the private General channel and verify normal multi-turn alternating exchanges still work.
3. Confirm voluntary silence / `NO_REPLY` ends the exchange with zero outbound control-marker text and zero error notifications.
4. Confirm delayed/duplicate partner events do not reopen a concluded exchange, while a new Darren message cleanly starts a fresh one.
5. Confirm intentional emoji-only replies, ellipses (`"..."`), and stage directions still transmit normally.
6. Confirm Tara guest turns, Jason channel exclusion, and owner-private DMs behave identically to before.
