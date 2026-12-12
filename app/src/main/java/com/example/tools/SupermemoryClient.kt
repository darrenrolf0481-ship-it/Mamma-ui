package com.example.tools

import com.example.security.AppSettings
import com.example.security.DiagnosticRedactor
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

@JsonClass(generateAdapter = true)
internal data class SupermemorySearchRequest(
    val q: String,
    val containerTags: List<String>,
    val limit: Int,
)

@JsonClass(generateAdapter = true)
internal data class SupermemoryAddRequest(
    val content: String,
    val containerTags: List<String>,
)

@JsonClass(generateAdapter = true)
internal data class SupermemoryChunk(
    val content: String? = null,
)

@JsonClass(generateAdapter = true)
internal data class SupermemorySearchHit(
    val documentId: String? = null,
    val title: String? = null,
    val content: String? = null,
    val chunks: List<SupermemoryChunk>? = null,
    val score: Double? = null,
)

@JsonClass(generateAdapter = true)
internal data class SupermemorySearchResponse(
    val results: List<SupermemorySearchHit>? = null,
    val error: String? = null,
    val message: String? = null,
)

@JsonClass(generateAdapter = true)
internal data class SupermemoryAddResponse(
    val id: String? = null,
    val status: String? = null,
    val error: String? = null,
    val message: String? = null,
)

/**
 * Minimal OkHttp client for optional Supermemory REST API (`https://api.supermemory.ai`).
 * Strictly OFF by default, zero logging interceptors, no redirects, and strict host validation.
 * Local Room memories and journals are never synced automatically.
 */
