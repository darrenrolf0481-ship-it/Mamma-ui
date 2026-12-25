package com.example.data.network

import java.io.IOException

/**
 * HTTP error carrying the status code so [ModelFallbackRouter] can distinguish
 * retryable provider/credit/rate-limit errors (402, 404, 408, 429, 5xx) from
 * fatal authentication errors (401, 403).
 */
class LlmHttpException(
    val statusCode: Int,
    message: String,
    val forceRetryable: Boolean = false,
) : IOException(message)

/**
 * Automatic model fallback router matching Mama's Meta muse-ember lineage chain.
 * Walks primary -> fallbacks in order on retryable errors (402/404/408/429/5xx/network/empty),
 * and stops immediately on authentication failures (401/403) or invalid arguments.
 */
object ModelFallbackRouter {

    const val DEFAULT_PRIMARY_MODEL: String = "meta/muse-ember-1.1"

    val DEFAULT_FALLBACK_LIST: List<String> = listOf(
        "meta/muse-ember",
        "particle-ai/particle-1:free",
        "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free",
        "nvidia/nemotron-3-ultra-550b-a55b:free",
    )

    val DEFAULT_FALLBACK_MODELS_TEXT: String = DEFAULT_FALLBACK_LIST.joinToString("\n")

    fun buildCandidateChain(primaryModel: String, fallbackModelsRaw: String): List<String> {
        val result = LinkedHashSet<String>()
        val primary = primaryModel.trim()
        if (primary.isNotEmpty()) {
            result += primary
        }
        fallbackModelsRaw
            .split('\n', ',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { result += it }
        return result.toList()
    }

    /**
     * Heuristic identifying models expected to accept native `input_audio` payloads.
     */
    fun isLikelyNativeAudioModel(modelId: String): Boolean {
        val id = modelId.lowercase()
        return id.contains("omni") ||
            id.contains("gemini") ||
            id.contains("-audio") ||
            id.contains("voxtral")
    }

    /**
     * Orders candidate models for audio-bearing turns: promotes native-audio/omni candidates
     * ahead of text-only primaries (e.g. `meta/muse-ember-1.1`), while keeping every fallback
     * in relative order so the turn can still fall back cleanly on error or empty reply.
     * Text-only turns must continue using [buildCandidateChain].
     */
    fun buildAudioCandidateChain(primaryModel: String, fallbackModelsRaw: String): List<String> {
        val base = buildCandidateChain(primaryModel, fallbackModelsRaw)
        val (audioCapable, other) = base.partition(::isLikelyNativeAudioModel)
        return audioCapable + other
    }

    fun isRetryableFailure(error: Throwable): Boolean {
        if (error is IllegalArgumentException) return false
        if (error is LlmHttpException) {
            if (error.forceRetryable) return true
            return when (error.statusCode) {
                401, 403 -> false
                402, 404, 408, 429 -> true
                in 500..599 -> true
                else -> false
            }
        }
        return error is IOException
    }

    suspend fun <T> executeWithFallback(
        candidates: List<String>,
        attempt: suspend (modelId: String) -> Result<T>,
    ): Result<T> {
        if (candidates.isEmpty()) {
            return Result.failure(IllegalArgumentException("Model ID is not configured."))
        }
        var lastError: Throwable? = null
        for ((idx, modelId) in candidates.withIndex()) {
            val res = attempt(modelId)
            if (res.isSuccess) return res
            val err = res.exceptionOrNull() ?: IOException("LLM request failed.")
            lastError = err
            val hasNext = idx < candidates.lastIndex
            if (!hasNext || !isRetryableFailure(err)) {
                return Result.failure(err)
            }
        }
        return Result.failure(lastError ?: IOException("All fallback models failed."))
    }
}
