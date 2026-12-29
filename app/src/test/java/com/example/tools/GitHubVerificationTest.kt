package com.example.tools

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GitHubVerificationTest {
    @Test fun pinOnlyExactRepoAndHeader() {
        val id = "a".repeat(40)
        val line = "repo=owner/7-ui ref=main commit=$id path= operation=github_bootstrap"
        assertEquals(id, GitHubReadClient.extractPin("owner/7-ui", line))
        assertNull(GitHubReadClient.extractPin("owner/Mamma-ui", line))
        assertNull(GitHubReadClient.extractPin("owner/7-ui", "error\n$line"))
    }

    @Test fun lineBoundsAreInclusive() {
        assertEquals(1 to 100, GitHubReadClient.lineRange("1:100"))
        assertEquals(501 to 501, GitHubReadClient.lineRange("501:501"))
        for (bad in listOf("0:1", "30:10", "1:101", "bad:2"))
            assertTrue(runCatching { GitHubReadClient.lineRange(bad) }.isFailure)
    }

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

    @Test fun repoUrlNormalizesEmptyAndSlashedRoutes() {
        val repo = "darrenrolf0481-ship-it/7-ui"
        for (route in listOf("", "   ", "/", "///")) {
            assertEquals("https://api.github.com/repos/$repo", GitHubReadClient.repoUrl(repo, route).toString())
        }
        for (route in listOf("commits", "/commits", "commits/", " /commits/ ")) {
            assertEquals(
                "https://api.github.com/repos/$repo/commits?per_page=1",
                GitHubReadClient.repoUrl(repo, route, mapOf("per_page" to "1")).toString(),
            )
        }
        assertEquals(
            "https://api.github.com/repos/$repo/git/trees/abc",
            GitHubReadClient.repoUrl(repo, "/git/trees/abc/").toString(),
        )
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
