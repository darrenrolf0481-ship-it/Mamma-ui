package com.example.tools

import com.example.security.AppSettings
import com.example.security.DiagnosticRedactor
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Minimal OkHttp client for Perplexity Agent API (`https://api.perplexity.ai/v1/responses`).
 * Zero logging interceptors, no redirects, and strict host validation on every call.
 *
 * Automatically maps legacy Sonar model names (`sonar`, `sonar-pro`, `sonar-reasoning`,
 * `sonar-reasoning-pro`, `sonar-deep-research`) to Agent API effort levels (`fast`, `low`,
 * `medium`, `high`) so existing saved Settings work immediately without user migration.
 */
class PerplexityClient(
    private val endpointUrl: String = AppSettings.DEFAULT_PERPLEXITY_ENDPOINT,
    private val client: OkHttpClient = defaultHttpClient(),
) {
    private val moshi = Moshi.Builder().build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    )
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

        val payloadMap = buildRequestPayload(query = trimmedQuery, modelOrEffort = model)
        val payload = mapAdapter.toJson(payloadMap)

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
                    val errorDetail = extractErrorMessage(rawBody)
                    val safeDetail = errorDetail
                        ?.let { DiagnosticRedactor.redactSecrets(it).take(180) }
                        ?: "HTTP ${response.code}"
                    return@withContext Result.failure(IOException("Perplexity error: $safeDetail"))
                }

                val formatted = parseSuccessResponse(rawBody)
                    ?: return@withContext Result.failure(IOException("Perplexity returned an empty response."))
                Result.success(formatted)
            }
        } catch (_: IOException) {
            Result.failure(IOException("Perplexity request failed. Check network connection."))
        } catch (_: Exception) {
            Result.failure(IOException("Unexpected error during Perplexity search."))
        }
    }

    internal fun buildRequestPayload(query: String, modelOrEffort: String): Map<String, Any?> {
        val cleaned = modelOrEffort.trim()
        val effort = resolveEffortLevel(cleaned)
        return buildMap {
            if (effort != null) {
                put("effort", effort)
            } else {
                // Explicit provider/model identifier (e.g. "openai/gpt-5", "anthropic/claude-...")
                put("model", cleaned)
            }
            put("input", query.take(MAX_QUERY_CHARS))
            put(
                "tools",
                listOf(
                    mapOf("type" to "web_search"),
                    mapOf("type" to "fetch_url"),
                ),
            )
        }
    }

    internal fun extractErrorMessage(rawBody: String): String? {
        if (rawBody.isBlank()) return null
        val parsed = try {
            mapAdapter.fromJson(rawBody)
        } catch (_: Exception) {
            null
        } ?: return null

        val errObj = parsed["error"]
        val fromError = when (errObj) {
            is Map<*, *> -> errObj["message"]?.toString()?.trim()
            is String -> errObj.trim()
            else -> null
        }
        if (!fromError.isNullOrEmpty()) return fromError

        val detail = parsed["detail"]?.toString()?.trim()
        if (!detail.isNullOrEmpty()) return detail

        val message = parsed["message"]?.toString()?.trim()
        if (!message.isNullOrEmpty()) return message

        return null
    }

    internal fun parseSuccessResponse(rawBody: String): String? {
        if (rawBody.isBlank()) return null
        val parsed = try {
            mapAdapter.fromJson(rawBody)
        } catch (_: Exception) {
            null
        } ?: return null

        val textChunks = mutableListOf<String>()
        val citationUrls = LinkedHashSet<String>()

        // 1. Top-level output_text (OpenAI Responses / Perplexity Agent API convenience field)
        val topOutputText = (parsed["output_text"] as? String)?.trim().orEmpty()
        if (topOutputText.isNotEmpty()) {
            textChunks += topOutputText
        }

        // 2. Structured `output` array (messages + search_results + annotations)
        val outputItems = parsed["output"] as? List<*>
        outputItems?.forEach { itemAny ->
            val item = itemAny as? Map<*, *> ?: return@forEach
            val type = item["type"]?.toString()?.lowercase().orEmpty()

            // Message content blocks
            val contentList = item["content"] as? List<*>
            contentList?.forEach { partAny ->
                val part = partAny as? Map<*, *> ?: return@forEach
                if (topOutputText.isEmpty()) {
                    val partText = (part["text"] as? String)?.trim().orEmpty()
                    if (partText.isNotEmpty()) {
                        textChunks += partText
                    }
                }
                val annotations = part["annotations"] as? List<*>
                annotations?.forEach { annAny ->
                    val ann = annAny as? Map<*, *> ?: return@forEach
                    val directUrl = (ann["url"] as? String)?.trim().orEmpty()
                    if (directUrl.isNotEmpty()) citationUrls += directUrl
                    val nestedUrl = ((ann["url_citation"] as? Map<*, *>)?.get("url") as? String)?.trim().orEmpty()
                    if (nestedUrl.isNotEmpty()) citationUrls += nestedUrl
                }
            }

            // Search / fetch result items
            if (type == "search_results" || item["results"] is List<*>) {
                val results = item["results"] as? List<*>
                results?.forEach { resAny ->
                    val res = resAny as? Map<*, *> ?: return@forEach
                    val url = (res["url"] as? String)?.trim().orEmpty()
                    if (url.isNotEmpty()) citationUrls += url
                }
            }
            val directItemUrl = (item["url"] as? String)?.trim().orEmpty()
            if (directItemUrl.isNotEmpty()) citationUrls += directItemUrl
        }

        // 3. Top-level `search_results` or legacy `citations`
        (parsed["search_results"] as? List<*>)?.forEach { resAny ->
            val url = ((resAny as? Map<*, *>)?.get("url") as? String)?.trim().orEmpty()
            if (url.isNotEmpty()) citationUrls += url
        }
        (parsed["citations"] as? List<*>)?.forEach { citAny ->
            val url = (citAny as? String)?.trim().orEmpty()
            if (url.isNotEmpty()) citationUrls += url
        }

        // 4. Legacy fallback (`choices[0].message.content`)
        if (textChunks.isEmpty()) {
            val choices = parsed["choices"] as? List<*>
            val firstChoice = choices?.firstOrNull() as? Map<*, *>
            val msg = firstChoice?.get("message") as? Map<*, *>
            val legacyContent = (msg?.get("content") as? String)?.trim().orEmpty()
            if (legacyContent.isNotEmpty()) {
                textChunks += legacyContent
            }
        }

        val answer = textChunks.joinToString("\n\n").trim()
        if (answer.isEmpty()) return null

        val citations = citationUrls.take(MAX_CITATIONS)
        return buildString {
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
    }

    companion object {
        private const val MAX_QUERY_CHARS = 1500
        private const val MAX_RESULT_CHARS = 8000
        private const val MAX_CITATIONS = 6

        private val VALID_EFFORT_LEVELS = setOf("fast", "low", "medium", "high", "xhigh", "ultra")

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        /**
         * Maps blank, effort-tier, or legacy Sonar model identifiers to an Agent API effort level.
         * Returns `null` when the caller supplied an explicit `provider/model` string.
         */
        fun resolveEffortLevel(rawModelOrEffort: String): String? {
            val normalized = rawModelOrEffort.trim().lowercase()
            if (normalized.isEmpty()) return "fast"
            if (normalized in VALID_EFFORT_LEVELS) return normalized
            return when (normalized) {
                "sonar", "perplexity/sonar", "fast-search" -> "fast"
                "sonar-pro", "perplexity/sonar-pro", "sonar-reasoning", "pro-search" -> "low"
                "sonar-reasoning-pro", "advanced-deep-search" -> "medium"
                "sonar-deep-research", "deep-research" -> "high"
                else -> if (normalized.contains("/")) null else "fast"
            }
        }
    }
}
