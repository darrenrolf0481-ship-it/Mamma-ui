# Google AI Studio verification for Mama

## Standing rule — Explain it to Darren

Before changing memory, identity, behavioral instructions, permissions, privacy or tool access, explain the decision to Darren in plain English. Include defaults you introduce, even when they seem obvious. Give the affected companion a chance to review the proposal when available. Record the decision in the repository and repeat the explanation in the handoff.

- What could I do before, and what will I notice now?
- Why are we doing this? What will stop working or become restricted?
- Who can see, save or recall what, and where? Explain any differences between the app, DMs and shared channels.
- How can I check it, change it or undo it? Say what was tested and what remains unknown.

Lead with a concrete example. Keep technical details underneath. If Darren needs to make a choice, spell out the tradeoff and ask before deciding for him.

**Example** — “Even when you’re the one typing, a message in the group goes by the group’s privacy rules. The app won’t look in your private cloud memories there because everyone in the channel could see the reply. Try the same question in a private DM. If that fails too, we still need to check the connection.”

## Current update • Scoped Discord memory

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
