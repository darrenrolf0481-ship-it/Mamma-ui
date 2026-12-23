package com.example.data.network

import com.example.security.DiagnosticRedactor
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.squareup.moshi.Json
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
import java.util.Base64
import java.util.concurrent.TimeUnit

@JsonClass(generateAdapter = true)
data class OpenAiToolCallFunction(
    val name: String,
    val arguments: String = "{}",
)

@JsonClass(generateAdapter = true)
data class OpenAiToolCall(
    val id: String,
    val type: String = "function",
    val function: OpenAiToolCallFunction,
)

data class OpenAiFunctionDefinition(
    val name: String,
    val description: String,
    val parameters: Map<String, Any?>,
)

data class OpenAiToolDefinition(
    val type: String = "function",
    val function: OpenAiFunctionDefinition,
)

enum class LlmAttachmentType {
    IMAGE,
    AUDIO,
    FILE,
}

data class LlmAttachment(
    val type: LlmAttachmentType,
    val fileName: String,
    val mimeType: String,
    val base64Data: String,
    val audioFormat: String? = null,
)

data class OpenAiChatMessage(
    val role: String,
    val content: String? = null,
    val attachments: List<LlmAttachment> = emptyList(),
    val toolCalls: List<OpenAiToolCall>? = null,
    val toolCallId: String? = null,
    val name: String? = null,
)

