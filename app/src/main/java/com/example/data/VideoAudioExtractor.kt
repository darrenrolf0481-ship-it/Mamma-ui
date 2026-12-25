package com.example.data

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.Locale

data class ExtractedVideoAudio(
    val bytes: ByteArray,
    val mimeType: String,
    val audioFormat: String?,
    val fileName: String,
)

sealed interface VideoAudioExtractionResult {
    data class Extracted(val audio: ExtractedVideoAudio) : VideoAudioExtractionResult
    data object NoAudioTrack : VideoAudioExtractionResult
    data class TooLarge(val limitBytes: Int) : VideoAudioExtractionResult
    data class UnsupportedCodec(val mimeType: String) : VideoAudioExtractionResult
    data class Failed(val reason: String) : VideoAudioExtractionResult
}

data class AudioMuxTarget(
    val outputFormat: Int,
    val extension: String,
    val mimeType: String,
    val openRouterFormat: String?,
)

/**
 * Extracts the primary audio track from a local video container using Android's native
 * [MediaExtractor] and [MediaMuxer] APIs (zero extra dependencies, zero permissions).
 *
 * Enforces a hard output size cap ([maxOutputBytes]) and guarantees cleanup of native
 * extractor/muxer handles and temporary files on every exit path.
 */
object VideoAudioExtractor {

    private const val DEFAULT_BUFFER_BYTES = 256 * 1024
    private const val MIN_BUFFER_BYTES = 64 * 1024
    private const val MAX_BUFFER_BYTES = 4 * 1024 * 1024

    fun selectMuxTarget(trackMime: String): AudioMuxTarget? {
        return when (trackMime.trim().lowercase(Locale.US)) {
            "audio/mp4a-latm", "audio/aac", "audio/mp4" -> AudioMuxTarget(
                outputFormat = MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
                extension = "m4a",
                mimeType = "audio/mp4",
                openRouterFormat = "m4a",
            )
            "audio/opus", "audio/vorbis" -> AudioMuxTarget(
                outputFormat = MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM,
                extension = "webm",
                mimeType = "audio/webm",
                openRouterFormat = "webm",
            )
            "audio/3gpp", "audio/amr-wb", "audio/amr-nb" -> AudioMuxTarget(
                outputFormat = MediaMuxer.OutputFormat.MUXER_OUTPUT_3GPP,
                extension = "3gp",
                mimeType = "audio/3gpp",
                openRouterFormat = null,
            )
            else -> null
        }
    }

    fun isRawMp3Track(trackMime: String): Boolean =
        trackMime.trim().lowercase(Locale.US) == "audio/mpeg"

    fun buildAudioFileName(videoFileName: String, extension: String): String {
        val cleanExt = extension.trim().trimStart('.').lowercase(Locale.US).ifEmpty { "m4a" }
        val base = videoFileName.substringBeforeLast('.').trim().ifEmpty { "video" }
        return "${base}_audio.$cleanExt"
    }

