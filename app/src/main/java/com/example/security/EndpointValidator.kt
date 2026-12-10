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
     * Validates the optional local Phone Tools loopback base URL.
     * Strictly restricts host to 127.0.0.1 over http:// or https://.
     */
    fun validateLoopbackEndpoint(rawUrl: String): UrlValidationResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return UrlValidationResult.Invalid("Loopback URL cannot be empty.")
        }
        if (trimmed.any { it.isWhitespace() }) {
            return UrlValidationResult.Invalid("Loopback URL must not contain whitespace.")
        }

        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return UrlValidationResult.Invalid("Malformed loopback URL.")
        }

        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()

        if (uri.rawUserInfo != null) {
            return UrlValidationResult.Invalid("Credentials inside URL are not permitted.")
        }
        if (scheme != "http" && scheme != "https") {
            return UrlValidationResult.Invalid("Loopback URL must use http://127.0.0.1 or https://127.0.0.1.")
        }
        if (host != "127.0.0.1") {
            return UrlValidationResult.Invalid("Phone Tools loopback must target 127.0.0.1 only.")
        }
        if (uri.port != -1 && (uri.port < 1 || uri.port > 65535)) {
            return UrlValidationResult.Invalid("Port number is out of range.")
        }

        return UrlValidationResult.Valid(
            normalizedUrl = trimmed.trimEnd('/'),
            isLoopback = true,
        )
    }
}
