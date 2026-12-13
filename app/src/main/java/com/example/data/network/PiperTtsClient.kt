package com.example.data.network

import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

data class PiperVoiceOption(
    val voiceKey: String,
    val name: String,
    val language: String = "",
    val quality: String = "",
) {
    val label: String
        get() = buildString {
            append(name.ifBlank { voiceKey })
            if (language.isNotBlank()) append(" ($language)")
            if (quality.isNotBlank()) append(" · $quality")
        }
}

data class PiperHealthStatus(
    val status: String,
    val engine: String,
    val activeVoice: String,
    val installedVoices: Int,
)

/**
 * Local-first HTTP client for Piper TTS servers (both the on-device Piper TTS Studio app
 * on http://127.0.0.1:5000 and the FastAPI wrapper on http://127.0.0.1:8000 or https://...).
 *
 * Security invariants:
 * - Enforces EndpointValidator (strictly https:// or http://127.0.0.1 loopback).
 * - Disables HTTP and SSL redirects and avoids any logging interceptors.
 * - Caps WAV response body strictly at 15 MiB and validates RIFF/WAVE header.
 */
class PiperTtsClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    )
    private val listOfMapsAdapter = moshi.adapter<List<Map<String, Any?>>>(
        Types.newParameterizedType(
            List::class.java,
            Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
        )
    )

    suspend fun checkHealth(rawBaseUrl: String): Result<PiperHealthStatus> = withContext(Dispatchers.IO) {
        val baseUrl = validateAndNormalizeBaseUrl(rawBaseUrl)
            .getOrElse { return@withContext Result.failure(it) }

        runCatching {
            val request = Request.Builder()
                .url("$baseUrl/health")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                val body = readBoundedBytes(response, MAX_JSON_BYTES).toString(Charsets.UTF_8)
                if (!response.isSuccessful) {
                    throw IOException("Piper /health returned HTTP ${response.code}")
                }
                val map = mapAdapter.fromJson(body).orEmpty()
                val active = (map["active_voice"] as? String)
                    ?: (map["default_voice"] as? String)
                    ?: ""
                val count = (map["installed_voices"] as? Number)?.toInt() ?: 0
                PiperHealthStatus(
                    status = (map["status"] as? String).orEmpty().ifBlank { "ok" },
                    engine = (map["engine"] as? String).orEmpty().ifBlank { "piper" },
                    activeVoice = active,
                    installedVoices = count,
                )
            }
        }
    }

    suspend fun listVoices(rawBaseUrl: String): Result<List<PiperVoiceOption>> = withContext(Dispatchers.IO) {
        val baseUrl = validateAndNormalizeBaseUrl(rawBaseUrl)
            .getOrElse { return@withContext Result.failure(it) }

        runCatching {
            val request = Request.Builder()
                .url("$baseUrl/api/voices")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                val body = readBoundedBytes(response, MAX_JSON_BYTES).toString(Charsets.UTF_8)
                if (!response.isSuccessful) {
                    throw IOException("Piper /api/voices returned HTTP ${response.code}")
                }
                val list = listOfMapsAdapter.fromJson(body).orEmpty()
                list.mapNotNull { obj ->
                    val key = (obj["voice_key"] as? String)?.trim().orEmpty()
                    if (key.isEmpty()) return@mapNotNull null
                    PiperVoiceOption(
                        voiceKey = key,
                        name = (obj["name"] as? String).orEmpty().ifBlank { key },
                        language = (obj["language"] as? String).orEmpty(),
                        quality = (obj["quality"] as? String).orEmpty(),
                    )
                }
            }
        }
    }

    suspend fun synthesizeWav(
        rawBaseUrl: String,
        text: String,
        voiceKey: String? = null,
        lengthScale: Float = 1.0f,
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        val baseUrl = validateAndNormalizeBaseUrl(rawBaseUrl)
            .getOrElse { return@withContext Result.failure(it) }

        val trimmedText = text.trim()
        if (trimmedText.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("TTS text cannot be empty."))
        }

        runCatching {
            val payloadMap = linkedMapOf<String, Any?>(
                "text" to trimmedText,
                "length_scale" to lengthScale.coerceIn(0.5f, 2.0f).toDouble(),
            )
            val cleanVoice = voiceKey?.trim().orEmpty()
            if (cleanVoice.isNotEmpty()) {
                payloadMap["voice"] = cleanVoice
            }
            val payload = mapAdapter.toJson(payloadMap)

            val request = Request.Builder()
                .url("$baseUrl/api/tts")
                .post(payload.toRequestBody(jsonMediaType))
                .header("Accept", "audio/wav")
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bytes = readBoundedBytes(response, MAX_WAV_BYTES)
                if (!response.isSuccessful) {
                    val detail = bytes.toString(Charsets.UTF_8).take(180)
                    throw IOException("Piper /api/tts returned HTTP ${response.code}: $detail")
                }
                if (!isValidWavHeader(bytes)) {
                    throw IOException("Piper server did not return valid WAV audio (${bytes.size} bytes).")
                }
                bytes
            }
        }
    }

    private fun readBoundedBytes(response: okhttp3.Response, maxBytes: Int): ByteArray {
        val body = response.body ?: return ByteArray(0)
        val declaredLen = body.contentLength()
        if (declaredLen > maxBytes) {
            throw IOException("Piper response exceeds ${maxBytes / (1024 * 1024)} MiB safety limit.")
        }
        body.byteStream().use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n == -1) break
                total += n
                if (total > maxBytes) {
                    throw IOException("Piper response exceeded ${maxBytes / (1024 * 1024)} MiB safety limit.")
                }
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    companion object {
        const val MAX_WAV_BYTES = 15 * 1024 * 1024
        const val MAX_JSON_BYTES = 2 * 1024 * 1024

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        fun normalizeBaseUrl(raw: String): String {
            var cleaned = raw.trim().trimEnd('/')
            for (suffix in listOf("/api/tts", "/synthesize", "/api/voices", "/health")) {
                if (cleaned.endsWith(suffix, ignoreCase = true)) {
                    cleaned = cleaned.dropLast(suffix.length).trimEnd('/')
                    break
                }
            }
            return cleaned
        }

        fun validateAndNormalizeBaseUrl(raw: String): Result<String> {
            val normalized = normalizeBaseUrl(raw)
            return when (val v = EndpointValidator.validateLlmEndpoint(normalized)) {
                is UrlValidationResult.Valid -> Result.success(v.normalizedUrl.trimEnd('/'))
                is UrlValidationResult.Invalid -> Result.failure(IllegalArgumentException(v.reason))
            }
        }

        fun isValidWavHeader(bytes: ByteArray): Boolean {
            if (bytes.size < 44) return false
            return bytes[0] == 'R'.code.toByte() &&
                bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() &&
                bytes[3] == 'F'.code.toByte() &&
                bytes[8] == 'W'.code.toByte() &&
                bytes[9] == 'A'.code.toByte() &&
                bytes[10] == 'V'.code.toByte() &&
                bytes[11] == 'E'.code.toByte()
        }
    }
}
