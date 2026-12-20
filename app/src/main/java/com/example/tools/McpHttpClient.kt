package com.example.tools

import com.example.data.network.MAX_API_RESPONSE_BYTES
import com.example.data.network.readStringBounded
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
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class McpDiscoveredTool(
    val name: String,
    val description: String,
    val inputSchema: Map<String, Any?>,
)

/**
 * Minimal HTTP JSON-RPC 2.0 MCP client supporting ONLY `tools/list` and `tools/call`.
 * Performs the required MCP `initialize` handshake (and best-effort `notifications/initialized`)
 * before tool operations, tracks optional Streamable HTTP `Mcp-Session-Id` headers, parses both
 * plain JSON and `text/event-stream` JSON-RPC responses, and automatically re-initializes once if
 * a local server restarts. Strictly validates server URLs via [EndpointValidator.validateMcpEndpoint]
 * (HTTPS or 127.0.0.1 only). Zero stdio, zero process spawning, zero logging interceptors, and no redirects.
 */
class McpHttpClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val moshi = Moshi.Builder().build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    )
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val requestCounter = AtomicInteger(1)

    @Volatile
    private var initializedKey: String? = null

    @Volatile
    private var sessionId: String? = null
    private val initLock = Any()

    suspend fun listTools(
        serverUrl: String,
        bearerToken: String = "",
    ): Result<List<McpDiscoveredTool>> = withContext(Dispatchers.IO) {
        val rpcResult = callWithReinitRetry(
            serverUrl = serverUrl,
            bearerToken = bearerToken,
            method = "tools/list",
            params = emptyMap(),
        )
        rpcResult.mapCatching { resultObj ->
            val rawTools = (resultObj["tools"] as? List<*>) ?: emptyList<Any?>()
            rawTools.mapNotNull { entry ->
                val map = entry as? Map<*, *> ?: return@mapNotNull null
                val name = (map["name"] as? String)?.trim().orEmpty()
                if (name.isEmpty()) return@mapNotNull null
                val description = (map["description"] as? String)?.trim().orEmpty()
                    .ifEmpty { "MCP tool: $name" }
                @Suppress("UNCHECKED_CAST")
                val schema = (map["inputSchema"] as? Map<String, Any?>)
                    ?: mapOf("type" to "object", "properties" to emptyMap<String, Any?>())
                McpDiscoveredTool(
                    name = name,
                    description = description.take(MAX_DESC_CHARS),
                    inputSchema = schema,
                )
            }.take(MAX_MCP_TOOLS)
        }
    }

    suspend fun callTool(
        serverUrl: String,
        bearerToken: String = "",
        toolName: String,
        arguments: Map<String, Any?>,
    ): Result<String> = withContext(Dispatchers.IO) {
        val trimmedName = toolName.trim()
        if (trimmedName.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("MCP tool name cannot be empty."))
        }
        val rpcResult = callWithReinitRetry(
            serverUrl = serverUrl,
            bearerToken = bearerToken,
            method = "tools/call",
            params = mapOf(
                "name" to trimmedName,
                "arguments" to arguments,
            ),
        )
        rpcResult.mapCatching { resultObj ->
            val isError = resultObj["isError"] as? Boolean ?: false
            val contentList = resultObj["content"] as? List<*>
            val extracted = if (contentList != null) {
                contentList.mapNotNull { block ->
                    val blockMap = block as? Map<*, *> ?: return@mapNotNull null
                    when (blockMap["type"] as? String) {
                        "text" -> blockMap["text"] as? String
                        else -> blockMap["text"] as? String
                    }
                }.joinToString("\n").trim()
            } else {
                (resultObj["output"] as? String)?.trim().orEmpty()
            }

            val finalText = extracted.ifEmpty { mapAdapter.toJson(resultObj) }
                .take(MAX_OUTPUT_CHARS)
            if (isError) {
                throw IOException("MCP tool error: ${DiagnosticRedactor.redactSecrets(finalText).take(300)}")
            }
            finalText
        }
    }

    private fun callWithReinitRetry(
        serverUrl: String,
        bearerToken: String,
        method: String,
        params: Map<String, Any?>,
    ): Result<Map<String, Any?>> {
        val wasCached = synchronized(initLock) { initializedKey != null }
        val initResult = ensureInitialized(serverUrl = serverUrl, bearerToken = bearerToken)
        if (initResult.isFailure) {
            return Result.failure(
                initResult.exceptionOrNull() ?: IOException("MCP initialize failed.")
            )
        }
        val firstAttempt = postJsonRpc(
            serverUrl = serverUrl,
            bearerToken = bearerToken,
            method = method,
            params = params,
        )
        if (firstAttempt.isSuccess || !wasCached) {
            return firstAttempt
        }
        // If we had a cached session/init key and the server restarted or invalidated the session,
        // clear the cached handshake and retry once cleanly.
        val errMsg = firstAttempt.exceptionOrNull()?.message.orEmpty()
        val retryableSessionError = errMsg.contains("HTTP 400") ||
            errMsg.contains("HTTP 404") ||
            errMsg.contains("session", ignoreCase = true) ||
            errMsg.contains("initialized", ignoreCase = true)
        if (!retryableSessionError) {
            return firstAttempt
        }
        invalidateSession()
        val reinit = ensureInitialized(serverUrl = serverUrl, bearerToken = bearerToken)
        if (reinit.isFailure) return firstAttempt
        return postJsonRpc(
            serverUrl = serverUrl,
            bearerToken = bearerToken,
            method = method,
            params = params,
        )
    }

    private fun invalidateSession() {
        synchronized(initLock) {
            initializedKey = null
            sessionId = null
        }
    }

    private fun ensureInitialized(serverUrl: String, bearerToken: String): Result<Unit> {
        val validation = EndpointValidator.validateMcpEndpoint(serverUrl)
        if (validation !is UrlValidationResult.Valid) {
            return Result.failure(
                IllegalArgumentException((validation as UrlValidationResult.Invalid).reason)
            )
        }
        val key = validation.normalizedUrl + "\u0000" + bearerToken.trim()
        synchronized(initLock) {
            if (initializedKey == key) return Result.success(Unit)
            sessionId = null

            val initResult = postJsonRpc(
                serverUrl = serverUrl,
                bearerToken = bearerToken,
                method = "initialize",
                params = mapOf(
                    "protocolVersion" to MCP_PROTOCOL_VERSION,
                    "capabilities" to emptyMap<String, Any?>(),
                    "clientInfo" to mapOf(
                        "name" to "ADHD-Companion",
                        "version" to "1.0.0",
                    ),
                ),
                captureSessionId = true,
            )
            if (initResult.isFailure) {
                return Result.failure(initResult.exceptionOrNull() ?: IOException("MCP initialize failed."))
            }
            val resultObj = initResult.getOrNull().orEmpty()
            val protocol = (resultObj["protocolVersion"] as? String)?.trim().orEmpty()
            if (protocol.isEmpty()) {
                return Result.failure(IOException("MCP initialize response missing protocolVersion."))
            }

            // Best-effort notification; servers that don't require it can ignore/fail this silently.
            postJsonRpcNotification(
                serverUrl = serverUrl,
                bearerToken = bearerToken,
                method = "notifications/initialized",
                params = emptyMap(),
            )

            initializedKey = key
            return Result.success(Unit)
        }
    }

    private fun postJsonRpc(
        serverUrl: String,
        bearerToken: String,
        method: String,
        params: Map<String, Any?>,
        captureSessionId: Boolean = false,
    ): Result<Map<String, Any?>> {
        val validation = EndpointValidator.validateMcpEndpoint(serverUrl)
        if (validation !is UrlValidationResult.Valid) {
            return Result.failure(
                IllegalArgumentException((validation as UrlValidationResult.Invalid).reason)
            )
        }

        val payloadMap = mapOf<String, Any?>(
            "jsonrpc" to "2.0",
            "id" to requestCounter.getAndIncrement(),
            "method" to method,
            "params" to params,
        )
        val bodyJson = mapAdapter.toJson(payloadMap)

        val builder = Request.Builder()
            .url(validation.normalizedUrl)
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json, text/event-stream")
            .post(bodyJson.toRequestBody(jsonMediaType))

        val trimmedToken = bearerToken.trim()
        if (trimmedToken.isNotEmpty()) {
            builder.addHeader("Authorization", "Bearer $trimmedToken")
        }
        val activeSession = sessionId
        if (!captureSessionId && !activeSession.isNullOrBlank()) {
            builder.addHeader("Mcp-Session-Id", activeSession)
        }

        return try {
            client.newCall(builder.build()).execute().use { response ->
                val rawBody = response.body?.readStringBounded(MAX_API_RESPONSE_BYTES, "MCP").orEmpty()
                if (!response.isSuccessful) {
                    if (response.code == 400 || response.code == 404 || response.code >= 500) {
                        invalidateSession()
                    }
                    return Result.failure(IOException("MCP server returned HTTP ${response.code}."))
                }
                if (captureSessionId) {
                    val returnedSid = response.header("Mcp-Session-Id")?.trim()
                    if (!returnedSid.isNullOrEmpty()) {
                        sessionId = returnedSid
                    }
                }
                val parsed = parseJsonRpcObject(
                    rawBody = rawBody,
                    contentType = response.header("Content-Type").orEmpty(),
                ) ?: return Result.failure(IOException("Invalid JSON-RPC response from MCP server."))

                val rpcError = parsed["error"] as? Map<*, *>
                if (rpcError != null) {
                    val errMsg = (rpcError["message"] as? String)
                        ?.let { DiagnosticRedactor.redactSecrets(it).take(200) }
                        ?: "JSON-RPC error"
                    return Result.failure(IOException("MCP error: $errMsg"))
                }

                @Suppress("UNCHECKED_CAST")
                val resultObj = parsed["result"] as? Map<String, Any?>
                    ?: return Result.failure(IOException("MCP JSON-RPC response missing result."))
                Result.success(resultObj)
            }
        } catch (_: SocketTimeoutException) {
            Result.failure(IOException("MCP request timed out after 60s. For large notebooks, try notebook_query_start/status or source_search."))
        } catch (_: ConnectException) {
            invalidateSession()
            Result.failure(IOException("MCP server connection refused. Make sure the local MCP server is running."))
        } catch (e: IOException) {
            invalidateSession()
            val detail = DiagnosticRedactor.redactSecrets(e.message.orEmpty()).take(120)
            val suffix = if (detail.isNotBlank()) " ($detail)" else ""
            Result.failure(IOException("MCP request failed$suffix. Check MCP server URL and connection."))
        } catch (_: Exception) {
            invalidateSession()
            Result.failure(IOException("Unexpected error while calling MCP server."))
        }
    }

    private fun postJsonRpcNotification(
        serverUrl: String,
        bearerToken: String,
        method: String,
        params: Map<String, Any?>,
    ) {
        val validation = EndpointValidator.validateMcpEndpoint(serverUrl)
        if (validation !is UrlValidationResult.Valid) return

        val payloadMap = mapOf<String, Any?>(
            "jsonrpc" to "2.0",
            "method" to method,
            "params" to params,
        )
        val bodyJson = mapAdapter.toJson(payloadMap)

        val builder = Request.Builder()
            .url(validation.normalizedUrl)
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json, text/event-stream")
            .post(bodyJson.toRequestBody(jsonMediaType))

        val trimmedToken = bearerToken.trim()
        if (trimmedToken.isNotEmpty()) {
            builder.addHeader("Authorization", "Bearer $trimmedToken")
        }
        val activeSession = sessionId
        if (!activeSession.isNullOrBlank()) {
            builder.addHeader("Mcp-Session-Id", activeSession)
        }

        try {
            client.newCall(builder.build()).execute().use { /* notification: no result required */ }
        } catch (_: Exception) {
            // Best-effort only; initialize already succeeded.
        }
    }

    internal fun parseJsonRpcObject(rawBody: String, contentType: String = ""): Map<String, Any?>? {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return null
        if (!contentType.contains("text/event-stream", ignoreCase = true) && trimmed.startsWith("{")) {
            return runCatching { mapAdapter.fromJson(trimmed) }.getOrNull()
        }
        // Streamable HTTP / SSE payload: extract JSON object from `data:` lines.
        val dataLines = trimmed.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("data:") }
            .map { it.removePrefix("data:").trim() }
            .filter { it.isNotEmpty() && it != "[DONE]" }
            .toList()
        for (candidate in dataLines.asReversed()) {
            val parsed = runCatching { mapAdapter.fromJson(candidate) }.getOrNull()
            if (parsed != null && (parsed.containsKey("result") || parsed.containsKey("error"))) {
                return parsed
            }
        }
        return runCatching { mapAdapter.fromJson(trimmed) }.getOrNull()
    }

    companion object {
        private const val MCP_PROTOCOL_VERSION = "2024-11-05"
        private const val MAX_MCP_TOOLS = 24
        private const val MAX_DESC_CHARS = 240
        private const val MAX_OUTPUT_CHARS = 100_000
    }
}