data class LlmTurnResponse(
    val content: String?,
    val toolCalls: List<OpenAiToolCall> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class OpenAiChoiceMessage(
    val role: String? = null,
    val content: String? = null,
    @Json(name = "tool_calls") val toolCalls: List<OpenAiToolCall>? = null,
)

@JsonClass(generateAdapter = true)
data class OpenAiChoice(
    val message: OpenAiChoiceMessage? = null,
)

@JsonClass(generateAdapter = true)
data class OpenAiErrorBody(
    val message: String? = null,
)

@JsonClass(generateAdapter = true)
data class OpenAiChatResponse(
    val choices: List<OpenAiChoice>? = null,
    val error: OpenAiErrorBody? = null,
)

/**
 * Abstraction over OpenAI-compatible chat completion turns so the tool-calling loop
 * can be deterministically unit-tested on the JVM.
 */
interface ChatCompletionGateway {
    suspend fun sendChatCompletionTurn(
        endpointUrl: String,
        modelId: String,
        apiKey: String,
        messages: List<OpenAiChatMessage>,
        tools: List<OpenAiToolDefinition> = emptyList(),
        attachedImageJpeg: ByteArray? = null,
    ): Result<LlmTurnResponse>
}

/**
 * Minimal OkHttp client with ZERO logging interceptors, ZERO hidden calls,
 * OpenAI-compatible tool calling (`tools` + `tool_calls`), and strict URL validation
 * before every user-initiated network request.
 */
class LlmClient : ChatCompletionGateway {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val moshi = Moshi.Builder().build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    )
    private val responseAdapter = moshi.adapter(OpenAiChatResponse::class.java)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun sendChatCompletionTurn(
        endpointUrl: String,
        modelId: String,
        apiKey: String,
        messages: List<OpenAiChatMessage>,
        tools: List<OpenAiToolDefinition>,
        attachedImageJpeg: ByteArray?,
    ): Result<LlmTurnResponse> = withContext(Dispatchers.IO) {
        val validation = EndpointValidator.validateLlmEndpoint(endpointUrl)
        if (validation !is UrlValidationResult.Valid) {
            val reason = (validation as UrlValidationResult.Invalid).reason
            return@withContext Result.failure(IllegalArgumentException(reason))
        }
        if (modelId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Model ID is not configured."))
        }
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("API Key is not configured."))
        }

        val lastUserIdx = messages.indexOfLast { it.role == "user" }
        val encodedImageDataUrl = if (attachedImageJpeg != null && attachedImageJpeg.isNotEmpty() && lastUserIdx >= 0) {
            val encodedImage = Base64.getEncoder().encodeToString(attachedImageJpeg)
            "data:image/jpeg;base64,$encodedImage"
        } else {
            null
        }

        val serializedMessages = messages.mapIndexed { idx, msg ->
            buildMap<String, Any?> {
                put("role", msg.role)
                val includeLegacyImage = encodedImageDataUrl != null && idx == lastUserIdx
                val hasAttachments = msg.role == "user" && msg.attachments.isNotEmpty()
                if (includeLegacyImage || hasAttachments) {
                    val parts = mutableListOf<Map<String, Any?>>()
                    if (!msg.content.isNullOrBlank()) {
                        parts += mapOf("type" to "text", "text" to msg.content)
                    } else if (includeLegacyImage && !hasAttachments) {
                        parts += mapOf("type" to "text", "text" to "")
                    }
                    if (includeLegacyImage) {
                        parts += mapOf(
                            "type" to "image_url",
                            "image_url" to mapOf("url" to encodedImageDataUrl),
                        )
                    }
                    msg.attachments.forEach { attachment ->
                        when (attachment.type) {
                            LlmAttachmentType.IMAGE -> {
                                val mime = attachment.mimeType.ifBlank { "image/jpeg" }
                                parts += mapOf(
                                    "type" to "image_url",
                                    "image_url" to mapOf("url" to "data:$mime;base64,${attachment.base64Data}"),
                                )
                            }
                            LlmAttachmentType.AUDIO -> {
                                val format = attachment.audioFormat?.takeIf { it.isNotBlank() } ?: "mp3"
                                parts += mapOf(
                                    "type" to "input_audio",
                                    "input_audio" to mapOf(
                                        "data" to attachment.base64Data,
                                        "format" to format,
                                    ),
                                )
                            }
                            LlmAttachmentType.FILE -> {
                                val mime = attachment.mimeType.ifBlank { "application/octet-stream" }
                                parts += mapOf(
                                    "type" to "file",
                                    "file" to mapOf(
                                        "filename" to attachment.fileName.ifBlank { "document" },
                                        "file_data" to "data:$mime;base64,${attachment.base64Data}",
                                    ),
                                )
                            }
                        }
                    }
                    put("content", parts)
                } else if (msg.content != null || msg.toolCalls.isNullOrEmpty()) {
                    put("content", msg.content ?: "")
                }
                if (!msg.toolCalls.isNullOrEmpty()) {
                    put(
                        "tool_calls",
                        msg.toolCalls.map { call ->
                            mapOf(
                                "id" to call.id,
                                "type" to call.type,
                                "function" to mapOf(
                                    "name" to call.function.name,
                                    "arguments" to call.function.arguments,
                                ),
                            )
                        },
                    )
                }
                if (!msg.toolCallId.isNullOrBlank()) {
                    put("tool_call_id", msg.toolCallId)
                }
                if (!msg.name.isNullOrBlank()) {
                    put("name", msg.name)
                }
            }
        }

        val payloadMap = buildMap<String, Any?> {
            put("model", modelId.trim())
            put("messages", serializedMessages)
            // Omit both tools and tool_choice for text-only turns.
            if (tools.isNotEmpty()) {
                put(
                    "tools",
                    tools.map { tool ->
                        mapOf(
                            "type" to tool.type,
                            "function" to mapOf(
                                "name" to tool.function.name,
                                "description" to tool.function.description,
                                "parameters" to tool.function.parameters,
                            ),
                        )
                    },
                )
                put("tool_choice", "auto")
            }
        }

        val bodyJson = mapAdapter.toJson(payloadMap)

        val request = Request.Builder()
            .url(validation.normalizedUrl)
            .addHeader("Authorization", "Bearer ${apiKey.trim()}")
            .addHeader("Content-Type", "application/json")
            .post(bodyJson.toRequestBody(jsonMediaType))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.readStringBounded(MAX_API_RESPONSE_BYTES, "LLM").orEmpty()
                if (!response.isSuccessful) {
                    val parsedError = try {
                        responseAdapter.fromJson(rawBody)?.error?.message
                    } catch (_: Exception) {
                        null
                    }
                    val safeDetail = parsedError
                        ?.let { DiagnosticRedactor.redactSecrets(it).take(160) }
                        ?: "HTTP ${response.code}"
                    val hasMedia = encodedImageDataUrl != null || messages.any { it.attachments.isNotEmpty() }
                    val retryToolOrMedia = (response.code == 400 || response.code == 415 || response.code == 422) &&
                        (tools.isNotEmpty() || hasMedia)
                    return@withContext Result.failure(
                        LlmHttpException(
                            statusCode = response.code,
                            message = "Endpoint returned error: $safeDetail",
                            forceRetryable = retryToolOrMedia,
                        )
                    )
                }

                val parsed = try {
                    responseAdapter.fromJson(rawBody)
                } catch (_: Exception) {
                    null
                }
                val choiceMsg = parsed?.choices?.firstOrNull()?.message
                val replyText = choiceMsg?.content?.trim()?.takeIf { it.isNotEmpty() }
                val calls = choiceMsg?.toolCalls.orEmpty()

                if (replyText == null && calls.isEmpty()) {
                    return@withContext Result.failure(IOException("Endpoint returned an empty reply."))
                }
                Result.success(LlmTurnResponse(content = replyText, toolCalls = calls))
            }
        } catch (_: IOException) {
            Result.failure(IOException("Network request failed. Check endpoint URL and connection."))
        } catch (_: Exception) {
            Result.failure(IOException("Unexpected error while contacting configured endpoint."))
        }
    }

    suspend fun sendChatCompletion(
        endpointUrl: String,
        modelId: String,
        apiKey: String,
        messages: List<OpenAiChatMessage>,
        attachedImageJpeg: ByteArray? = null,
    ): Result<String> = sendChatCompletionTurn(
        endpointUrl = endpointUrl,
        modelId = modelId,
        apiKey = apiKey,
        messages = messages,
        tools = emptyList(),
        attachedImageJpeg = attachedImageJpeg,
    ).mapCatching { turn ->
        turn.content ?: throw IOException("Endpoint returned an empty reply.")
    }
}
