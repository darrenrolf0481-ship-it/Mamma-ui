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
internal data class PerplexityMessage(
    val role: String,
    val content: String,
)

@JsonClass(generateAdapter = true)
internal data class PerplexityRequest(
    val model: String,
    val messages: List<PerplexityMessage>,
)

@JsonClass(generateAdapter = true)
internal data class PerplexityChoiceMessage(
    val content: String? = null,
)

@JsonClass(generateAdapter = true)
internal data class PerplexityChoice(
    val message: PerplexityChoiceMessage? = null,
)

@JsonClass(generateAdapter = true)
internal data class PerplexityError(
    val message: String? = null,
)

@JsonClass(generateAdapter = true)
internal data class PerplexityResponse(
    val choices: List<PerplexityChoice>? = null,
    val citations: List<String>? = null,
    val error: PerplexityError? = null,
)

/**
 * Minimal OkHttp client for Perplexity web search (`https://api.perplexity.ai/chat/completions`).
 * Zero logging interceptors, no redirects, and strict host validation on every call.
 */
class PerplexityClient(
    private val endpointUrl: String = AppSettings.DEFAULT_PERPLEXITY_ENDPOINT,
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val moshi = Moshi.Builder().build()
    private val requestAdapter = moshi.adapter(PerplexityRequest::class.java)
    private val responseAdapter = moshi.adapter(PerplexityResponse::class.java)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun search(
        query: String,
        apiKey: String,
        model: String = AppSettings.DEFAULT_PERPLEXITY_MODEL,
    ): Result<String> = withContext(Dispatchers.IO) {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Search query cannot be empty."))
        }
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Perplexity API key is not configured."))
        }

        val validation = EndpointValidator.validatePerplexityEndpoint(endpointUrl)
        if (validation !is UrlValidationResult.Valid) {
            return@withContext Result.failure(
                IllegalArgumentException((validation as UrlValidationResult.Invalid).reason)
            )
        }

        val payload = requestAdapter.toJson(
            PerplexityRequest(
                model = model.trim().ifEmpty { AppSettings.DEFAULT_PERPLEXITY_MODEL },
                messages = listOf(PerplexityMessage(role = "user", content = trimmedQuery.take(MAX_QUERY_CHARS))),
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
                    val errorDetail = try {
                        responseAdapter.fromJson(rawBody)?.error?.message
                    } catch (_: Exception) {
                        null
                    }
                    val safeDetail = errorDetail
                        ?.let { DiagnosticRedactor.redactSecrets(it).take(140) }
                        ?: "HTTP ${response.code}"
                    return@withContext Result.failure(IOException("Perplexity error: $safeDetail"))
                }

                val parsed = try {
                    responseAdapter.fromJson(rawBody)
                } catch (_: Exception) {
                    null
                }
                val answer = parsed?.choices?.firstOrNull()?.message?.content?.trim().orEmpty()
                if (answer.isEmpty()) {
                    return@withContext Result.failure(IOException("Perplexity returned an empty response."))
                }

                val citations = parsed?.citations.orEmpty().take(MAX_CITATIONS)
                val formatted = buildString {
                    append(answer.take(MAX_RESULT_CHARS))
                    if (citations.isNotEmpty()) {
                        appendLine()
                        appendLine()
                        appendLine("Sources:")
                        citations.forEachIndexed { index, url ->
                            appendLine("[${index + 1}] $url")
                        }
                    }
                }.trim()
                Result.success(formatted)
            }
        } catch (_: IOException) {
            Result.failure(IOException("Perplexity request failed. Check network connection."))
        } catch (_: Exception) {
            Result.failure(IOException("Unexpected error during Perplexity search."))
        }
    }

    companion object {
        private const val MAX_QUERY_CHARS = 1000
        private const val MAX_RESULT_CHARS = 8000
        private const val MAX_CITATIONS = 6
    }
}
