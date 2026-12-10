package com.example

import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import org.junit.Assert.assertTrue
import org.junit.Test

class EndpointValidatorTest {

    @Test
    fun llmEndpointAcceptsValidHttpsAndExactLoopback() {
        val openRouter = EndpointValidator.validateLlmEndpoint(
            "https://openrouter.ai/api/v1/chat/completions"
        )
        assertTrue(openRouter is UrlValidationResult.Valid && !openRouter.isLoopback)

        val localLoopback = EndpointValidator.validateLlmEndpoint(
            "http://127.0.0.1:8765/v1/chat/completions"
        )
        assertTrue(localLoopback is UrlValidationResult.Valid && localLoopback.isLoopback)
    }

    @Test
    fun llmEndpointRejectsNonLoopbackHttpAndUnsafeSchemes() {
        val rejectedUrls = listOf(
            "",
            "   ",
            "http://openrouter.ai/api/v1/chat/completions",
            "http://example.com/v1/chat",
            "http://192.168.1.10:8080/v1/chat",
            "http://localhost:8765/v1/chat",
            "http://127.0.0.2:8765/v1/chat",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "https://user:pass@openrouter.ai/api/v1/chat/completions",
            "https://openrouter.ai/api/v1/chat/completions#frag",
            "https://openrouter.ai/api/v1/chat completions",
        )

        rejectedUrls.forEach { url ->
            val result = EndpointValidator.validateLlmEndpoint(url)
            assertTrue("Expected invalid for $url", result is UrlValidationResult.Invalid)
        }
    }

    @Test
    fun loopbackEndpointRejectsAnyNonLoopbackHost() {
        val valid = EndpointValidator.validateLoopbackEndpoint("http://127.0.0.1:8765")
        assertTrue(valid is UrlValidationResult.Valid)

        val validHttps = EndpointValidator.validateLoopbackEndpoint("https://127.0.0.1:8765")
        assertTrue(validHttps is UrlValidationResult.Valid)

        val rejected = listOf(
            "http://192.168.0.5:8765",
            "http://10.0.0.2:8765",
            "https://example.com",
            "http://localhost:8765",
            "http://0.0.0.0:8765",
            "http://user:secret@127.0.0.1:8765",
        )

        rejected.forEach { url ->
            val result = EndpointValidator.validateLoopbackEndpoint(url)
            assertTrue("Expected loopback invalid for $url", result is UrlValidationResult.Invalid)
        }
    }
}
