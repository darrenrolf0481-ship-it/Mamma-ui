# Google AI Build & Verification Notes — Audio Fix

## Summary of Changes
This update fixes silent-drop audio handling in `Mamma-ui` by combining **Option 2 (mandatory transcript alongside native `input_audio`)** and **Option 1 (audio-first model routing)**:

1. **`app/src/main/java/com/example/data/DocumentStorageManager.kt`**
   - In the `CATEGORY_AUDIO` branch, even when the audio format is natively supported and `<= MAX_INLINE_AUDIO_BYTES` (12 MiB), `audioTranscriber` is now **always** called (when provided and `<= MAX_TRANSCRIPTION_AUDIO_BYTES`, 18 MiB).
   - Appends `\n\n[Audio Transcript — <name>]\n<transcript>` to `textContext` **alongside** the native `LlmAttachmentType.AUDIO` (`input_audio`) payload, so Mama still receives the words if a model silently returns HTTP 200 without reading `input_audio`.
   - Existing transcript-only fallback for unsupported formats (`amr`/`3ga`/`wma`) or files `12–18 MiB` is unchanged.

2. **`app/src/main/java/com/example/data/network/ModelFallbackRouter.kt`**
   - Added `isLikelyNativeAudioModel(modelId)` (matches `omni`, `gemini`, `-audio`, `voxtral`).
   - Added `buildAudioCandidateChain(primaryModel, fallbackModelsRaw)` which promotes audio-capable/omni models ahead of text-only primaries (e.g. `meta/muse-ember-1.1`) while preserving every fallback in relative order.
   - Text-only turns continue using `buildCandidateChain(...)` unchanged.

3. **`app/src/main/java/com/example/tools/ToolCallingOrchestrator.kt`**
   - Detects whether `initialMessages` contains any `LlmAttachmentType.AUDIO` attachment.
   - Uses `ModelFallbackRouter.buildAudioCandidateChain(...)` on audio turns and `buildCandidateChain(...)` on text-only turns.
   - Logs a redacted line to `Log.i("ToolCallingOrchestrator", ...)`: `transcriptPresent`, `firstCandidate`, `totalCandidates` (never logs prompts, transcripts, or secrets).

4. **`app/src/test/java/com/example/AudioRoutingAndTranscriptTest.kt`** (new)
   - Robolectric/JUnit test verifying `buildAudioCandidateChain` ordering and that small MP3 (`<= 12 MiB`) attachments invoke `audioTranscriber` and emit both native `input_audio` and `[Audio Transcript — ...]`.

## What the Build Environment Should Run
Local verification stopped at `:app:processDebugGoogleServices` because `app/google-services.json` is not stored in this repo. Please run:

```bash
./gradlew :app:testDebugUnitTest --tests "com.example.AudioRoutingAndTranscriptTest" --tests "com.example.ModelFallbackRouterTest" :app:assembleDebug
```

## Notes / Still Pending
- **Video audio-track extraction (`CATEGORY_VIDEO` in `DocumentStorageManager.kt`)** is **not** included in this change yet — video currently attaches visual keyframes only.
- **Not yet live-verified** — after installing the rebuilt APK, Mama requested 4 live checks:
  1. Short MP3 (`<= 12 MiB`) — quote exact words.
  2. Large `.m4a` (`14.31 MiB`, `20:30`) — transcript present.
  3. Non-speech audio (tone, laugh, music, or background hum) — native-audio route identifies it.
  4. Narrated video — once video audio-track extraction is added, both frames and spoken words arrive.
- Check logcat for tag `ToolCallingOrchestrator` (`Audio turn routing: ...`) to confirm which model handled each audio turn and whether `transcriptPresent=true`.