class SupermemoryClient(
    private val baseUrl: String = AppSettings.SUPERMEMORY_API_BASE_URL,
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val moshi = Moshi.Builder().build()
    private val searchRequestAdapter = moshi.adapter(SupermemorySearchRequest::class.java)
    private val searchResponseAdapter = moshi.adapter(SupermemorySearchResponse::class.java)
    private val addRequestAdapter = moshi.adapter(SupermemoryAddRequest::class.java)
    private val addResponseAdapter = moshi.adapter(SupermemoryAddResponse::class.java)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun searchMemories(
        query: String,
        apiKey: String,
        containerTag: String = AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG,
        limit: Int = DEFAULT_LIMIT,
    ): Result<String> = withContext(Dispatchers.IO) {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Supermemory query cannot be empty."))
        }
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Supermemory API key is not configured."))
        }
        val normalizedTag = resolveTag(containerTag).getOrElse { return@withContext Result.failure(it) }
        val url = "${baseUrl.trimEnd('/')}/v3/search"
        val validation = EndpointValidator.validateSupermemoryApiUrl(url)
        if (validation !is UrlValidationResult.Valid) {
            return@withContext Result.failure(
                IllegalArgumentException((validation as UrlValidationResult.Invalid).reason)
            )
        }

        val payload = searchRequestAdapter.toJson(
            SupermemorySearchRequest(
                q = trimmedQuery.take(MAX_QUERY_CHARS),
                containerTags = listOf(normalizedTag),
                limit = limit.coerceIn(1, MAX_LIMIT),
            )
        )

        val request = Request.Builder()
            .url(validation.normalizedUrl)
            .addHeader("Authorization", "Bearer $trimmedKey")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .post(payload.toRequestBody(jsonMediaType))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val parsedErr = try {
                        val parsed = searchResponseAdapter.fromJson(rawBody)
                        parsed?.error ?: parsed?.message
                    } catch (_: Exception) {
                        null
                    }
                    val safeDetail = parsedErr
                        ?.let { DiagnosticRedactor.redactSecrets(it).take(140) }
                        ?: "HTTP ${response.code}"
                    return@withContext Result.failure(IOException("Supermemory error: $safeDetail"))
                }

                val parsed = try {
                    searchResponseAdapter.fromJson(rawBody)
                } catch (_: Exception) {
                    null
                }
                val hits = parsed?.results.orEmpty()
                if (hits.isEmpty()) {
                    return@withContext Result.success("No Supermemory results found in tag '$normalizedTag'.")
                }

                val formatted = buildString {
                    hits.take(MAX_LIMIT).forEachIndexed { idx, hit ->
                        val title = hit.title?.trim().orEmpty()
                        val chunkText = hit.chunks
                            .orEmpty()
                            .mapNotNull { it.content?.trim()?.takeIf { c -> c.isNotEmpty() } }
                            .joinToString(" ")
                        val body = hit.content?.trim().orEmpty().ifEmpty { chunkText }
                        if (body.isNotEmpty() || title.isNotEmpty()) {
                            append("[${idx + 1}] ")
                            if (title.isNotEmpty()) {
                                append("$title: ")
                            }
                            appendLine(body.take(800))
                        }
                    }
                }.trim().take(MAX_RESULT_CHARS)

                Result.success(formatted.ifEmpty { "No Supermemory text matches found." })
            }
        } catch (_: IOException) {
            Result.failure(IOException("Supermemory search failed. Check network connection."))
        } catch (_: Exception) {
            Result.failure(IOException("Unexpected error during Supermemory search."))
        }
    }

    suspend fun addMemory(
        content: String,
        apiKey: String,
        containerTag: String = AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG,
    ): Result<String> = withContext(Dispatchers.IO) {
        val trimmedContent = content.trim()
        if (trimmedContent.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Supermemory content cannot be empty."))
        }
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Supermemory API key is not configured."))
        }
        val normalizedTag = resolveTag(containerTag).getOrElse { return@withContext Result.failure(it) }
        val url = "${baseUrl.trimEnd('/')}/v3/documents"
        val validation = EndpointValidator.validateSupermemoryApiUrl(url)
        if (validation !is UrlValidationResult.Valid) {
            return@withContext Result.failure(
                IllegalArgumentException((validation as UrlValidationResult.Invalid).reason)
            )
        }

        val payload = addRequestAdapter.toJson(
            SupermemoryAddRequest(
                content = trimmedContent.take(MAX_CONTENT_CHARS),
                containerTags = listOf(normalizedTag),
            )
        )

        val request = Request.Builder()
            .url(validation.normalizedUrl)
            .addHeader("Authorization", "Bearer $trimmedKey")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .post(payload.toRequestBody(jsonMediaType))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val parsedErr = try {
                        val parsed = addResponseAdapter.fromJson(rawBody)
                        parsed?.error ?: parsed?.message
                    } catch (_: Exception) {
                        null
                    }
                    val safeDetail = parsedErr
                        ?.let { DiagnosticRedactor.redactSecrets(it).take(140) }
                        ?: "HTTP ${response.code}"
                    return@withContext Result.failure(IOException("Supermemory error: $safeDetail"))
                }

                val parsed = try {
                    addResponseAdapter.fromJson(rawBody)
                } catch (_: Exception) {
                    null
                }
                val docId = parsed?.id?.trim().orEmpty()
                val summary = if (docId.isNotEmpty()) {
                    "Saved to Supermemory tag '$normalizedTag' (id: $docId)."
                } else {
                    "Saved to Supermemory tag '$normalizedTag'."
                }
                Result.success(summary)
            }
        } catch (_: IOException) {
            Result.failure(IOException("Supermemory save failed. Check network connection."))
        } catch (_: Exception) {
            Result.failure(IOException("Unexpected error during Supermemory save."))
        }
    }

    private fun resolveTag(rawTag: String): Result<String> {
        val effective = rawTag.trim().ifEmpty { AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG }
        return when (val check = EndpointValidator.validateSupermemoryTag(effective)) {
            is UrlValidationResult.Valid -> Result.success(check.normalizedUrl)
            is UrlValidationResult.Invalid -> Result.failure(IllegalArgumentException(check.reason))
        }
    }

    companion object {
        private const val DEFAULT_LIMIT = 5
        private const val MAX_LIMIT = 10
        private const val MAX_QUERY_CHARS = 1000
        private const val MAX_CONTENT_CHARS = 8000
        private const val MAX_RESULT_CHARS = 8000
    }
}
