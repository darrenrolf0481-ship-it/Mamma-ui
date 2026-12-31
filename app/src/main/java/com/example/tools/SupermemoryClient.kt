package com.example.tools

import com.example.data.network.MAX_API_RESPONSE_BYTES
import com.example.data.network.readStringBounded
import com.example.security.AppSettings
import com.example.security.DiagnosticRedactor
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

@JsonClass(generateAdapter = true)
internal data class SupermemorySearchRequest(
    val query: String,
    val searchMode: String = "chunks",
    val limit: Int = 5,
    val threshold: Double = 0.0,
    val rewriteQuery: Boolean = false,
)

@JsonClass(generateAdapter = true)
internal data class SupermemoryDeleteRequest(
    val ids: List<String>,
)

data class SupermemoryHit(
    val content: String,
    val score: Double? = null,
)

/**
 * Minimal OkHttp client for optional Supermemory v5 REST API
 * (`https://api.supermemory.ai/ns/{namespace}/search` and `/ns/{namespace}/document`).
 *
 * Pre-configured for Mama's isolated `darren-sage` container (`searchMode = "chunks"`,
 * `threshold = 0.0`, `rewriteQuery = false`).
 *
 * Strictly OFF by default, zero logging interceptors, no redirects, and strict host validation.
 * Local Room memories and journals are never synced automatically.
 */
