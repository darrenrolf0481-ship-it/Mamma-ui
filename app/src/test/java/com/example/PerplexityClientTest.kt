package com.example

import com.example.security.AppSettings
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.example.tools.PerplexityClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerplexityClientTest {

    @Test
    fun defaultEndpointTargetsAgentResponsesApiAndPassesValidator() {
        assertEquals("https://api.perplexity.ai/v1/responses", AppSettings.DEFAULT_PERPLEXITY_ENDPOINT)
        val validation = EndpointValidator.validatePerplexityEndpoint(AppSettings.DEFAULT_PERPLEXITY_ENDPOINT)
        assertTrue(validation is UrlValidationResult.Valid)
    }

    @Test
    fun mapsLegacySonarModelsAndEffortLevelsCleanly() {
        val client = PerplexityClient()

        val sonarPayload = client.buildRequestPayload("NatGeo squirrels", "sonar")
        assertEquals("fast", sonarPayload["effort"])
        assertNull(sonarPayload["model"])
        assertEquals("NatGeo squirrels", sonarPayload["input"])
        val tools = sonarPayload["tools"] as List<*>
        assertEquals(2, tools.size)

        assertEquals("low", PerplexityClient.resolveEffortLevel("sonar-pro"))
        assertEquals("low", PerplexityClient.resolveEffortLevel("sonar-reasoning"))
        assertEquals("medium", PerplexityClient.resolveEffortLevel("sonar-reasoning-pro"))
        assertEquals("high", PerplexityClient.resolveEffortLevel("sonar-deep-research"))
        assertEquals("medium", PerplexityClient.resolveEffortLevel("medium"))
        assertEquals("fast", PerplexityClient.resolveEffortLevel(""))

        // Explicit provider/model routes via `model` instead of `effort`
        val explicitPayload = client.buildRequestPayload("test", "openai/gpt-5")
        assertNull(explicitPayload["effort"])
        assertEquals("openai/gpt-5", explicitPayload["model"])
    }

    @Test
    fun parsesAgentApiResponsesOutputAndCitations() {
        val client = PerplexityClient()
        val raw = """
            {
              "id": "resp_123",
              "object": "response",
              "status": "completed",
              "output": [
                {
                  "id": "msg_1",
                  "type": "message",
                  "role": "assistant",
                  "content": [
                    {
                      "type": "output_text",
                      "text": "Eastern gray squirrels cache thousands of nuts every autumn [1].",
                      "annotations": [
                        { "url": "https://www.nationalgeographic.com/animals/mammals/facts/squirrels" }
                      ]
                    }
                  ]
                },
                {
                  "id": "srch_1",
                  "type": "search_results",
                  "results": [
                    {
                      "id": "1",
                      "title": "Squirrels | National Geographic",
                      "url": "https://www.nationalgeographic.com/animals/mammals/facts/squirrels"
                    },
                    {
                      "id": "2",
                      "title": "Squirrel Biology",
                      "url": "https://example.org/squirrel-biology"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val formatted = client.parseSuccessResponse(raw)
        assertTrue(formatted != null && formatted.contains("Eastern gray squirrels cache thousands of nuts"))
        assertTrue(formatted!!.contains("Sources:"))
        assertTrue(formatted.contains("[1] https://www.nationalgeographic.com/animals/mammals/facts/squirrels"))
        assertTrue(formatted.contains("[2] https://example.org/squirrel-biology"))
        // Deduplicated URL
        assertFalse(formatted.contains("[3]"))
    }

    @Test
    fun parsesTopLevelOutputTextAndErrorBodies() {
        val client = PerplexityClient()

        val withTopText = """
            {
              "output_text": "Direct summary text.",
              "search_results": [{"url": "https://example.com/a"}]
            }
        """.trimIndent()
        val formatted = client.parseSuccessResponse(withTopText)
        assertTrue(formatted!!.startsWith("Direct summary text."))
        assertTrue(formatted.contains("[1] https://example.com/a"))

        val err1 = """{"error":{"message":"Invalid effort tier"}}"""
        assertEquals("Invalid effort tier", client.extractErrorMessage(err1))

        val err2 = """{"detail":"Unauthorized"}"""
        assertEquals("Unauthorized", client.extractErrorMessage(err2))
    }
}
