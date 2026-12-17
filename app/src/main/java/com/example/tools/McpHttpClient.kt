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
 * before tool operations. Strictly validates server URLs via [EndpointValidator.validateMcpEndpoint]
 * (HTTPS or 127.0.0.1 only). Zero stdio, zero process spawning, zero logging interceptors, and no redirects.
 */
class McpHttpClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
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
    private val initLock = Any()

    suspend fun listTools(
        serverUrl: String,
        bearerToken: String = "",
    ): Result<List<McpDiscoveredTool>> = withContext(Dispatchers.IO) {
        val initResult = ensureInitialized(serverUrl = serverUrl, bearerToken = bearerToken)
        if (initResult.isFailure) {
            return@withContext Result.failure(
                initResult.exceptionOrNull() ?: IOException("MCP initialize failed.")
            )
        }
        val rpcResult = postJsonRpc(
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
        val initResult = ensureInitialized(serverUrl = serverUrl, bearerToken = bearerToken)
        if (initResult.isFailure) {
            return@withContext Result.failure(
                initResult.exceptionOrNull() ?: IOException("MCP initialize failed.")
            )
        }
        val rpcResult = postJsonRpc(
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
                throw IOException("MCP tool error: ${DiagnosticRedactor.redactSecrets(finalText).take(200)}")
            }
            finalText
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
            .addHeader("Accept", "application/json")
            .post(bodyJson.toRequestBody(jsonMediaType))

        val trimmedToken = bearerToken.trim()
        if (trimmedToken.isNotEmpty()) {
            builder.addHeader("Authorization", "Bearer $trimmedToken")
        }

        return try {
            client.newCall(builder.build()).execute().use { response ->
                val rawBody = response.body?.readStringBounded(MAX_API_RESPONSE_BYTES, "MCP").orEmpty()
                if (!response.isSuccessful) {
                    return Result.failure(IOException("MCP server returned HTTP ${response.code}."))
                }
                val parsed = try {
                    mapAdapter.fromJson(rawBody)
                } catch (_: Exception) {
                    null
                } ?: return Result.failure(IOException("Invalid JSON-RPC response from MCP server."))

                val rpcError = parsed["error"] as? Map<*, *>
                if (rpcError != null) {
                    val errMsg = (rpcError["message"] as? String)
                        ?.let { DiagnosticRedactor.redactSecrets(it).take(140) }
                        ?: "JSON-RPC error"
                    return Result.failure(IOException("MCP error: $errMsg"))
                }

                @Suppress("UNCHECKED_CAST")
                val resultObj = parsed["result"] as? Map<String, Any?>
                    ?: return Result.failure(IOException("MCP JSON-RPC response missing result."))
                Result.success(resultObj)
            }
        } catch (_: IOException) {
            Result.failure(IOException("MCP request failed. Check MCP server URL and connection."))
        } catch (_: Exception) {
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
            .addHeader("Accept", "application/json")
            .post(bodyJson.toRequestBody(jsonMediaType))

        val trimmedToken = bearerToken.trim()
        if (trimmedToken.isNotEmpty()) {
            builder.addHeader("Authorization", "Bearer $trimmedToken")
        }

        try {
            client.newCall(builder.build()).execute().use { /* notification: no result required */ }
        } catch (_: Exception) {
            // Best-effort only; initialize already succeeded.
        }
    }

    companion object {
        private const val MCP_PROTOCOL_VERSION = "2024-11-05"
        private const val MAX_MCP_TOOLS = 24
        private const val MAX_DESC_CHARS = 240
        private const val MAX_OUTPUT_CHARS = 100_000
    }
}
