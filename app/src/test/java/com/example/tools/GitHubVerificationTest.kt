package com.example.tools

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GitHubVerificationTest {
    @Test fun entireFileBeyondOldCapWithUnicodeBoundary() {
        val original = "x".repeat(11999) + "🐦" + "\nline".repeat(21000) + "final marker"
        val joined = StringBuilder()
        var offset = 0
        while (true) {
            val page = GitHubReadClient.filePage(original, offset)
            val body = page.substringAfter('\n')
            assertFalse(body.last().isHighSurrogate())
            joined.append(body)
            val next = Regex("nextOffset=([0-9]+)").find(page.substringBefore('\n')) ?: break
            offset = next.groupValues[1].toInt()
            assertEquals(joined.length, offset)
        }
        assertEquals(original, joined.toString())
    }

    @Test fun partialTreeIsNeverPresentedAsComplete() {
        val rows = List(125) { "path-$it" }
        assertTrue(GitHubReadClient.page(rows, 0, false).contains("nextOffset=60"))
        assertTrue(GitHubReadClient.page(rows, 60, false).contains("nextOffset=120"))
        assertTrue(GitHubReadClient.page(rows, 120, true).contains("PARTIAL"))
        assertTrue(GitHubReadClient.page(emptyList(), 0, true).contains("unknown"))
        assertTrue(runCatching { GitHubReadClient.page(rows, 126, false) }.isFailure)
    }

    @Test fun invalidReadsFailBeforeNetwork() = runBlocking {
        val client = GitHubReadClient()
        for ((op, path, ref) in listOf(
            Triple("github_update_file", "file", "main"),
            Triple("github_get_file", "../other", "main"),
            Triple("github_get_file", "file", "main?token=bad"),
            Triple("github_compare", "", "main"),
        )) {
            val result = client.inspect(op, "owner/repo", path, ref, "test-secret")
            val message = result.exceptionOrNull()?.message.orEmpty()
            assertTrue(message.contains("UNVERIFIED"))
            assertFalse(message.contains("test-secret"))
            assertFalse(message.contains("Network, decoding"))
        }
    }
}
