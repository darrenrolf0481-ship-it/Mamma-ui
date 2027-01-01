package com.example

import com.example.data.CompanionRepository
import com.example.data.local.DocumentContextSummary
import com.example.data.local.MemoryEntity
import com.example.security.AppSettings
import com.example.security.DiagnosticRedactor
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.example.tools.SupermemoryClient
import com.example.tools.SupermemoryHit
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

    @Test
    fun systemPromptUnifiesLocalAndSupermemoryIntoSingleMemoriesSection() {
        val local = listOf(
            MemoryEntity(
                id = "m1",
                title = "Favorite tea",
                body = "Chamomile with honey",
                tags = "preferences",
                pinned = true,
                createdAt = 1L,
                updatedAt = 2L,
            )
        )
        val cloudHits = listOf(
            SupermemoryHit(content = "Chamomile with honey", score = 0.91), // duplicate of local body
            SupermemoryHit(content = "Mama remembers the sunset porch talk.", score = 0.85),
        )
        val docs = listOf(
            DocumentContextSummary(
                id = "doc-12345678",
                fileName = "notes.txt",
                mimeType = "text/plain",
                category = "text",
                byteSize = 512L,
                notes = "",
                tags = "",
                createdAt = 1L,
                updatedAt = 2L,
            )
        )

        val prompt = CompanionRepository.formatSystemContextPrompt(
            currentSettings = AppSettings(
                supermemoryEnabled = true,
                supermemoryApiKey = "sm_test_key_1234",
            ),
            localMemories = local,
            supermemoryHits = cloudHits,
            uploadedDocuments = docs,
            recentJournals = emptyList(),
            supermemoryReady = true,
        )

        assertTrue(prompt.contains("one unified memory"))
        assertTrue(prompt.contains("Your memories:"))
        assertTrue(prompt.contains("Favorite tea [tags: preferences]: Chamomile with honey"))
        assertTrue(prompt.contains("Mama remembers the sunset porch talk."))
        // Must not split Supermemory into a separate "cloud memories" section
        assertFalse(prompt.contains("Recalled Supermemory cloud memories"))
        // Deduplicates exact match with local memory body
        assertEquals(1, Regex("Chamomile with honey").findAll(prompt).count())
        // Unified memories appear together before uploaded documents
        assertTrue(prompt.indexOf("Mama remembers the sunset porch talk.") < prompt.indexOf("Uploaded documents in local Vault"))
    }

    @Test
    fun unifiedMemorySearchIncludesSupermemoryEvenWhenLocalVaultIsEmpty() {
        val result = CompanionRepository.formatUnifiedMemorySearchResults(
            localMatches = emptyList(),
            supermemoryHits = listOf(SupermemoryHit(content = "Porch talk at sunset.", score = 0.88)),
            hasAnyLocalMemories = false,
            supermemoryReady = true,
        )
        assertTrue(result.contains("- Porch talk at sunset."))
        assertFalse(result.contains("No memories stored yet."))

        val emptyWithSupermemory = CompanionRepository.formatUnifiedMemorySearchResults(
            localMatches = emptyList(),
            supermemoryHits = emptyList(),
            hasAnyLocalMemories = false,
            supermemoryReady = true,
        )
        assertEquals("No matching memories found.", emptyWithSupermemory)

        val emptyLocalOnly = CompanionRepository.formatUnifiedMemorySearchResults(
            localMatches = emptyList(),
            supermemoryHits = emptyList(),
            hasAnyLocalMemories = false,
            supermemoryReady = false,
        )
        assertEquals("No memories stored yet.", emptyLocalOnly)
    }

    @Test
    fun documentIdHelpersProduceStableCallerDefinedIds() {
        assertEquals("mama-mem-abc-123", SupermemoryClient.memoryDocumentId("abc-123"))
        assertEquals("mama-journal-2026-01-15", SupermemoryClient.journalDocumentId("2026-01-15"))
    }

    @Test
    fun deleteRequestSerializesIdsArray() {
        val moshi = com.squareup.moshi.Moshi.Builder().build()
        val adapter = moshi.adapter(com.example.tools.SupermemoryDeleteRequest::class.java)
        val json = adapter.toJson(com.example.tools.SupermemoryDeleteRequest(ids = listOf("mama-mem-1", "mama-journal-2026-01-15")))
        assertTrue(json.contains("\"ids\":[\"mama-mem-1\",\"mama-journal-2026-01-15\"]"))
    }

    @Test
    fun mirroredMemoryFormatDeduplicatesCleanlyAgainstLocalVault() {
        val formatted = CompanionRepository.formatMemoryForSupermemory(
            title = "Coffee order",
            body = "Oat milk cortado",
            tags = "preferences, drinks, preferences",
        )
        assertEquals("Coffee order [tags: preferences, drinks]: Oat milk cortado", formatted)

        val local = listOf(
            MemoryEntity(
                id = "m-coffee",
                title = "Coffee order",
                body = "Oat milk cortado",
                tags = "preferences, drinks",
                pinned = false,
                createdAt = 1L,
                updatedAt = 2L,
            )
        )
        val prompt = CompanionRepository.formatSystemContextPrompt(
            currentSettings = AppSettings(supermemoryEnabled = true, supermemoryApiKey = "sm_test_key_1234"),
            localMemories = local,
            supermemoryHits = listOf(SupermemoryHit(content = formatted, score = 0.99)),
            uploadedDocuments = emptyList(),
            recentJournals = emptyList(),
            supermemoryReady = true,
        )
        assertEquals(1, Regex("Oat milk cortado").findAll(prompt).count())
    }
}
