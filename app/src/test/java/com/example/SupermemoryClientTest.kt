package com.example

import com.example.security.AppSettings
import com.example.security.DiagnosticRedactor
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.example.tools.SupermemoryClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupermemoryClientTest {

    @Test
    fun defaultsUseIsolatedMamaNamespaceAndStartOff() {
        val defaults = AppSettings()
        assertFalse(defaults.supermemoryEnabled)
        assertEquals("", defaults.supermemoryApiKey)
        assertEquals("darren-sage", defaults.supermemoryContainerTag)
    }

    @Test
    fun buildsAndValidatesV5NamespaceUrls() {
        val searchUrl = SupermemoryClient.buildSearchUrl(namespace = "darren-sage")
        val docUrl = SupermemoryClient.buildDocumentUrl(namespace = "darren-sage")
        assertEquals("https://api.supermemory.ai/ns/darren-sage/search", searchUrl)
        assertEquals("https://api.supermemory.ai/ns/darren-sage/document", docUrl)
        assertTrue(EndpointValidator.validateSupermemoryApiUrl(searchUrl) is UrlValidationResult.Valid)
        assertTrue(EndpointValidator.validateSupermemoryApiUrl(docUrl) is UrlValidationResult.Valid)
    }

    @Test
    fun parsesDirectAndDataWrappedV5SearchResponses() {
        val directJson = """
            {
              "results": [
                { "chunk": "Mama remembers the sunset porch talk.", "similarity": 0.72 },
                { "memory": "Isolated container darren-sage.", "similarity": 0.61 }
              ]
            }
        """.trimIndent()
        val directHits = SupermemoryClient.parseSearchResults(directJson)
        assertEquals(2, directHits.size)
        assertEquals("Mama remembers the sunset porch talk.", directHits[0].content)
        assertEquals(0.72, directHits[0].score ?: 0.0, 0.001)
        assertEquals("Isolated container darren-sage.", directHits[1].content)

        val wrappedJson = """
            {
              "data": {
                "results": [
                  { "content": "Wrapped v5 result", "score": 0.88 }
                ]
              }
            }
        """.trimIndent()
        val wrappedHits = SupermemoryClient.parseSearchResults(wrappedJson)
        assertEquals(1, wrappedHits.size)
        assertEquals("Wrapped v5 result", wrappedHits[0].content)
        assertEquals(0.88, wrappedHits[0].score ?: 0.0, 0.001)
    }

    @Test
    fun diagnosticRedactorRedactsSupermemoryKeys() {
        val safe = DiagnosticRedactor.redactSecrets("Auth failed for sm_live_MAMA1234567890")
        assertFalse(safe.contains("sm_live_MAMA1234567890"))
        assertTrue(safe.contains("[REDACTED]"))
    }
}