    fun normalizeSampleFlags(extractorFlags: Int): Int {
        var flags = 0
        if ((extractorFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
        }
        return flags
    }

    fun enforceMonotonicPtsUs(sampleTimeUs: Long, lastPtsUs: Long?): Long {
        val safePts = sampleTimeUs.coerceAtLeast(0L)
        return if (lastPtsUs == null || safePts > lastPtsUs) {
            safePts
        } else {
            lastPtsUs + 1L
        }
    }

    fun extract(
        cacheDir: File,
        videoFile: File,
        videoFileName: String,
        maxOutputBytes: Int = DocumentStorageManager.MAX_TRANSCRIPTION_AUDIO_BYTES,
    ): VideoAudioExtractionResult {
        if (!videoFile.exists() || videoFile.length() <= 0L) {
            return VideoAudioExtractionResult.Failed("video file is empty or missing")
        }

        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var tempOutput: File? = null

        return try {
            extractor.setDataSource(videoFile.absolutePath)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            var trackMime = ""

            for (idx in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(idx)
                val mime = fmt.getString(MediaFormat.KEY_MIME)?.trim()?.lowercase(Locale.US).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = idx
                    audioFormat = fmt
                    trackMime = mime
                    break
                }
            }

            if (audioTrackIndex < 0 || audioFormat == null) {
                return VideoAudioExtractionResult.NoAudioTrack
            }

            extractor.selectTrack(audioTrackIndex)
            val bufferSize = readInitialBufferSize(audioFormat)
            var buffer = ByteBuffer.allocate(bufferSize)

            if (isRawMp3Track(trackMime)) {
                val outFile = File.createTempFile("mama_vid_audio_", ".mp3", cacheDir)
                tempOutput = outFile
                val extractedCount = writeRawFramesBounded(
                    extractor = extractor,
                    outputFile = outFile,
                    initialBuffer = buffer,
                    maxOutputBytes = maxOutputBytes,
                )
                return when {
                    extractedCount < 0 -> VideoAudioExtractionResult.TooLarge(maxOutputBytes)
                    extractedCount == 0 || outFile.length() <= 0L -> VideoAudioExtractionResult.NoAudioTrack
                    else -> VideoAudioExtractionResult.Extracted(
                        ExtractedVideoAudio(
                            bytes = outFile.readBytes(),
                            mimeType = "audio/mpeg",
                            audioFormat = "mp3",
                            fileName = buildAudioFileName(videoFileName, "mp3"),
                        )
                    )
                }
            }

            val muxTarget = selectMuxTarget(trackMime)
                ?: return VideoAudioExtractionResult.UnsupportedCodec(trackMime)

            val outFile = File.createTempFile("mama_vid_audio_", ".${muxTarget.extension}", cacheDir)
            tempOutput = outFile
            muxer = MediaMuxer(outFile.absolutePath, muxTarget.outputFormat)
            val muxTrackIndex = muxer.addTrack(audioFormat)
            muxer.start()
            muxerStarted = true

            val bufferInfo = MediaCodec.BufferInfo()
            var lastPtsUs: Long? = null
            var totalBytes = 0L
            var sampleCount = 0

            while (true) {
                val currentSampleSize = runCatching { extractor.sampleSize }.getOrDefault(-1L)
                if (currentSampleSize > buffer.capacity() && currentSampleSize <= MAX_BUFFER_BYTES) {
                    buffer = ByteBuffer.allocate(currentSampleSize.toInt())
                }
                buffer.clear()
                val readSize = extractor.readSampleData(buffer, 0)
                if (readSize < 0) break
                totalBytes += readSize
                if (totalBytes > maxOutputBytes.toLong()) {
                    return VideoAudioExtractionResult.TooLarge(maxOutputBytes)
                }
                if (readSize > 0) {
                    val ptsUs = enforceMonotonicPtsUs(extractor.sampleTime, lastPtsUs)
                    lastPtsUs = ptsUs
                    bufferInfo.offset = 0
                    bufferInfo.size = readSize
                    bufferInfo.presentationTimeUs = ptsUs
                    bufferInfo.flags = normalizeSampleFlags(extractor.sampleFlags)
                    muxer.writeSampleData(muxTrackIndex, buffer, bufferInfo)
                    sampleCount++
                }
                if (!extractor.advance()) break
            }

            if (sampleCount == 0) {
                return VideoAudioExtractionResult.NoAudioTrack
            }

            runCatching { muxer.stop() }
            muxerStarted = false
            runCatching { muxer.release() }
            muxer = null

            val finalLength = outFile.length()
            if (finalLength <= 0L) {
                return VideoAudioExtractionResult.Failed("extracted audio file was empty")
            }
            if (finalLength > maxOutputBytes.toLong()) {
                return VideoAudioExtractionResult.TooLarge(maxOutputBytes)
            }

            VideoAudioExtractionResult.Extracted(
                ExtractedVideoAudio(
                    bytes = outFile.readBytes(),
                    mimeType = muxTarget.mimeType,
                    audioFormat = muxTarget.openRouterFormat,
                    fileName = buildAudioFileName(videoFileName, muxTarget.extension),
                )
            )
        } catch (e: Exception) {
            VideoAudioExtractionResult.Failed(e.javaClass.simpleName)
        } finally {
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
            runCatching { tempOutput?.delete() }
        }
    }

    private fun readInitialBufferSize(format: MediaFormat): Int {
        val declared = runCatching {
            if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else {
                DEFAULT_BUFFER_BYTES
            }
        }.getOrDefault(DEFAULT_BUFFER_BYTES)
        return declared.coerceIn(MIN_BUFFER_BYTES, MAX_BUFFER_BYTES)
    }

    private fun writeRawFramesBounded(
        extractor: MediaExtractor,
        outputFile: File,
        initialBuffer: ByteBuffer,
        maxOutputBytes: Int,
    ): Int {
        var buffer = initialBuffer
        val scratch = ByteArray(MAX_BUFFER_BYTES.coerceAtMost(256 * 1024))
        var totalBytes = 0L
        var sampleCount = 0
        FileOutputStream(outputFile).use { out ->
            while (true) {
                val currentSampleSize = runCatching { extractor.sampleSize }.getOrDefault(-1L)
                if (currentSampleSize > buffer.capacity() && currentSampleSize <= MAX_BUFFER_BYTES) {
                    buffer = ByteBuffer.allocate(currentSampleSize.toInt())
                }
                buffer.clear()
                val readSize = extractor.readSampleData(buffer, 0)
                if (readSize < 0) break
                totalBytes += readSize
                if (totalBytes > maxOutputBytes.toLong()) {
                    return -1
                }
                if (readSize > 0) {
                    buffer.position(0)
                    buffer.limit(readSize)
                    var remaining = readSize
                    while (remaining > 0) {
                        val chunk = minOf(remaining, scratch.size)
                        buffer.get(scratch, 0, chunk)
                        out.write(scratch, 0, chunk)
                        remaining -= chunk
                    }
                    sampleCount++
                }
                if (!extractor.advance()) break
            }
            out.flush()
        }
        return sampleCount
    }
}
