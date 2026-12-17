package com.example.security

import java.net.URI

sealed class UrlValidationResult {
    data class Valid(val normalizedUrl: String, val isLoopback: Boolean) : UrlValidationResult()
    data class Invalid(val reason: String) : UrlValidationResult()
}

object EndpointValidator {

    /**
     * Validates the user-configured LLM endpoint.
     * Allows:
     * - https:// with a valid host
     * - http:// ONLY when the host is strictly 127.0.0.1 (optional port)
     * Rejects all other schemes, non-loopback http:// URLs, userinfo credentials in URLs,
     * whitespace, and malformed URIs.
     */
    fun validateLlmEndpoint(rawUrl: String): UrlValidationResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return UrlValidationResult.Invalid("Endpoint URL cannot be empty.")
        }
        if (trimmed.any { it.isWhitespace() }) {
            return UrlValidationResult.Invalid("Endpoint URL must not contain whitespace.")
        }

        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return UrlValidationResult.Invalid("Malformed URL.")
        }

        val scheme = uri.scheme?.lowercase()
            ?: return UrlValidationResult.Invalid("URL must include https:// scheme.")
        val host = uri.host?.lowercase()
            ?: return UrlValidationResult.Invalid("URL must include a valid host.")

        if (uri.rawUserInfo != null) {
            return UrlValidationResult.Invalid("Credentials inside URL are not permitted.")
        }
        if (uri.fragment != null) {
            return UrlValidationResult.Invalid("URL fragments are not permitted.")
        }
        if (uri.port != -1 && (uri.port < 1 || uri.port > 65535)) {
            return UrlValidationResult.Invalid("Port number is out of range.")
        }

        val isExactLoopback = host == "127.0.0.1"

        return when (scheme) {
            "https" -> UrlValidationResult.Valid(normalizedUrl = trimmed, isLoopback = isExactLoopback)
            "http" -> {
                if (isExactLoopback) {
                    UrlValidationResult.Valid(normalizedUrl = trimmed, isLoopback = true)
                } else {
                    UrlValidationResult.Invalid("Cleartext http:// is rejected except for 127.0.0.1.")
                }
            }
            else -> UrlValidationResult.Invalid("Only https:// (or http://127.0.0.1 loopback) is allowed.")
        }
    }

    /**
     * Validates Perplexity web search URL. Strictly requires https://api.perplexity.ai.
     */
    fun validatePerplexityEndpoint(rawUrl: String): UrlValidationResult {
        val base = validateLlmEndpoint(rawUrl)
        if (base !is UrlValidationResult.Valid) return base
        val uri = URI(base.normalizedUrl)
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if (scheme != "https" || host != "api.perplexity.ai") {
            return UrlValidationResult.Invalid("Perplexity endpoint must use https://api.perplexity.ai only.")
        }
        return base
    }

    /**
     * Validates OpenRouter API URL. Strictly requires https://openrouter.ai.
     */
    fun validateOpenRouterEndpoint(rawUrl: String): UrlValidationResult {
        val base = validateLlmEndpoint(rawUrl)
        if (base !is UrlValidationResult.Valid) return base
        val uri = URI(base.normalizedUrl)
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if (scheme != "https" || host != "openrouter.ai") {
            return UrlValidationResult.Invalid("OpenRouter endpoint must use https://openrouter.ai only.")
        }
        return base
    }

    /**
     * Validates a public web URL for direct read-only HTTPS page fetching (Free Web provider).
     * Strictly enforces https:// and rejects loopback, private RFC1918, link-local, and local domains.
     */
    fun validatePublicWebUrl(rawUrl: String): UrlValidationResult {
        val base = validateLlmEndpoint(rawUrl)
        if (base !is UrlValidationResult.Valid) return base
        val uri = URI(base.normalizedUrl)
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()?.trimEnd('.')
            ?: return UrlValidationResult.Invalid("URL must include a valid host.")
        if (scheme != "https") {
            return UrlValidationResult.Invalid("Public web fetch requires https://.")
        }
        if (isPrivateOrLocalHost(host)) {
            return UrlValidationResult.Invalid("Private or local addresses are not allowed for web fetch.")
        }
        return base
    }

    internal fun isPrivateOrLocalHost(rawHost: String): Boolean {
        val host = rawHost.lowercase().trim().removePrefix("[").removeSuffix("]").trimEnd('.')
        if (host.isEmpty()) return true
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) {
            return true
        }
        // IPv6 ULA/link-local checks must only apply to IPv6 literals (hosts containing ':').
        // Applying the fc/fd prefix test to hostnames would wrongly block public domains
        // such as fdroid.org or fc* name hosts.
        val isIpv6Literal = ':' in host
        if (host == "::1" || host == "::" || host.startsWith("fe80:") ||
            (isIpv6Literal && (host.startsWith("fc") || host.startsWith("fd")))
        ) {
            return true
        }
        if (isIpv6Literal && host.startsWith("::ffff:")) {
            val mapped = host.removePrefix("::ffff:")
            if (mapped.isNotEmpty() && isPrivateOrLocalHost(mapped)) return true
        }
        // Reject single-integer / hex / octal non-standard IP literals (e.g. 2130706433, 0x7f000001, 0177.0.0.1)
        if (host.all { it.isDigit() } || host.startsWith("0x")) {
            return true
        }
        val ipv4Parts = host.split('.')
        if (ipv4Parts.size == 4 && ipv4Parts.all { part ->
                part.isNotEmpty() && (part.all { it.isDigit() } || part.startsWith("0x"))
            }
        ) {
            if (ipv4Parts.any { it.startsWith("0x") || (it.length > 1 && it.startsWith("0")) }) {
                return true
            }
            if (ipv4Parts.all { it.toIntOrNull() in 0..255 }) {
                val a = ipv4Parts[0].toInt()
                val b = ipv4Parts[1].toInt()
                if (a == 0 || a == 10 || a == 127) return true
                if (a == 169 && b == 254) return true
                if (a == 172 && b in 16..31) return true
                if (a == 192 && b == 168) return true
                if (a == 100 && b in 64..127) return true
            }
        }
        return false
    }

    /**
     * Validates GitHub REST API URL. Strictly requires https://api.github.com.
     */
    fun validateGitHubApiUrl(rawUrl: String): UrlValidationResult {
        val base = validateLlmEndpoint(rawUrl)
        if (base !is UrlValidationResult.Valid) return base
        val uri = URI(base.normalizedUrl)
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if (scheme != "https" || host != "api.github.com") {
            return UrlValidationResult.Invalid("GitHub requests must target https://api.github.com only.")
        }
        return base
    }

    private val GITHUB_SEGMENT_REGEX = Regex("^[A-Za-z0-9._-]+$")

    /**
     * Validates an optional GitHub repository identifier in strict "owner/repo" format.
     */
    fun validateGitHubRepo(rawRepo: String): UrlValidationResult {
        val trimmed = rawRepo.trim().trim('/')
        val parts = trimmed.split('/')
        if (parts.size != 2 || parts.any { it.isEmpty() || it == "." || it == ".." || !GITHUB_SEGMENT_REGEX.matches(it) }) {
            return UrlValidationResult.Invalid("Repository must be in 'owner/repo' format.")
        }
        return UrlValidationResult.Valid(
            normalizedUrl = "${parts[0]}/${parts[1]}",
            isLoopback = false,
        )
    }

    /**
     * Validates a relative repository path for GitHub contents read requests.
     * Prevents path traversal (".."), query/fragment injection, and control characters.
     */
    fun validateGitHubFilePath(rawPath: String): UrlValidationResult {
        val trimmed = rawPath.trim().trim('/')
        if (trimmed.isEmpty()) {
            return UrlValidationResult.Valid(normalizedUrl = "", isLoopback = false)
        }
        if (trimmed.contains('\\') || trimmed.contains('?') || trimmed.contains('#') || trimmed.any { it.code < 32 }) {
            return UrlValidationResult.Invalid("Repository path contains illegal characters.")
        }
        val segments = trimmed.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) {
            return UrlValidationResult.Invalid("Repository path must not contain traversal segments.")
        }
        return UrlValidationResult.Valid(
            normalizedUrl = segments.joinToString("/"),
            isLoopback = false,
        )
    }

    /**
     * Validates an optional HTTP JSON-RPC MCP server endpoint using the same strict
     * HTTPS-or-127.0.0.1 rules as LLM endpoints.
     */
    fun validateMcpEndpoint(rawUrl: String): UrlValidationResult = validateLlmEndpoint(rawUrl)

    private val SUPERMEMORY_TAG_REGEX = Regex("^[A-Za-z0-9._-]{1,64}$")

    /**
     * Validates Supermemory REST API URLs. Strictly requires https://api.supermemory.ai.
     */
    fun validateSupermemoryApiUrl(rawUrl: String): UrlValidationResult {
        val base = validateLlmEndpoint(rawUrl)
        if (base !is UrlValidationResult.Valid) return base
        val uri = URI(base.normalizedUrl)
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if (scheme != "https" || host != "api.supermemory.ai") {
            return UrlValidationResult.Invalid("Supermemory requests must target https://api.supermemory.ai only.")
        }
        return base
    }

    /**
     * Validates an optional Supermemory container tag / namespace (1–64 safe characters).
     */
    fun validateSupermemoryTag(rawTag: String): UrlValidationResult {
        val trimmed = rawTag.trim()
        if (trimmed.isEmpty()) {
            return UrlValidationResult.Invalid("Supermemory container tag cannot be empty.")
        }
        if (trimmed == "." || trimmed == ".." || !SUPERMEMORY_TAG_REGEX.matches(trimmed)) {
            return UrlValidationResult.Invalid(
                "Supermemory tag must be 1–64 letters, digits, '.', '_', or '-'."
            )
        }
        return UrlValidationResult.Valid(normalizedUrl = trimmed, isLoopback = false)
    }

    private val DISCORD_SNOWFLAKE_REGEX = Regex("^[0-9]{15,22}$")

    /**
     * Validates a Discord numeric snowflake ID (user ID, bot ID, or channel ID).
     */
    fun isValidDiscordSnowflake(rawId: String): Boolean =
        DISCORD_SNOWFLAKE_REGEX.matches(rawId.trim())

    /**
     * Validates the Discord Gateway WebSocket URL (strictly wss://gateway.discord.gg).
     */
    fun validateDiscordGatewayUrl(rawUrl: String): UrlValidationResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) {
            return UrlValidationResult.Invalid("Invalid Discord Gateway URL.")
        }
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return UrlValidationResult.Invalid("Malformed Discord Gateway URL.")
        }
        if (uri.rawUserInfo != null || uri.fragment != null) {
            return UrlValidationResult.Invalid("Unsafe Discord Gateway URL.")
        }
        if (uri.scheme?.lowercase() != "wss" || uri.host?.lowercase() != "gateway.discord.gg") {
            return UrlValidationResult.Invalid("Discord Gateway must target wss://gateway.discord.gg only.")
        }
        return UrlValidationResult.Valid(normalizedUrl = trimmed, isLoopback = false)
    }

    /**
     * Validates Discord REST API URLs (strictly https://discord.com/api/v10/...).
     */
    fun validateDiscordApiUrl(rawUrl: String): UrlValidationResult {
        val base = validateLlmEndpoint(rawUrl)
        if (base !is UrlValidationResult.Valid) return base
        val uri = URI(base.normalizedUrl)
        if (uri.scheme?.lowercase() != "https" || uri.host?.lowercase() != "discord.com") {
            return UrlValidationResult.Invalid("Discord REST API must target https://discord.com only.")
        }
        if (!(uri.path ?: "").startsWith("/api/v10/")) {
            return UrlValidationResult.Invalid("Discord REST API path must stay under /api/v10/.")
        }
        return base
    }
}
