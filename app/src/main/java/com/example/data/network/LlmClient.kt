package com.example.data.network

import android.util.Base64
import com.example.security.DiagnosticRedactor
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.squareup.moshi.Json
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
data class OpenAiChatMessage(
    val role: String,
    val content: String,
)

@JsonClass(generateAdapter = true)
data class OpenAiChatRequest(
    val model: String,
    val messages: List<OpenAiChatMessage>,
)

@JsonClass(generateAdapter = true)
data class OpenAiImageUrl(
    val url: String,
)

@JsonClass(generateAdapter = true)
data class OpenAiContentPart(
    val type: String,
    val text: String? = null,
    @Json(name = "image_url") val imageUrl: OpenAiImageUrl? = null,
)

@JsonClass(generateAdapter = true)
data class OpenAiMultimodalMessage(
    val role: String,
    val content: List<OpenAiContentPart>,
)

@JsonClass(generateAdapter = true)
data class OpenAiMultimodalRequest(
    val model: String,
    val messages: List<OpenAiMultimodalMessage>,
)

@JsonClass(generateAdapter = true)
data class OpenAiChoiceMessage(
    val role: String? = null,
    val content: String? = null,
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
 * Minimal OkHttp client with ZERO logging interceptors, ZERO hidden calls, and
 * strict URL validation before every user-initiated network request.
 */
class LlmClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val moshi = Moshi.Builder().build()
    private val requestAdapter = moshi.adapter(OpenAiChatRequest::class.java)
    private val multimodalRequestAdapter = moshi.adapter(OpenAiMultimodalRequest::class.java)
    private val responseAdapter = moshi.adapter(OpenAiChatResponse::class.java)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun sendChatCompletion(
        endpointUrl: String,
        modelId: String,
        apiKey: String,
        messages: List<OpenAiChatMessage>,
        attachedImageJpeg: ByteArray? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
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

        val bodyJson = if (attachedImageJpeg != null && attachedImageJpeg.isNotEmpty() && messages.isNotEmpty()) {
            val encodedImage = Base64.encodeToString(attachedImageJpeg, Base64.NO_WRAP)
            val dataUrl = "data:image/jpeg;base64,$encodedImage"
            val lastIdx = messages.lastIndex
            val multimodalMessages = messages.mapIndexed { idx, msg ->
                if (idx == lastIdx && msg.role == "user") {
                    OpenAiMultimodalMessage(
                        role = msg.role,
                        content = listOf(
                            OpenAiContentPart(type = "text", text = msg.content),
                            OpenAiContentPart(
                                type = "image_url",
                                imageUrl = OpenAiImageUrl(url = dataUrl),
                            ),
                        ),
                    )
                } else {
                    OpenAiMultimodalMessage(
                        role = msg.role,
                        content = listOf(OpenAiContentPart(type = "text", text = msg.content)),
                    )
                }
            }
            multimodalRequestAdapter.toJson(
                OpenAiMultimodalRequest(
                    model = modelId.trim(),
                    messages = multimodalMessages,
                )
            )
        } else {
            requestAdapter.toJson(
                OpenAiChatRequest(
                    model = modelId.trim(),
                    messages = messages,
                )
            )
        }

        val request = Request.Builder()
            .url(validation.normalizedUrl)
            .addHeader("Authorization", "Bearer ${apiKey.trim()}")
            .addHeader("Content-Type", "application/json")
            .post(bodyJson.toRequestBody(jsonMediaType))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val parsedError = try {
                        responseAdapter.fromJson(rawBody)?.error?.message
                    } catch (_: Exception) {
                        null
                    }
                    val safeDetail = parsedError
                        ?.let { DiagnosticRedactor.redactSecrets(it).take(160) }
                        ?: "HTTP ${response.code}"
                    return@withContext Result.failure(IOException("Endpoint returned error: $safeDetail"))
                }

                val parsed = try {
                    responseAdapter.fromJson(rawBody)
                } catch (_: Exception) {
                    null
                }
                val reply = parsed?.choices?.firstOrNull()?.message?.content?.trim()
                if (reply.isNullOrEmpty()) {
                    return@withContext Result.failure(IOException("Endpoint returned an empty reply."))
                }
                Result.success(reply)
            }
        } catch (_: IOException) {
            Result.failure(IOException("Network request failed. Check endpoint URL and connection."))
        } catch (_: Exception) {
            Result.failure(IOException("Unexpected error while contacting configured endpoint."))
        }
    }
}
