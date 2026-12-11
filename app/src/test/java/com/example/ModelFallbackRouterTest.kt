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
            primaryModel = "meta/muse-ember-1.1:free",
            fallbackModelsRaw = "meta/muse-ember\nmeta/muse-ember-1.1:free, particle-ai/particle-1:free\n\n",
        )
        assertEquals(
            listOf(
                "meta/muse-ember-1.1:free",
                "meta/muse-ember",
                "particle-ai/particle-1:free",
            ),
            chain,
        )
    }

    @Test
    fun failsOverOn402And429And503AndTransientIoError() = runTest {
        val tried = mutableListOf<String>()
        val candidates = listOf("m1", "m2", "m3", "m4", "m5")

        val result = ModelFallbackRouter.executeWithFallback(candidates) { model ->
            tried += model
            when (model) {
                "m1" -> Result.failure(LlmHttpException(429, "Rate limited"))
                "m2" -> Result.failure(LlmHttpException(402, "Out of credits"))
                "m3" -> Result.failure(LlmHttpException(503, "Provider unavailable"))
                "m4" -> Result.failure(IOException("Timeout"))
                else -> Result.success("Reply from $model")
            }
        }

        assertTrue(result.isSuccess)
        assertEquals("Reply from m5", result.getOrThrow())
        assertEquals(candidates, tried)
    }

    @Test
    fun stopsImmediatelyOn401Or403AuthErrorWithoutRetryingFallbacks() = runTest {
        val tried = mutableListOf<String>()
        val result = ModelFallbackRouter.executeWithFallback(listOf("m1", "m2", "m3")) { model ->
            tried += model
            Result.failure<String>(LlmHttpException(401, "Invalid API key"))
        }

        assertTrue(result.isFailure)
        assertEquals(listOf("m1"), tried)
        assertFalse(ModelFallbackRouter.isRetryableFailure(LlmHttpException(403, "Forbidden")))
    }

    @Test
    fun mamaLineageChainStaysInMetaMuseFamilyAndSharesNoGemmaModels() {
        val chain = ModelFallbackRouter.buildCandidateChain(
            ModelFallbackRouter.DEFAULT_PRIMARY_MODEL,
            ModelFallbackRouter.DEFAULT_FALLBACK_MODELS_TEXT,
        )
        assertEquals("meta/muse-ember-1.1:free", chain.first())
        assertEquals(5, chain.size)
        assertFalse(chain.any { it.contains("gemma", ignoreCase = true) })
    }
}
