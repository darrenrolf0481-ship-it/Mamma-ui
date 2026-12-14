package com.example

import com.example.security.AppSettings
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.example.security.WebSearchProvider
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

    @Test
    fun buildsAndParsesPerplexitySearchApi() {
        val client = PerplexityClient()
        val payload = client.buildPerplexitySearchApiPayload("NatGeo squirrels")
        assertEquals("NatGeo squirrels", payload["query"])
        assertEquals(6, payload["max_results"])

        val raw = """
            {
              "id": "srch_42",
              "results": [
                {
                  "title": "Squirrels | National Geographic",
                  "url": "https://www.nationalgeographic.com/animals/mammals/facts/squirrels",
                  "snippet": "Tree squirrels live in wooded areas and cache nuts for winter.",
                  "date": "2026-03-10"
                }
              ]
            }
        """.trimIndent()
        val formatted = client.parsePerplexitySearchApiResponse(raw)
        assertTrue(formatted != null && formatted.contains("Squirrels | National Geographic (2026-03-10)"))
        assertTrue(formatted!!.contains("Tree squirrels live in wooded areas"))
        assertTrue(formatted.contains("[1] https://www.nationalgeographic.com/animals/mammals/facts/squirrels"))
    }

    @Test
    fun buildsAndParsesOpenRouterSonarSearch() {
        val client = PerplexityClient()
        assertEquals("perplexity/sonar", PerplexityClient.resolveOpenRouterModel("fast"))
        assertEquals("perplexity/sonar-pro", PerplexityClient.resolveOpenRouterModel("sonar-pro"))
        assertEquals("openai/gpt-4o-mini:online", PerplexityClient.resolveOpenRouterModel("openai/gpt-4o-mini:online"))

        val payload = client.buildOpenRouterPayload("NatGeo article", "fast")
        assertEquals("perplexity/sonar", payload["model"])

        val raw = """
            {
              "choices": [
                {
                  "message": {
                    "content": "Squirrels are agile rodents in the family Sciuridae.",
                    "annotations": [
                      { "url_citation": { "url": "https://www.nationalgeographic.com/animals/mammals/facts/squirrels" } }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()
        val formatted = client.parseOpenRouterResponse(raw)
        assertTrue(formatted != null && formatted.contains("Sciuridae"))
        assertTrue(formatted!!.contains("[1] https://www.nationalgeographic.com/animals/mammals/facts/squirrels"))
    }

    @Test
    fun parsesFreeWebHtmlJsonLdAndDuckDuckGo() {
        val client = PerplexityClient()
        val html = """
            <html>
              <head>
                <title>Squirrels | National Geographic</title>
                <meta property="og:description" content="Learn about eastern gray squirrels." />
                <script type="application/ld+json">
                  {"@type":"Article","headline":"Squirrels Facts","articleBody":"Squirrels bury nuts to survive winter months and rely on spatial memory to retrieve them."}
                </script>
              </head>
              <body><nav>Menu</nav><article><p>Short body.</p></article></body>
            </html>
        """.trimIndent()
        val page = client.parseHtmlPage(html, "https://www.nationalgeographic.com/animals/mammals/facts/squirrels")
        assertTrue(page != null && page.formattedText.contains("Squirrels | National Geographic"))
        assertTrue(page!!.formattedText.contains("spatial memory"))

        val ddgHtml = """
            <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.nationalgeographic.com%2Fanimals%2Fmammals%2Ffacts%2Fsquirrels">Squirrels &amp; Facts</a>
            <a class="result__snippet">Tree squirrels live in forests worldwide.</a>
        """.trimIndent()
        val hits = client.parseDuckDuckGoHtml(ddgHtml)
        assertEquals(1, hits.size)
        assertEquals("Squirrels & Facts", hits[0].title)
        assertEquals("https://www.nationalgeographic.com/animals/mammals/facts/squirrels", hits[0].url)
        assertEquals("Tree squirrels live in forests worldwide.", hits[0].snippet)
    }

    @Test
    fun validatesPublicWebUrlsAndProviderReadiness() {
        assertTrue(EndpointValidator.validatePublicWebUrl("https://www.nationalgeographic.com/animals") is UrlValidationResult.Valid)
        assertTrue(EndpointValidator.validatePublicWebUrl("http://www.nationalgeographic.com/animals") is UrlValidationResult.Invalid)
        assertTrue(EndpointValidator.validatePublicWebUrl("https://127.0.0.1/secret") is UrlValidationResult.Invalid)
        assertTrue(EndpointValidator.validatePublicWebUrl("https://192.168.1.1/admin") is UrlValidationResult.Invalid)
        assertTrue(EndpointValidator.validatePublicWebUrl("https://localhost/test") is UrlValidationResult.Invalid)

        val freeReady = AppSettings(perplexityEnabled = true, webSearchProvider = WebSearchProvider.FREE_WEB)
        assertTrue(freeReady.isWebSearchReady)

        val openRouterReady = AppSettings(
            perplexityEnabled = true,
            webSearchProvider = WebSearchProvider.OPENROUTER_SONAR,
            llmApiKey = "sk-or-v1-testkey",
        )
        assertTrue(openRouterReady.isWebSearchReady)
        assertEquals("sk-or-v1-testkey", openRouterReady.resolveWebSearchApiKey())

        val pplxNeedsKey = AppSettings(
            perplexityEnabled = true,
            webSearchProvider = WebSearchProvider.PERPLEXITY_SEARCH,
            perplexityApiKey = "",
        )
        assertFalse(pplxNeedsKey.isWebSearchReady)
    }
}
