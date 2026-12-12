package com.example

import com.example.data.network.LlmHttpException
import com.example.data.network.ModelFallbackRouter
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ModelFallbackRouterTest {

    @Test
    fun buildsOrderedDeduplicatedChainWithPrimaryFirst() {
        val chain = ModelFallbackRouter.buildCandidateChain(
            primaryModel = "  meta/muse-ember-1.1:free ",
            fallbackModelsRaw = """
                meta/muse-ember-1.1:free
                meta/muse-ember
                particle-ai/particle-1:free, meta/muse-ember; nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free
            """.trimIndent(),
        )

        assertEquals(
            listOf(
                "meta/muse-ember-1.1:free",
                "meta/muse-ember",
                "particle-ai/particle-1:free",
                "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free",
            ),
            chain,
        )
    }

    @Test
    fun failsOverOn402And429And503AndTransientIoError() = runTest {
        val candidates = listOf("model-a", "model-b", "model-c", "model-d", "model-e")
        val attempted = mutableListOf<String>()

        val result = ModelFallbackRouter.executeWithFallback(candidates) { modelId ->
            attempted += modelId
            when (modelId) {
                "model-a" -> Result.failure(LlmHttpException(402, "Insufficient credits"))
                "model-b" -> Result.failure(LlmHttpException(429, "Rate limited"))
                "model-c" -> Result.failure(LlmHttpException(503, "Provider unavailable"))
                "model-d" -> Result.failure(IOException("Socket timeout"))
                else -> Result.success("Recovered on $modelId")
            }
        }

        assertTrue(result.isSuccess)
        assertEquals("Recovered on model-e", result.getOrThrow())
        assertEquals(candidates, attempted)
    }

    @Test
    fun stopsImmediatelyOn401Or403AuthErrorWithoutRetryingFallbacks() = runTest {
        val attempted401 = mutableListOf<String>()
        val result401 = ModelFallbackRouter.executeWithFallback(listOf("m1", "m2", "m3")) { modelId ->
            attempted401 += modelId
            Result.failure<String>(LlmHttpException(401, "Unauthorized"))
        }
        assertTrue(result401.isFailure)
        assertEquals(listOf("m1"), attempted401)

        val attempted403 = mutableListOf<String>()
        val result403 = ModelFallbackRouter.executeWithFallback(listOf("m1", "m2", "m3")) { modelId ->
            attempted403 += modelId
            Result.failure<String>(LlmHttpException(403, "Forbidden"))
        }
        assertTrue(result403.isFailure)
        assertEquals(listOf("m1"), attempted403)
    }

    @Test
    fun mamaLineageChainStaysInMetaMuseFamilyAndSharesNoGemmaModels() {
        val chain = ModelFallbackRouter.buildCandidateChain(
            primaryModel = ModelFallbackRouter.DEFAULT_PRIMARY_MODEL,
            fallbackModelsRaw = ModelFallbackRouter.DEFAULT_FALLBACK_MODELS_TEXT,
        )

        assertEquals("meta/muse-ember-1.1:free", chain.first())
        assertEquals(5, chain.size)
        assertFalse(chain.any { it.contains("gemma", ignoreCase = true) })
    }
}
