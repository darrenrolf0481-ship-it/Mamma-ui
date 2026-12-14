package com.example

import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EndpointValidatorTest {

    @Test
    fun publicWebUrlRejectsPrivateHostsButNotFcFdPrefixedHostnames() {
        // Hostnames merely starting with fc/fd are public names, not IPv6 ULA literals.
        assertTrue(EndpointValidator.validatePublicWebUrl("https://fdroid.org/repo") is UrlValidationResult.Valid)
        assertTrue(EndpointValidator.validatePublicWebUrl("https://fc.example.com/page") is UrlValidationResult.Valid)

        listOf(
            "https://[fd00::1]/page",
            "https://[fc00::1]/page",
            "https://[fe80::1]/page",
            "https://[::1]/page",
            "https://192.168.1.10/page",
            "https://10.0.0.5/page",
            "https://localhost/page",
        ).forEach { url ->
            assertTrue("Expected private-host rejected for $url", EndpointValidator.validatePublicWebUrl(url) is UrlValidationResult.Invalid)
        }
        assertFalse(EndpointValidator.isPrivateOrLocalHost("fdroid.org"))
        assertTrue(EndpointValidator.isPrivateOrLocalHost("fd00::1"))
    }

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
    fun perplexityEndpointStrictlyRequiresApiPerplexityAiHttps() {
        val valid = EndpointValidator.validatePerplexityEndpoint("https://api.perplexity.ai/chat/completions")
        assertTrue(valid is UrlValidationResult.Valid)

        val rejected = listOf(
            "http://api.perplexity.ai/chat/completions",
            "https://evil.example.com/chat/completions",
            "https://api.perplexity.ai.evil.com/chat/completions",
            "http://127.0.0.1:8765/chat/completions",
            "https://user:pass@api.perplexity.ai/chat/completions",
        )
        rejected.forEach { url ->
            val result = EndpointValidator.validatePerplexityEndpoint(url)
            assertTrue("Expected Perplexity invalid for $url", result is UrlValidationResult.Invalid)
        }
    }

    @Test
    fun githubApiUrlRepoAndPathValidationRejectsTraversalAndOtherHosts() {
        assertTrue(
            EndpointValidator.validateGitHubApiUrl("https://api.github.com/repos/octocat/hello-world/contents/README.md")
                is UrlValidationResult.Valid
        )
        listOf(
            "http://api.github.com/repos/octocat/hello-world/contents/README.md",
            "https://github.com/octocat/hello-world",
            "https://raw.githubusercontent.com/octocat/hello-world/main/README.md",
            "https://api.github.com.evil.com/repos/a/b",
        ).forEach { url ->
            assertTrue("Expected GitHub URL invalid for $url", EndpointValidator.validateGitHubApiUrl(url) is UrlValidationResult.Invalid)
        }

        assertTrue(EndpointValidator.validateGitHubRepo("octocat/hello-world") is UrlValidationResult.Valid)
        listOf("", "octocat", "a/b/c", "../secret", "owner/repo?foo=1", "owner/repo name").forEach { repo ->
            assertTrue("Expected invalid repo $repo", EndpointValidator.validateGitHubRepo(repo) is UrlValidationResult.Invalid)
        }

        assertTrue(EndpointValidator.validateGitHubFilePath("") is UrlValidationResult.Valid)
        assertTrue(EndpointValidator.validateGitHubFilePath("docs/README.md") is UrlValidationResult.Valid)
        listOf("../secret", "a/../b", "docs\\file.txt", "README.md?ref=x", "README.md#top").forEach { path ->
            assertTrue("Expected invalid path $path", EndpointValidator.validateGitHubFilePath(path) is UrlValidationResult.Invalid)
        }
    }

    @Test
    fun mcpEndpointAllowsHttpsAndExactLoopbackOnly() {
        assertTrue(EndpointValidator.validateMcpEndpoint("https://mcp.example.com/jsonrpc") is UrlValidationResult.Valid)
        assertTrue(EndpointValidator.validateMcpEndpoint("http://127.0.0.1:8765/mcp") is UrlValidationResult.Valid)

        listOf(
            "",
            "http://mcp.example.com/jsonrpc",
            "http://192.168.1.50:8765/mcp",
            "http://localhost:8765/mcp",
            "stdio://local-server",
            "file:///usr/bin/mcp",
        ).forEach { url ->
            assertTrue("Expected MCP invalid for $url", EndpointValidator.validateMcpEndpoint(url) is UrlValidationResult.Invalid)
        }
    }

    @Test
    fun discordValidationEnforcesGatewayHostApiHostAndSnowflakes() {
        assertTrue(
            EndpointValidator.validateDiscordGatewayUrl("wss://gateway.discord.gg/?v=10&encoding=json")
                is UrlValidationResult.Valid
        )
        listOf(
            "ws://gateway.discord.gg/?v=10&encoding=json",
            "wss://evil.discord.gg/?v=10",
            "https://gateway.discord.gg/",
        ).forEach { url ->
            assertTrue("Expected Discord gateway invalid for $url", EndpointValidator.validateDiscordGatewayUrl(url) is UrlValidationResult.Invalid)
        }

        assertTrue(
            EndpointValidator.validateDiscordApiUrl("https://discord.com/api/v10/channels/500000000000000005/messages")
                is UrlValidationResult.Valid
        )
        listOf(
            "http://discord.com/api/v10/channels/500000000000000005/messages",
            "https://evil.com/api/v10/channels/500000000000000005/messages",
            "https://discord.com/api/v9/channels/500000000000000005/messages",
        ).forEach { url ->
            assertTrue("Expected Discord API invalid for $url", EndpointValidator.validateDiscordApiUrl(url) is UrlValidationResult.Invalid)
        }

        assertTrue(EndpointValidator.isValidDiscordSnowflake("100000000000000001"))
        listOf("", "12345", "abc123456789012345", "100000000000000001/extra").forEach { id ->
            assertTrue("Expected invalid snowflake $id", !EndpointValidator.isValidDiscordSnowflake(id))
        }
    }

    @Test
    fun supermemoryValidationStrictlyRequiresApiSupermemoryAiAndSafeTags() {
        assertTrue(
            EndpointValidator.validateSupermemoryApiUrl("https://api.supermemory.ai/ns/darren-sage/search")
                is UrlValidationResult.Valid
        )
        assertTrue(
            EndpointValidator.validateSupermemoryApiUrl("https://api.supermemory.ai/ns/darren-sage/document")
                is UrlValidationResult.Valid
        )
        listOf(
            "http://api.supermemory.ai/ns/darren-sage/search",
            "https://evil.example.com/ns/darren-sage/search",
            "https://api.supermemory.ai.evil.com/ns/darren-sage/search",
            "http://127.0.0.1:8765/ns/darren-sage/search",
            "https://user:pass@api.supermemory.ai/ns/darren-sage/search",
        ).forEach { url ->
            assertTrue(
                "Expected Supermemory URL invalid for $url",
                EndpointValidator.validateSupermemoryApiUrl(url) is UrlValidationResult.Invalid,
            )
        }

        assertTrue(EndpointValidator.validateSupermemoryTag("darren-sage") is UrlValidationResult.Valid)
        assertTrue(EndpointValidator.validateSupermemoryTag("work_notes-2026.1") is UrlValidationResult.Valid)
        listOf("", "   ", ".", "..", "bad tag", "../escape", "tag?q=1", "a".repeat(65)).forEach { tag ->
            assertTrue(
                "Expected Supermemory tag invalid for $tag",
                EndpointValidator.validateSupermemoryTag(tag) is UrlValidationResult.Invalid,
            )
        }
    }
}