class SupermemoryClient(
    private val baseUrl: String = AppSettings.SUPERMEMORY_API_BASE_URL,
    private val clientOverride: OkHttpClient? = null,
) {
    private val client = clientOverride ?: OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    // Shorter timeout client for fail-soft chat-turn recall so offline/errors never hang chat.
    private val contextRecallClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .writeTimeout(4, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val moshi = Moshi.Builder().build()
    private val searchRequestAdapter = moshi.adapter(SupermemorySearchRequest::class.java)
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    )
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun searchMemories(
        query: String,
        apiKey: String,
        containerTag: String = AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG,
        limit: Int = DEFAULT_LIMIT,
    ): Result<String> = searchHits(
        query = query,
        apiKey = apiKey,
        containerTag = containerTag,
        limit = limit,
        httpClient = client,
    ).map { hits ->
        if (hits.isEmpty()) {
            "No matching memories found."
        } else {
            hits.take(MAX_LIMIT).mapIndexed { idx, hit ->
                val scorePart = hit.score?.let { " (${String.format(Locale.US, "%.2f", it)})" } ?: ""
                "[${idx + 1}]$scorePart ${hit.content.take(800)}"
            }.joinToString("\n").take(MAX_RESULT_CHARS)
        }
    }

    suspend fun searchForContext(
        query: String,
        apiKey: String,
        containerTag: String = AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG,
        limit: Int = DEFAULT_LIMIT,
    ): Result<List<SupermemoryHit>> = searchHits(
        query = query,
        apiKey = apiKey,
        containerTag = containerTag,
        limit = limit,
        httpClient = contextRecallClient,
    )

    private suspend fun searchHits(
        query: String,
        apiKey: String,
        containerTag: String,
        limit: Int,
        httpClient: OkHttpClient,
    ): Result<List<SupermemoryHit>> = withContext(Dispatchers.IO) {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Supermemory query cannot be empty."))
        }
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Supermemory API key is not configured."))
        }
        val normalizedTag = resolveTag(containerTag).getOrElse { return@withContext Result.failure(it) }
        val url = buildSearchUrl(baseUrl = baseUrl, namespace = normalizedTag)
        val validation = EndpointValidator.validateSupermemoryApiUrl(url)
        if (validation !is UrlValidationResult.Valid) {
            return@withContext Result.failure(
                IllegalArgumentException((validation as UrlValidationResult.Invalid).reason)
            )
        }

        val payload = searchRequestAdapter.toJson(
            SupermemorySearchRequest(
                query = trimmedQuery.take(MAX_QUERY_CHARS),
                searchMode = "chunks",
                limit = limit.coerceIn(1, MAX_LIMIT),
                threshold = 0.0,
                rewriteQuery = false,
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
            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.readStringBounded(MAX_API_RESPONSE_BYTES, "Supermemory").orEmpty()
                if (!response.isSuccessful) {
                    val safeDetail = extractErrorDetail(rawBody)
                        ?.let { DiagnosticRedactor.redactSecrets(it).take(140) }
                        ?: "HTTP ${response.code}"
                    return@withContext Result.failure(IOException("Supermemory error: $safeDetail"))
                }
                val root = sharedMapAdapter.fromJson(rawBody)
                val rows = ((root?.get("data") as? Map<*, *>) ?: root)?.get("results") as? List<*>
                val hits = parseSearchResults(rawBody)
                if (rows == null || (rows.isNotEmpty() && hits.isEmpty())) {
                    return@withContext Result.failure(IllegalStateException("Unexpected Supermemory search response."))
                }
                Result.success(hits)
            }
        } catch (_: IOException) {
            Result.failure(IOException("Supermemory search failed. Check network connection."))
        } catch (_: Exception) {
            Result.failure(IOException("Unexpected error during Supermemory search."))
        }
    }

    private val deleteRequestAdapter = moshi.adapter(SupermemoryDeleteRequest::class.java)

    suspend fun addMemory(
        content: String,
        apiKey: String,
        containerTag: String = AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG,
    ): Result<String> = withContext(Dispatchers.IO) {
        postDocument(content, apiKey, containerTag, documentId = null).fold(
            onSuccess = { docId ->
                val summary = if (!docId.isNullOrBlank()) {
                    "Saved to your long-term memories (id: $docId)."
                } else {
                    "Saved to your long-term memories."
                }
                Result.success(summary)
            },
            onFailure = { Result.failure(it) },
        )
    }

    /**
     * Adds a document under a caller-defined ID. Reusing an existing ID appends/diffs
     * content into that document (Supermemory v5 semantics), which gives us update
     * propagation. Returns the cloud document ID on success.
     */
    suspend fun addDocumentWithId(
        content: String,
        apiKey: String,
        containerTag: String,
        documentId: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        postDocument(content, apiKey, containerTag, documentId = documentId).map { docId ->
            docId?.takeIf { it.isNotBlank() } ?: documentId
        }
    }

    /**
     * Structured outcome for Supermemory batch delete, distinguishing confirmed deletions
     * from per-ID partial failures so callers never record partial failures as full success.
     */
    data class SupermemoryDeleteOutcome(
        val requestedIds: List<String>,
        val confirmedIds: Set<String>,
        val failedIds: Map<String, String>,
        val summary: String,
    ) {
        val hasFailures: Boolean get() = failedIds.isNotEmpty()
    }

    /**
     * Permanently deletes documents by Supermemory or caller-defined ID
     * (`DELETE /ns/{namespace}/document`, body `{"ids":[...]}`). Partial per-ID failures
     * inside HTTP 200 are surfaced as [Result.failure] so callers never treat them as success.
     */
    suspend fun deleteDocuments(
        documentIds: List<String>,
        apiKey: String,
        containerTag: String = AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG,
    ): Result<String> = deleteDocumentsDetailed(documentIds, apiKey, containerTag).fold(
        onSuccess = { outcome ->
            if (outcome.hasFailures) {
                Result.failure(IOException(outcome.summary))
            } else {
                Result.success(outcome.summary)
            }
        },
        onFailure = { Result.failure(it) },
    )

    suspend fun deleteDocumentsDetailed(
        documentIds: List<String>,
        apiKey: String,
        containerTag: String = AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG,
    ): Result<SupermemoryDeleteOutcome> = withContext(Dispatchers.IO) {
        val ids = documentIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (ids.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Supermemory delete requires at least one ID."))
        }
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Supermemory API key is not configured."))
        }
        val normalizedTag = resolveTag(containerTag).getOrElse { return@withContext Result.failure(it) }
        val url = buildDocumentUrl(baseUrl = baseUrl, namespace = normalizedTag)
        val validation = EndpointValidator.validateSupermemoryApiUrl(url)
        if (validation !is UrlValidationResult.Valid) {
            return@withContext Result.failure(
                IllegalArgumentException((validation as UrlValidationResult.Invalid).reason)
            )
        }

        val payload = deleteRequestAdapter.toJson(SupermemoryDeleteRequest(ids = ids.take(MAX_DELETE_IDS)))
        val request = Request.Builder()
            .url(validation.normalizedUrl)
            .addHeader("Authorization", "Bearer $trimmedKey")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .delete(payload.toRequestBody(jsonMediaType))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.readStringBounded(MAX_API_RESPONSE_BYTES, "Supermemory").orEmpty()
                if (!response.isSuccessful) {
                    val safeDetail = extractErrorDetail(rawBody)
                        ?.let { DiagnosticRedactor.redactSecrets(it).take(140) }
                        ?: "HTTP ${response.code}"
                    return@withContext Result.failure(IOException("Supermemory error: $safeDetail"))
                }
                Result.success(parseDeleteOutcome(rawBody, ids))
            }
        } catch (_: IOException) {
            Result.failure(IOException("Supermemory delete failed. Check network connection."))
        } catch (_: Exception) {
            Result.failure(IOException("Unexpected error during Supermemory delete."))
        }
    }

    /**
     * Shared POST /document implementation. Returns the extracted document ID
     * (or null when the response omits one). The optional caller-defined
     * [documentId] is included in the payload only when non-blank.
     */
    private suspend fun postDocument(
        content: String,
        apiKey: String,
        containerTag: String,
        documentId: String?,
    ): Result<String?> = withContext(Dispatchers.IO) {
        val trimmedContent = content.trim()
        if (trimmedContent.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Supermemory content cannot be empty."))
        }
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Supermemory API key is not configured."))
        }
        val normalizedTag = resolveTag(containerTag).getOrElse { return@withContext Result.failure(it) }
        val url = buildDocumentUrl(baseUrl = baseUrl, namespace = normalizedTag)
        val validation = EndpointValidator.validateSupermemoryApiUrl(url)
        if (validation !is UrlValidationResult.Valid) {
            return@withContext Result.failure(
                IllegalArgumentException((validation as UrlValidationResult.Invalid).reason)
            )
        }

        val payloadMap = mutableMapOf<String, Any?>(
            "content" to trimmedContent.take(MAX_CONTENT_CHARS),
            "metadata" to mapOf("source" to "mama-apk"),
        )
        documentId?.trim()?.takeIf { it.isNotEmpty() }?.let { payloadMap["id"] = it.take(MAX_DOCUMENT_ID_CHARS) }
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
                val rawBody = response.body?.readStringBounded(MAX_API_RESPONSE_BYTES, "Supermemory").orEmpty()
                if (!response.isSuccessful) {
                    val safeDetail = extractErrorDetail(rawBody)
                        ?.let { DiagnosticRedactor.redactSecrets(it).take(140) }
                        ?: "HTTP ${response.code}"
                    return@withContext Result.failure(IOException("Supermemory error: $safeDetail"))
                }
                Result.success(extractDocumentId(rawBody))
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

    private fun extractErrorDetail(rawBody: String): String? {
        if (rawBody.isBlank()) return null
        return try {
            val root = mapAdapter.fromJson(rawBody) ?: return null
            (root["message"] as? String)
                ?: (root["error"] as? String)
                ?: ((root["error"] as? Map<*, *>)?.get("message") as? String)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseDeleteOutcome(rawBody: String, requestedIds: List<String>): SupermemoryDeleteOutcome {
        if (rawBody.isBlank()) {
            return SupermemoryDeleteOutcome(
                requestedIds = requestedIds,
                confirmedIds = requestedIds.toSet(),
                failedIds = emptyMap(),
                summary = "Cloud delete acknowledged (${requestedIds.size} requested).",
            )
        }
        return try {
            val root = mapAdapter.fromJson(rawBody)
                ?: return SupermemoryDeleteOutcome(
                    requestedIds = requestedIds,
                    confirmedIds = requestedIds.toSet(),
                    failedIds = emptyMap(),
                    summary = "Cloud delete acknowledged (${requestedIds.size} requested).",
                )
            val count = (root["count"] as? Number)?.toInt()
            val rawErrors = root["errors"] as? List<*> ?: emptyList<Any?>()
            val failed = linkedMapOf<String, String>()
            rawErrors.forEachIndexed { idx, err ->
                when (err) {
                    is Map<*, *> -> {
                        val errId = (err["id"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                            ?: requestedIds.getOrNull(idx)
                            ?: "unknown_$idx"
                        val reason = ((err["error"] as? String) ?: (err["message"] as? String) ?: "delete_failed")
                            .let { DiagnosticRedactor.redactSecrets(it).take(120) }
                        failed[errId] = reason
                    }
                    else -> {
                        val errId = requestedIds.getOrNull(idx) ?: "unknown_$idx"
                        failed[errId] = DiagnosticRedactor.redactSecrets(err?.toString().orEmpty()).ifBlank { "delete_failed" }.take(120)
                    }
                }
            }
            val confirmed = requestedIds.filter { it !in failed }.toSet()
            val summary = when {
                count != null && failed.isEmpty() -> "Cloud delete removed $count document(s)."
                count != null -> "Cloud delete removed $count document(s); ${failed.size} id(s) reported errors."
                failed.isNotEmpty() -> "Cloud delete partial failure: ${failed.size} id(s) reported errors."
                else -> "Cloud delete acknowledged (${requestedIds.size} requested)."
            }
            SupermemoryDeleteOutcome(
                requestedIds = requestedIds,
                confirmedIds = confirmed,
                failedIds = failed,
                summary = summary,
            )
        } catch (_: Exception) {
            SupermemoryDeleteOutcome(
                requestedIds = requestedIds,
                confirmedIds = requestedIds.toSet(),
                failedIds = emptyMap(),
                summary = "Cloud delete acknowledged (${requestedIds.size} requested).",
            )
        }
    }

    private fun extractDocumentId(rawBody: String): String? {
        if (rawBody.isBlank()) return null
        return try {
            val root = mapAdapter.fromJson(rawBody) ?: return null
            val data = (root["data"] as? Map<*, *>) ?: root
            (data["id"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val DEFAULT_LIMIT = 5
        private const val MAX_LIMIT = 10
        private const val MAX_QUERY_CHARS = 1000
        private const val MAX_CONTENT_CHARS = 7500
        private const val MAX_RESULT_CHARS = 8000
        private const val MAX_DELETE_IDS = 100
        private const val MAX_DOCUMENT_ID_CHARS = 255

        /** Caller-defined cloud document ID for a mirrored local memory. */
        fun memoryDocumentId(memoryId: String): String = "mama-mem-$memoryId"

        /** Caller-defined cloud document ID for a mirrored journal entry. */
        fun journalDocumentId(date: String): String = "mama-journal-$date"

        private val sharedMoshi = Moshi.Builder().build()
        private val sharedMapAdapter = sharedMoshi.adapter<Map<String, Any?>>(
            Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
        )

        fun buildSearchUrl(
            baseUrl: String = AppSettings.SUPERMEMORY_API_BASE_URL,
            namespace: String,
        ): String {
            val encodedNs = URLEncoder.encode(namespace.trim(), "UTF-8").replace("+", "%20")
            return "${baseUrl.trimEnd('/')}/ns/$encodedNs/search"
        }

        fun buildDocumentUrl(
            baseUrl: String = AppSettings.SUPERMEMORY_API_BASE_URL,
            namespace: String,
        ): String {
            val encodedNs = URLEncoder.encode(namespace.trim(), "UTF-8").replace("+", "%20")
            return "${baseUrl.trimEnd('/')}/ns/$encodedNs/document"
        }

        /**
         * Parses Supermemory v5 search responses whether wrapped in `{"data":{"results":[...]}}`
         * or returned directly as `{"results":[...]}`.
         */
        fun parseSearchResults(rawJson: String): List<SupermemoryHit> {
            if (rawJson.isBlank()) return emptyList()
            val root = try {
                sharedMapAdapter.fromJson(rawJson)
            } catch (_: Exception) {
                null
            } ?: return emptyList()

            @Suppress("UNCHECKED_CAST")
            val body = (root["data"] as? Map<String, Any?>) ?: root
            val results = body["results"] as? List<*> ?: return emptyList()

            return results.mapNotNull { item ->
                val map = item as? Map<*, *> ?: return@mapNotNull null
                val text = (map["chunk"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: (map["memory"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: (map["content"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                val score = (map["similarity"] as? Number)?.toDouble()
                    ?: (map["score"] as? Number)?.toDouble()
                SupermemoryHit(content = text, score = score)
            }
        }
    }
}
