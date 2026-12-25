package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.DocumentStorageManager
import com.example.data.network.LlmAttachmentType
import com.example.data.network.ModelFallbackRouter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AudioRoutingAndTranscriptTest {

    @Test
    fun audioCandidateChainPromotesOmniAndGeminiModelsAheadOfPrimary() {
        val textChain = ModelFallbackRouter.buildCandidateChain(
            primaryModel = ModelFallbackRouter.DEFAULT_PRIMARY_MODEL,
            fallbackModelsRaw = ModelFallbackRouter.DEFAULT_FALLBACK_MODELS_TEXT,
        )
        assertEquals("meta/muse-ember-1.1", textChain.first())

        val audioChain = ModelFallbackRouter.buildAudioCandidateChain(
            primaryModel = ModelFallbackRouter.DEFAULT_PRIMARY_MODEL,
            fallbackModelsRaw = ModelFallbackRouter.DEFAULT_FALLBACK_MODELS_TEXT,
        )
        assertEquals("nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free", audioChain.first())
        // Primary and all other fallbacks are still preserved in order behind audio-capable models
        assertTrue(audioChain.contains("meta/muse-ember-1.1"))
        assertEquals(textChain.toSet(), audioChain.toSet())
        assertEquals(textChain.size, audioChain.size)

        assertTrue(ModelFallbackRouter.isLikelyNativeAudioModel("google/gemini-2.5-flash"))
        assertTrue(ModelFallbackRouter.isLikelyNativeAudioModel("nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free"))
        assertFalse(ModelFallbackRouter.isLikelyNativeAudioModel("meta/muse-ember-1.1"))
    }

    @Test
    fun smallSupportedAudioAttachesBothNativeInputAudioAndTranscript() = runBlocking {
        val tmp = File.createTempFile("mama-audio-test-", ".mp3")
        tmp.deleteOnExit()
        tmp.writeBytes(ByteArray(128) { it.toByte() })

        var transcriberCalled = false
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = DocumentStorageManager(context = context)
        val res = storage.prepareFileForLlm(
            file = tmp,
            fileName = "clip.mp3",
            mimeType = "audio/mpeg",
            audioTranscriber = { _, mime ->
                transcriberCalled = true
                assertEquals("audio/mpeg", mime)
                Result.success("Hello Mama from audio test.")
            },
        )
        assertTrue(res.isSuccess)
        val payload = res.getOrThrow()
        assertTrue("Expected audioTranscriber to run even for MP3 <= 12 MiB", transcriberCalled)
        assertEquals(1, payload.llmAttachments.size)
        assertEquals(LlmAttachmentType.AUDIO, payload.llmAttachments.first().type)
        assertEquals("mp3", payload.llmAttachments.first().audioFormat)
        assertTrue(payload.textContext.contains("[Audio Transcript — clip.mp3]"))
        assertTrue(payload.textContext.contains("Hello Mama from audio test."))
        assertTrue(payload.summaryLabel.contains("Transcript"))
    }
}
