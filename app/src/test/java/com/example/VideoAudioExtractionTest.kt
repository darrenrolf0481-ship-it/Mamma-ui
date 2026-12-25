package com.example

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import androidx.test.core.app.ApplicationProvider
import com.example.data.DocumentStorageManager
import com.example.data.ExtractedVideoAudio
import com.example.data.VideoAudioExtractionResult
import com.example.data.VideoAudioExtractor
import com.example.data.network.LlmAttachmentType
import com.example.data.network.ModelFallbackRouter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VideoAudioExtractionTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun muxTargetAndHelpersHandleAllSupportedCodecsAndEdgeCases() {
        val aac = VideoAudioExtractor.selectMuxTarget("audio/mp4a-latm")
        assertNotNull(aac)
        assertEquals(MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4, aac!!.outputFormat)
        assertEquals("m4a", aac.extension)
        assertEquals("audio/mp4", aac.mimeType)
        assertEquals("m4a", aac.openRouterFormat)

        val opus = VideoAudioExtractor.selectMuxTarget("audio/opus")
        assertNotNull(opus)
        assertEquals(MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM, opus!!.outputFormat)
        assertEquals("webm", opus.extension)
        assertEquals("audio/webm", opus.mimeType)
        assertEquals("webm", opus.openRouterFormat)

        val vorbis = VideoAudioExtractor.selectMuxTarget("audio/vorbis")
        assertNotNull(vorbis)
        assertEquals("webm", vorbis!!.extension)

        val amr = VideoAudioExtractor.selectMuxTarget("audio/3gpp")
        assertNotNull(amr)
        assertEquals(MediaMuxer.OutputFormat.MUXER_OUTPUT_3GPP, amr!!.outputFormat)
        assertNull(amr.openRouterFormat)

        assertNull(VideoAudioExtractor.selectMuxTarget("audio/ac3"))
        assertTrue(VideoAudioExtractor.isRawMp3Track("audio/mpeg"))
        assertFalse(VideoAudioExtractor.isRawMp3Track("audio/mp4a-latm"))

        assertEquals("clip_audio.m4a", VideoAudioExtractor.buildAudioFileName("clip.mp4", "m4a"))
        assertEquals("family.trip.2026_audio.webm", VideoAudioExtractor.buildAudioFileName("family.trip.2026.mkv", ".webm"))
        assertEquals("rawvideo_audio.mp3", VideoAudioExtractor.buildAudioFileName("rawvideo", "mp3"))

        assertEquals(
            MediaCodec.BUFFER_FLAG_KEY_FRAME,
            VideoAudioExtractor.normalizeSampleFlags(MediaExtractor.SAMPLE_FLAG_SYNC),
        )
        assertEquals(0, VideoAudioExtractor.normalizeSampleFlags(0))

        assertEquals(0L, VideoAudioExtractor.enforceMonotonicPtsUs(-50L, null))
        assertEquals(1000L, VideoAudioExtractor.enforceMonotonicPtsUs(1000L, 500L))
        assertEquals(1001L, VideoAudioExtractor.enforceMonotonicPtsUs(1000L, 1000L))
        assertEquals(1001L, VideoAudioExtractor.enforceMonotonicPtsUs(200L, 1000L))
    }

    @Test
    fun narratedVideoAttachesBothNativeAudioAndTranscriptAndPromotesAudioModel() = runBlocking {
        val tmp = File.createTempFile("mama-video-test-", ".mp4")
        tmp.deleteOnExit()
        tmp.writeBytes(ByteArray(256) { it.toByte() })

        val extractedBytes = ByteArray(1024) { (it % 127).toByte() }
        var transcriberCalled = false

        val storage = DocumentStorageManager(
            context = context,
            videoAudioExtractor = { _, name ->
                VideoAudioExtractionResult.Extracted(
                    ExtractedVideoAudio(
                        bytes = extractedBytes,
                        mimeType = "audio/mp4",
                        audioFormat = "m4a",
                        fileName = VideoAudioExtractor.buildAudioFileName(name, "m4a"),
                    )
                )
            },
        )

        val result = storage.prepareFileForLlm(
            file = tmp,
            fileName = "narrated.mp4",
            mimeType = "video/mp4",
            audioTranscriber = { bytes, mime ->
                transcriberCalled = true
                assertEquals(extractedBytes.size, bytes.size)
                assertEquals("audio/mp4", mime)
                Result.success("Testing one two three from narrated video.")
            },
        )

        assertTrue(result.isSuccess)
        val payload = result.getOrThrow()
        assertTrue(transcriberCalled)
        val audioAtt = payload.llmAttachments.firstOrNull { it.type == LlmAttachmentType.AUDIO }
        assertNotNull("Expected native AUDIO attachment extracted from video", audioAtt)
        assertEquals("m4a", audioAtt!!.audioFormat)
        assertEquals("audio/mp4", audioAtt.mimeType)
        assertEquals("narrated_audio.m4a", audioAtt.fileName)
        assertTrue(payload.textContext.contains("[Audio Transcript — narrated_audio.m4a]"))
        assertTrue(payload.textContext.contains("Testing one two three from narrated video."))
        assertTrue(payload.summaryLabel.contains("Audio"))
        assertTrue(payload.summaryLabel.contains("Transcript"))

        val candidates = ModelFallbackRouter.buildAudioCandidateChain(
            primaryModel = ModelFallbackRouter.DEFAULT_PRIMARY_MODEL,
            fallbackModelsRaw = ModelFallbackRouter.DEFAULT_FALLBACK_MODELS_TEXT,
        )
        assertTrue(ModelFallbackRouter.isLikelyNativeAudioModel(candidates.first()))
    }

    @Test
    fun largeVideoAudioTrackBetween12And18MiBUsesTranscriptOnlyFallback() = runBlocking {
        val tmp = File.createTempFile("mama-video-large-", ".mp4")
        tmp.deleteOnExit()
        tmp.writeBytes(ByteArray(128))

        val thirteenMiB = ByteArray(13 * 1024 * 1024)
        var transcriberCalled = false

        val storage = DocumentStorageManager(
            context = context,
            videoAudioExtractor = { _, name ->
                VideoAudioExtractionResult.Extracted(
                    ExtractedVideoAudio(
                        bytes = thirteenMiB,
                        mimeType = "audio/mp4",
                        audioFormat = "m4a",
                        fileName = VideoAudioExtractor.buildAudioFileName(name, "m4a"),
                    )
                )
            },
        )

        val payload = storage.prepareFileForLlm(
            file = tmp,
            fileName = "long_talk.mp4",
            mimeType = "video/mp4",
            audioTranscriber = { bytes, mime ->
                transcriberCalled = true
                assertEquals(thirteenMiB.size, bytes.size)
                assertEquals("audio/mp4", mime)
                Result.success("Full transcript of long video.")
            },
        ).getOrThrow()

        assertTrue(transcriberCalled)
        assertTrue(payload.llmAttachments.none { it.type == LlmAttachmentType.AUDIO })
        assertTrue(payload.textContext.contains("inline limit — transcribed via fallback"))
        assertTrue(payload.textContext.contains("[Audio Transcript — long_talk_audio.m4a]"))
        assertTrue(payload.textContext.contains("Full transcript of long video."))
        assertTrue(payload.summaryLabel.contains("Transcript"))
        assertFalse(payload.summaryLabel.contains("Audio"))
    }

    @Test
    fun unsupportedVideoAudioFormatTranscribesWithoutNativeAudioAttachment() = runBlocking {
        val tmp = File.createTempFile("mama-video-3gp-", ".3gp")
        tmp.deleteOnExit()
        tmp.writeBytes(ByteArray(128))

        var transcriberCalled = false
        val storage = DocumentStorageManager(
            context = context,
            videoAudioExtractor = { _, name ->
                VideoAudioExtractionResult.Extracted(
                    ExtractedVideoAudio(
                        bytes = ByteArray(256),
                        mimeType = "audio/3gpp",
                        audioFormat = null,
                        fileName = VideoAudioExtractor.buildAudioFileName(name, "3gp"),
                    )
                )
            },
        )

        val payload = storage.prepareFileForLlm(
            file = tmp,
            fileName = "legacy.3gp",
            mimeType = "video/3gpp",
            audioTranscriber = { _, mime ->
                transcriberCalled = true
                assertEquals("audio/3gpp", mime)
                Result.success("Legacy AMR clip words.")
            },
        ).getOrThrow()

        assertTrue(transcriberCalled)
        assertTrue(payload.llmAttachments.none { it.type == LlmAttachmentType.AUDIO })
        assertTrue(payload.textContext.contains("transcribed via fallback"))
        assertTrue(payload.textContext.contains("Legacy AMR clip words."))
    }

    @Test
    fun silentAndOversizeAndUnsupportedVideosReportHonestAudioNotes() = runBlocking {
        val tmp = File.createTempFile("mama-video-edge-", ".mp4")
        tmp.deleteOnExit()
        tmp.writeBytes(ByteArray(128))

        var transcriberCalls = 0
        val transcriber: suspend (ByteArray, String) -> Result<String> = { _, _ ->
            transcriberCalls++
            Result.success("should not run")
        }

        val silentPayload = DocumentStorageManager(
            context = context,
            videoAudioExtractor = { _, _ -> VideoAudioExtractionResult.NoAudioTrack },
        ).prepareFileForLlm(tmp, "silent.mp4", "video/mp4", audioTranscriber = transcriber).getOrThrow()
        assertTrue(silentPayload.textContext.contains("no audio track"))

        val oversizePayload = DocumentStorageManager(
            context = context,
            videoAudioExtractor = { _, _ ->
                VideoAudioExtractionResult.TooLarge(DocumentStorageManager.MAX_TRANSCRIPTION_AUDIO_BYTES)
            },
        ).prepareFileForLlm(tmp, "huge.mp4", "video/mp4", audioTranscriber = transcriber).getOrThrow()
        assertTrue(oversizePayload.textContext.contains("18.00 MB extraction limit"))

        val unsupportedPayload = DocumentStorageManager(
            context = context,
            videoAudioExtractor = { _, _ -> VideoAudioExtractionResult.UnsupportedCodec("audio/ac3") },
        ).prepareFileForLlm(tmp, "surround.mkv", "video/x-matroska", audioTranscriber = transcriber).getOrThrow()
        assertTrue(unsupportedPayload.textContext.contains("audio/ac3"))

        assertEquals(0, transcriberCalls)
    }
}
