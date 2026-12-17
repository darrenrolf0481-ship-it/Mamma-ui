package com.example.tools

import com.example.data.network.MAX_API_RESPONSE_BYTES
import com.example.data.network.readStringBounded
import com.example.security.AppSettings
import com.example.security.DiagnosticRedactor
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.example.security.WebSearchProvider
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Multi-provider OkHttp client for live web search and public HTTPS URL lookup.
 *
 * Supported providers:
 * - [WebSearchProvider.FREE_WEB]: Direct public HTTPS page fetch + DuckDuckGo search (no API key).
 * - [WebSearchProvider.OPENROUTER_SONAR]: `https://openrouter.ai/api/v1/chat/completions` (`perplexity/sonar`).
 * - [WebSearchProvider.PERPLEXITY_SEARCH]: `https://api.perplexity.ai/search` (raw ranked snippets).
 * - [WebSearchProvider.PERPLEXITY_AGENT]: `https://api.perplexity.ai/v1/responses` (Agent API, paid credits).
 *
 * Zero logging interceptors, no automatic redirects, and strict host validation on every call.
 */
class PerplexityClient(
    private val endpointUrl: String = AppSettings.DEFAULT_PERPLEXITY_ENDPOINT,
    private val client: OkHttpClient = defaultHttpClient(),
) {
    private val moshi = Moshi.Builder().build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    )
    private val anyAdapter = moshi.adapter(Any::class.java)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun search(
        query: String,
        apiKey: String,
        model: String = AppSettings.DEFAULT_PERPLEXITY_MODEL,
    ): Result<String> = search(
        query = query,
        provider = WebSearchProvider.PERPLEXITY_AGENT,
        apiKey = apiKey,
        model = model,
    )

    suspend fun search(
        query: String,
        provider: WebSearchProvider,
        apiKey: String,
        model: String = AppSettings.DEFAULT_PERPLEXITY_MODEL,
    ): Result<String> = withContext(Dispatchers.IO) {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Search query cannot be empty."))
        }
        when (provider) {
            WebSearchProvider.FREE_WEB -> searchFreeWeb(trimmedQuery)
            WebSearchProvider.OPENROUTER_SONAR -> searchOpenRouterSonar(trimmedQuery, apiKey, model)
            WebSearchProvider.PERPLEXITY_SEARCH -> searchPerplexitySearchApi(trimmedQuery, apiKey)
            WebSearchProvider.PERPLEXITY_AGENT -> searchPerplexityAgentApi(trimmedQuery, apiKey, model)
        }
    }

    private fun searchPerplexityAgentApi(
        trimmedQuery: String,
        apiKey: String,
        model: String,
    ): Result<String> {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return Result.failure(IllegalStateException("Perplexity API key is not configured."))
        }
        val validation = EndpointValidator.validatePerplexityEndpoint(endpointUrl)
        if (validation !is UrlValidationResult.Valid) {
            return Result.failure(
                IllegalArgumentException((validation as UrlValidationResult.Invalid).reason)
            )
        }

        val payloadMap = buildRequestPayload(query = trimmedQuery, modelOrEffort = model)
        val payload = mapAdapter.toJson(payloadMap)

        val request = Request.Builder()
            .url(validation.normalizedUrl)
            .addHeader("Authorization", "Bearer $trimmedKey")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .post(payload.toRequestBody(jsonMediaType))
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.readStringBounded(MAX_API_RESPONSE_BYTES, "Web search").orEmpty()
                if (!response.isSuccessful) {
                    val errorDetail = extractErrorMessage(rawBody)
                    val safeDetail = errorDetail
                        ?.let { DiagnosticRedactor.redactSecrets(it).take(220) }
                        ?: "HTTP ${response.code}"
                    return Result.failure(IOException("Perplexity Agent error: $safeDetail"))
                }

                val formatted = parseSuccessResponse(rawBody)
                    ?: return Result.failure(IOException("Perplexity returned an empty response."))
                Result.success(formatted)
            }
        } catch (_: IOException) {
            Result.failure(IOException("Perplexity request failed. Check network connection."))
        } catch (_: Exception) {
            Result.failure(IOException("Unexpected error during Perplexity search."))
        }
    }

    private fun searchPerplexitySearchApi(
        trimmedQuery: String,
        apiKey: String,
    ): Result<String> {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return Result.failure(IllegalStateException("Perplexity API key is not configured."))
        }
        val validation = EndpointValidator.validatePerplexityEndpoint(AppSettings.PERPLEXITY_SEARCH_ENDPOINT)
        if (validation !is UrlValidationResult.Valid) {
            return Result.failure(
                IllegalArgumentException((validation as UrlValidationResult.Invalid).reason)
            )
        }

        val payloadMap = buildPerplexitySearchApiPayload(trimmedQuery)
        val payload = mapAdapter.toJson(payloadMap)

        val request = Request.Builder()
            .url(validation.normalizedUrl)
            .addHeader("Authorization", "Bearer $trimmedKey")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .post(payload.toRequestBody(jsonMediaType))
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.readStringBounded(MAX_API_RESPONSE_BYTES, "Web search").orEmpty()
                if (!response.isSuccessful) {
                    val errorDetail = extractErrorMessage(rawBody)
                    val safeDetail = errorDetail
                        ?.let { DiagnosticRedactor.redactSecrets(it).take(220) }
                        ?: "HTTP ${response.code}"
                    return Result.failure(IOException("Perplexity Search API error: $safeDetail"))
                }

                val formatted = parsePerplexitySearchApiResponse(rawBody)
                    ?: return Result.failure(IOException("Perplexity Search API returned no results."))
                Result.success(formatted)
            }
        } catch (_: IOException) {
            Result.failure(IOException("Perplexity Search API request failed. Check network connection."))
        } catch (_: Exception) {
            Result.failure(IOException("Unexpected error during Perplexity Search API lookup."))
        }
    }

    private fun searchOpenRouterSonar(
        trimmedQuery: String,
        apiKey: String,
        model: String,
    ): Result<String> {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return Result.failure(
                IllegalStateException("OpenRouter API key is not configured (set your LLM key or a Web Search key).")
            )
        }
        val validation = EndpointValidator.validateOpenRouterEndpoint(AppSettings.OPENROUTER_CHAT_ENDPOINT)
        if (validation !is UrlValidationResult.Valid) {
            return Result.failure(
                IllegalArgumentException((validation as UrlValidationResult.Invalid).reason)
            )
        }

        val payloadMap = buildOpenRouterPayload(trimmedQuery, model)
        val payload = mapAdapter.toJson(payloadMap)

        val request = Request.Builder()
            .url(validation.normalizedUrl)
            .addHeader("Authorization", "Bearer $trimmedKey")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .addHeader("HTTP-Referer", "https://github.com")
            .addHeader("X-Title", "Mamma Companion")
            .post(payload.toRequestBody(jsonMediaType))
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.readStringBounded(MAX_API_RESPONSE_BYTES, "Web search").orEmpty()
                if (!response.isSuccessful) {
                    val errorDetail = extractErrorMessage(rawBody)
                    val safeDetail = errorDetail
                        ?.let { DiagnosticRedactor.redactSecrets(it).take(220) }
                        ?: "HTTP ${response.code}"
                    return Result.failure(IOException("OpenRouter web search error: $safeDetail"))
                }

                val formatted = parseOpenRouterResponse(rawBody)
                    ?: return Result.failure(IOException("OpenRouter web search returned an empty response."))
                Result.success(formatted)
            }
        } catch (_: IOException) {
            Result.failure(IOException("OpenRouter web search request failed. Check network connection."))
        } catch (_: Exception) {
            Result.failure(IOException("Unexpected error during OpenRouter web search."))
        }
    }

    private fun searchFreeWeb(trimmedQuery: String): Result<String> {
        val urls = extractHttpsUrls(trimmedQuery)
        val sections = mutableListOf<String>()
        val citations = LinkedHashSet<String>()
        var fetchedSubstantialPage = false
        var lastUrlError: String? = null

        val primaryUrl = urls.firstOrNull()
        if (primaryUrl != null) {
            val pageResult = fetchPublicWebPage(primaryUrl)
            pageResult.fold(
                onSuccess = { page ->
                    citations += page.finalUrl
                    sections += page.formattedText
                    if (page.bodyLength >= MIN_SUBSTANTIAL_PAGE_CHARS) {
                        fetchedSubstantialPage = true
                    }
                },
                onFailure = { err ->
                    lastUrlError = err.message
                },
            )
        }

        val shouldRunDdgSearch = primaryUrl == null || !fetchedSubstantialPage || urls.isEmpty()
        if (shouldRunDdgSearch) {
            val ddgQuery = if (primaryUrl != null) {
                buildSearchQueryFromUrl(primaryUrl, trimmedQuery)
            } else {
                trimmedQuery
            }
            val ddgResults = queryDuckDuckGo(ddgQuery)
            if (ddgResults.isNotEmpty()) {
                val formattedSearch = buildString {
                    if (sections.isNotEmpty()) {
                        appendLine("Related web search results:")
                    }
                    ddgResults.take(MAX_CITATIONS).forEachIndexed { idx, hit ->
                        appendLine("${idx + 1}. ${hit.title}")
                        if (hit.snippet.isNotBlank()) {
                            appendLine("   ${hit.snippet}")
                        }
                        if (hit.url.isNotBlank()) {
                            appendLine("   ${hit.url}")
                            citations += hit.url
                        }
                    }
                }.trim()
                if (formattedSearch.isNotEmpty()) {
                    sections += formattedSearch
                }
            }
        }

        if (sections.isEmpty()) {
            val reason = lastUrlError?.takeIf { it.isNotBlank() }
                ?: "No results returned from Free Web search."
            return Result.failure(IOException(reason))
        }

        val combined = buildString {
            append(sections.joinToString("\n\n").take(MAX_RESULT_CHARS))
            val topCitations = citations.take(MAX_CITATIONS)
            if (topCitations.isNotEmpty()) {
                appendLine()
                appendLine()
                appendLine("Sources:")
                topCitations.forEachIndexed { idx, url ->
                    appendLine("[${idx + 1}] $url")
                }
            }
        }.trim()

        return Result.success(combined)
    }

    internal data class FetchedPage(
        val finalUrl: String,
        val formattedText: String,
        val bodyLength: Int,
    )

    internal data class WebSearchHit(
        val title: String,
        val url: String,
        val snippet: String,
    )

    private fun fetchPublicWebPage(rawUrl: String): Result<FetchedPage> {
        var currentUrl = rawUrl
        for (hop in 0..MAX_REDIRECT_HOPS) {
            val validation = EndpointValidator.validatePublicWebUrl(currentUrl)
            if (validation !is UrlValidationResult.Valid) {
                return Result.failure(
                    IllegalArgumentException((validation as UrlValidationResult.Invalid).reason)
                )
            }
            val host = URI(validation.normalizedUrl).host.orEmpty()
            if (!isPublicResolvableHost(host)) {
                return Result.failure(IllegalArgumentException("Blocked non-public destination host."))
            }

            val req = Request.Builder()
                .url(validation.normalizedUrl)
                .header("User-Agent", FREE_WEB_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build()

            try {
                client.newCall(req).execute().use { res ->
                    if (res.code in 300..399) {
                        val location = res.header("Location")?.trim().orEmpty()
                        if (location.isEmpty() || hop == MAX_REDIRECT_HOPS) {
                            return Result.failure(IOException("Too many redirects fetching page."))
                        }
                        currentUrl = runCatching {
                            URI(validation.normalizedUrl).resolve(location).toString()
                        }.getOrNull() ?: return Result.failure(IOException("Invalid redirect target."))
                        return@use
                    }

                    val bodyBytes = readLimitedBytes(res.body, MAX_HTML_BYTES)
                    val html = String(bodyBytes, StandardCharsets.UTF_8)
                    if (!res.isSuccessful) {
                        return Result.failure(IOException("Direct page fetch returned HTTP ${res.code}."))
                    }
                    val extracted = parseHtmlPage(html, validation.normalizedUrl)
                    return if (extracted != null) {
                        Result.success(extracted)
                    } else {
                        Result.failure(IOException("Page returned no readable text."))
                    }
                }
            } catch (_: IOException) {
                return Result.failure(IOException("Failed to fetch public web page."))
            } catch (_: Exception) {
                return Result.failure(IOException("Unexpected error fetching public web page."))
            }
        }
        return Result.failure(IOException("Failed to fetch public web page."))
    }

    private fun isPublicResolvableHost(host: String): Boolean {
        if (EndpointValidator.isPrivateOrLocalHost(host)) return false
        return try {
            val addresses = InetAddress.getAllByName(host)
            addresses.isNotEmpty() && addresses.none { addr ->
                addr.isLoopbackAddress ||
                    addr.isAnyLocalAddress ||
                    addr.isLinkLocalAddress ||
                    addr.isSiteLocalAddress ||
                    addr.isMulticastAddress
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun readLimitedBytes(body: okhttp3.ResponseBody?, maxBytes: Int): ByteArray {
        val stream = body?.byteStream() ?: return ByteArray(0)
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var remaining = maxBytes
        stream.use { input ->
            while (remaining > 0) {
                val read = input.read(buf, 0, minOf(buf.size, remaining))
                if (read <= 0) break
                out.write(buf, 0, read)
                remaining -= read
            }
        }
        return out.toByteArray()
    }

    private fun queryDuckDuckGo(query: String): List<WebSearchHit> {
        val encoded = URLEncoder.encode(query.take(300), "UTF-8")

        // 1. DuckDuckGo HTML endpoint
        val htmlHits = fetchTextFromAllowedHost(
            url = "https://html.duckduckgo.com/html/?q=$encoded",
            expectedHost = "html.duckduckgo.com",
        )?.let { parseDuckDuckGoHtml(it) }.orEmpty()
        if (htmlHits.isNotEmpty()) return htmlHits

        // 2. DuckDuckGo Lite fallback
        val liteHits = fetchTextFromAllowedHost(
            url = "https://lite.duckduckgo.com/lite/?q=$encoded",
            expectedHost = "lite.duckduckgo.com",
        )?.let { parseDuckDuckGoLite(it) }.orEmpty()
        if (liteHits.isNotEmpty()) return liteHits

        // 3. DuckDuckGo Instant Answer API fallback
        val iaHits = fetchTextFromAllowedHost(
            url = "https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1",
            expectedHost = "api.duckduckgo.com",
        )?.let { parseDuckDuckGoInstantAnswer(it) }.orEmpty()
        return iaHits
    }

    private fun fetchTextFromAllowedHost(url: String, expectedHost: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() != "https" || uri.host?.lowercase() != expectedHost) return null
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", FREE_WEB_USER_AGENT)
            .header("Accept", "text/html,application/json;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .get()
            .build()
        return try {
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return null
                String(readLimitedBytes(res.body, MAX_HTML_BYTES), StandardCharsets.UTF_8)
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun parseHtmlPage(html: String, url: String): FetchedPage? {
        if (html.isBlank()) return null

        val title = decodeHtmlEntities(
            extractMetaContent(html, "property", "og:title")
                ?: TITLE_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty()
        ).trim()

        val description = decodeHtmlEntities(
            extractMetaContent(html, "property", "og:description")
                ?: extractMetaContent(html, "name", "description")
                ?: ""
        ).trim()

        val jsonLd = extractJsonLdArticleText(html)

        val primaryContainer = ARTICLE_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?.takeIf { stripHtmlToText(it).length >= 200 }
            ?: MAIN_REGEX.find(html)?.groupValues?.getOrNull(1)
                ?.takeIf { stripHtmlToText(it).length >= 200 }
            ?: BODY_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?: html

        val bodyText = stripHtmlToText(primaryContainer)
        val bestBody = when {
            jsonLd.articleBody.length > bodyText.length -> jsonLd.articleBody
            jsonLd.articleBody.isNotBlank() && bodyText.length < 300 -> jsonLd.articleBody
            else -> bodyText
        }

        val effectiveTitle = title.ifBlank { jsonLd.headline }
        val effectiveDesc = description.ifBlank { jsonLd.description }

        if (effectiveTitle.isBlank() && effectiveDesc.isBlank() && bestBody.isBlank()) {
            return null
        }

        val formatted = buildString {
            if (effectiveTitle.isNotBlank()) appendLine("Title: $effectiveTitle")
            appendLine("URL: $url")
            if (effectiveDesc.isNotBlank()) {
                appendLine("Summary: $effectiveDesc")
            }
            if (bestBody.isNotBlank()) {
                appendLine()
                append(bestBody.take(MAX_PAGE_TEXT_CHARS))
            }
        }.trim()

        return FetchedPage(
            finalUrl = url,
            formattedText = formatted,
            bodyLength = bestBody.length,
        )
    }

    internal data class JsonLdExtract(
        val headline: String = "",
        val description: String = "",
        val articleBody: String = "",
    )

    internal fun extractJsonLdArticleText(html: String): JsonLdExtract {
        var headline = ""
        var description = ""
        var articleBody = ""

        JSON_LD_REGEX.findAll(html).forEach { match ->
            val rawJson = match.groupValues.getOrNull(1)?.trim().orEmpty()
            if (rawJson.isEmpty()) return@forEach
            val parsed = runCatching { anyAdapter.fromJson(rawJson) }.getOrNull() ?: return@forEach
            val nodes = collectJsonMaps(parsed)
            nodes.forEach { node ->
                if (headline.isBlank()) {
                    headline = (node["headline"] as? String ?: node["name"] as? String).orEmpty().trim()
                }
                if (description.isBlank()) {
                    description = (node["description"] as? String).orEmpty().trim()
                }
                val body = (node["articleBody"] as? String ?: node["text"] as? String).orEmpty().trim()
                if (body.length > articleBody.length) {
                    articleBody = body
                }
            }
        }
        return JsonLdExtract(
            headline = decodeHtmlEntities(headline),
            description = decodeHtmlEntities(description),
            articleBody = decodeHtmlEntities(articleBody),
        )
    }

    private fun collectJsonMaps(node: Any?): List<Map<*, *>> {
        val result = mutableListOf<Map<*, *>>()
        when (node) {
            is Map<*, *> -> {
                result += node
                val graph = node["@graph"]
                if (graph != null) result += collectJsonMaps(graph)
                val mainEntity = node["mainEntity"]
                if (mainEntity != null) result += collectJsonMaps(mainEntity)
            }
            is List<*> -> node.forEach { result += collectJsonMaps(it) }
        }
        return result
    }

    internal fun parseDuckDuckGoHtml(html: String): List<WebSearchHit> {
        if (html.isBlank()) return emptyList()
        val links = DDG_HTML_LINK_REGEX.findAll(html).toList()
        val snippets = DDG_HTML_SNIPPET_REGEX.findAll(html).toList()
        val hits = mutableListOf<WebSearchHit>()
        links.forEachIndexed { idx, linkMatch ->
            val rawHref = decodeHtmlEntities(linkMatch.groupValues[1])
            val url = unwrapDuckDuckGoUrl(rawHref)
            val title = stripHtmlToText(linkMatch.groupValues[2])
            val snippetMatch = snippets.getOrNull(idx)
            val rawSnippet = snippetMatch?.groupValues?.getOrNull(1).orEmpty()
                .ifBlank { snippetMatch?.groupValues?.getOrNull(2).orEmpty() }
            val snippet = stripHtmlToText(rawSnippet)
            if (title.isNotBlank() && url.startsWith("http")) {
                hits += WebSearchHit(title = title, url = url, snippet = snippet)
            }
        }
        return hits
    }

    internal fun parseDuckDuckGoLite(html: String): List<WebSearchHit> {
        if (html.isBlank()) return emptyList()
        val links = DDG_LITE_LINK_REGEX.findAll(html).toList()
        val snippets = DDG_LITE_SNIPPET_REGEX.findAll(html).toList()
        val hits = mutableListOf<WebSearchHit>()
        links.forEachIndexed { idx, linkMatch ->
            val rawHref = decodeHtmlEntities(linkMatch.groupValues[1])
            val url = unwrapDuckDuckGoUrl(rawHref)
            val title = stripHtmlToText(linkMatch.groupValues[2])
            val snippetMatch = snippets.getOrNull(idx)
            val rawSnippet = snippetMatch?.groupValues?.getOrNull(1).orEmpty()
                .ifBlank { snippetMatch?.groupValues?.getOrNull(2).orEmpty() }
            val snippet = stripHtmlToText(rawSnippet)
            if (title.isNotBlank() && url.startsWith("http")) {
                hits += WebSearchHit(title = title, url = url, snippet = snippet)
            }
        }
        return hits
    }

    internal fun parseDuckDuckGoInstantAnswer(rawJson: String): List<WebSearchHit> {
        if (rawJson.isBlank()) return emptyList()
        val parsed = runCatching { mapAdapter.fromJson(rawJson) }.getOrNull() ?: return emptyList()
        val hits = mutableListOf<WebSearchHit>()

        val abstractText = (parsed["AbstractText"] as? String)?.trim().orEmpty()
        val abstractUrl = (parsed["AbstractURL"] as? String)?.trim().orEmpty()
        val heading = (parsed["Heading"] as? String)?.trim().orEmpty()
        if (abstractText.isNotBlank()) {
            hits += WebSearchHit(
                title = heading.ifBlank { "Summary" },
                url = abstractUrl,
                snippet = abstractText,
            )
        }

        val related = parsed["RelatedTopics"] as? List<*>
        related?.forEach { itemAny ->
            val item = itemAny as? Map<*, *> ?: return@forEach
            val text = (item["Text"] as? String)?.trim().orEmpty()
            val url = (item["FirstURL"] as? String)?.trim().orEmpty()
            if (text.isNotBlank() && url.isNotBlank()) {
                hits += WebSearchHit(title = text.take(90), url = url, snippet = text)
            }
            (item["Topics"] as? List<*>)?.forEach { subAny ->
                val sub = subAny as? Map<*, *> ?: return@forEach
                val subText = (sub["Text"] as? String)?.trim().orEmpty()
                val subUrl = (sub["FirstURL"] as? String)?.trim().orEmpty()
                if (subText.isNotBlank() && subUrl.isNotBlank()) {
                    hits += WebSearchHit(title = subText.take(90), url = subUrl, snippet = subText)
                }
            }
        }
        return hits.take(MAX_CITATIONS)
    }

    internal fun buildPerplexitySearchApiPayload(query: String): Map<String, Any?> = mapOf(
        "query" to query.take(MAX_QUERY_CHARS),
        "max_results" to MAX_CITATIONS,
    )

    internal fun parsePerplexitySearchApiResponse(rawBody: String): String? {
        if (rawBody.isBlank()) return null
        val parsed = runCatching { mapAdapter.fromJson(rawBody) }.getOrNull() ?: return null
        val results = parsed["results"] as? List<*> ?: return null
        if (results.isEmpty()) return null

        val citations = LinkedHashSet<String>()
        val formattedEntries = mutableListOf<String>()

        results.take(MAX_CITATIONS).forEachIndexed { idx, itemAny ->
            val item = itemAny as? Map<*, *> ?: return@forEachIndexed
            val title = (item["title"] as? String)?.trim().orEmpty()
            val url = (item["url"] as? String)?.trim().orEmpty()
            val snippet = (item["snippet"] as? String)?.trim().orEmpty()
            val date = (item["date"] as? String)?.trim().orEmpty()
            if (url.isNotEmpty()) citations += url
            if (title.isEmpty() && snippet.isEmpty()) return@forEachIndexed

            val entry = buildString {
                val datePart = if (date.isNotEmpty()) " ($date)" else ""
                appendLine("${idx + 1}. ${title.ifBlank { url }}$datePart")
                if (snippet.isNotEmpty()) appendLine(snippet.take(1200))
                if (url.isNotEmpty()) append("URL: $url")
            }.trim()
            formattedEntries += entry
        }

        if (formattedEntries.isEmpty()) return null

        return buildString {
            append(formattedEntries.joinToString("\n\n").take(MAX_RESULT_CHARS))
            if (citations.isNotEmpty()) {
                appendLine()
                appendLine()
                appendLine("Sources:")
                citations.take(MAX_CITATIONS).forEachIndexed { idx, url ->
                    appendLine("[${idx + 1}] $url")
                }
            }
        }.trim()
    }

    internal fun buildOpenRouterPayload(query: String, modelOrEffort: String): Map<String, Any?> = mapOf(
        "model" to resolveOpenRouterModel(modelOrEffort),
        "messages" to listOf(
            mapOf(
                "role" to "system",
                "content" to "Be concise, factual, and cite sources when answering web search or URL lookups.",
            ),
            mapOf(
                "role" to "user",
                "content" to query.take(MAX_QUERY_CHARS),
            ),
        ),
    )

    internal fun parseOpenRouterResponse(rawBody: String): String? {
        if (rawBody.isBlank()) return null
        val parsed = runCatching { mapAdapter.fromJson(rawBody) }.getOrNull() ?: return null

        val choices = parsed["choices"] as? List<*>
        val firstChoice = choices?.firstOrNull() as? Map<*, *>
        val message = firstChoice?.get("message") as? Map<*, *>
        val content = (message?.get("content") as? String)?.trim().orEmpty()
        if (content.isEmpty()) return null

        val citations = LinkedHashSet<String>()
        (parsed["citations"] as? List<*>)?.forEach { cAny ->
            (cAny as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let { citations += it }
        }
        (parsed["search_results"] as? List<*>)?.forEach { rAny ->
            ((rAny as? Map<*, *>)?.get("url") as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let { citations += it }
        }
        (message?.get("annotations") as? List<*>)?.forEach { annAny ->
            val ann = annAny as? Map<*, *> ?: return@forEach
            (ann["url"] as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let { citations += it }
            ((ann["url_citation"] as? Map<*, *>)?.get("url") as? String)?.trim()
                ?.takeIf { it.isNotEmpty() }?.let { citations += it }
        }

        val topCitations = citations.take(MAX_CITATIONS)
        return buildString {
            append(content.take(MAX_RESULT_CHARS))
            if (topCitations.isNotEmpty()) {
                appendLine()
                appendLine()
                appendLine("Sources:")
                topCitations.forEachIndexed { idx, url ->
                    appendLine("[${idx + 1}] $url")
                }
            }
        }.trim()
    }

    internal fun buildRequestPayload(query: String, modelOrEffort: String): Map<String, Any?> {
        val cleaned = modelOrEffort.trim()
        val effort = resolveEffortLevel(cleaned)
        return buildMap {
            if (effort != null) {
                put("effort", effort)
            } else {
                // Explicit provider/model identifier (e.g. "openai/gpt-5", "anthropic/claude-...")
                put("model", cleaned)
            }
            put("input", query.take(MAX_QUERY_CHARS))
            put(
                "tools",
                listOf(
                    mapOf("type" to "web_search"),
                    mapOf("type" to "fetch_url"),
                ),
            )
        }
    }

    internal fun extractErrorMessage(rawBody: String): String? {
        if (rawBody.isBlank()) return null
        val parsed = try {
            mapAdapter.fromJson(rawBody)
        } catch (_: Exception) {
            null
        } ?: return null

        val errObj = parsed["error"]
        val fromError = when (errObj) {
            is Map<*, *> -> errObj["message"]?.toString()?.trim()
            is String -> errObj.trim()
            else -> null
        }
        if (!fromError.isNullOrEmpty()) return fromError

        val detail = parsed["detail"]?.toString()?.trim()
        if (!detail.isNullOrEmpty()) return detail

        val message = parsed["message"]?.toString()?.trim()
        if (!message.isNullOrEmpty()) return message

        return null
    }

    internal fun parseSuccessResponse(rawBody: String): String? {
        if (rawBody.isBlank()) return null
        val parsed = try {
            mapAdapter.fromJson(rawBody)
        } catch (_: Exception) {
            null
        } ?: return null

        val textChunks = mutableListOf<String>()
        val citationUrls = LinkedHashSet<String>()

        // 1. Top-level output_text (OpenAI Responses / Perplexity Agent API convenience field)
        val topOutputText = (parsed["output_text"] as? String)?.trim().orEmpty()
        if (topOutputText.isNotEmpty()) {
            textChunks += topOutputText
        }

        // 2. Structured `output` array (messages + search_results + annotations)
        val outputItems = parsed["output"] as? List<*>
        outputItems?.forEach { itemAny ->
            val item = itemAny as? Map<*, *> ?: return@forEach
            val type = item["type"]?.toString()?.lowercase().orEmpty()

            // Message content blocks
            val contentList = item["content"] as? List<*>
            contentList?.forEach { partAny ->
                val part = partAny as? Map<*, *> ?: return@forEach
                if (topOutputText.isEmpty()) {
                    val partText = (part["text"] as? String)?.trim().orEmpty()
                    if (partText.isNotEmpty()) {
                        textChunks += partText
                    }
                }
                val annotations = part["annotations"] as? List<*>
                annotations?.forEach { annAny ->
                    val ann = annAny as? Map<*, *> ?: return@forEach
                    val directUrl = (ann["url"] as? String)?.trim().orEmpty()
                    if (directUrl.isNotEmpty()) citationUrls += directUrl
                    val nestedUrl = ((ann["url_citation"] as? Map<*, *>)?.get("url") as? String)?.trim().orEmpty()
                    if (nestedUrl.isNotEmpty()) citationUrls += nestedUrl
                }
            }

            // Search / fetch result items
            if (type == "search_results" || item["results"] is List<*>) {
                val results = item["results"] as? List<*>
                results?.forEach { resAny ->
                    val res = resAny as? Map<*, *> ?: return@forEach
                    val url = (res["url"] as? String)?.trim().orEmpty()
                    if (url.isNotEmpty()) citationUrls += url
                }
            }
            val directItemUrl = (item["url"] as? String)?.trim().orEmpty()
            if (directItemUrl.isNotEmpty()) citationUrls += directItemUrl
        }

        // 3. Top-level `search_results` or legacy `citations`
        (parsed["search_results"] as? List<*>)?.forEach { resAny ->
            val url = ((resAny as? Map<*, *>)?.get("url") as? String)?.trim().orEmpty()
            if (url.isNotEmpty()) citationUrls += url
        }
        (parsed["citations"] as? List<*>)?.forEach { citAny ->
            val url = (citAny as? String)?.trim().orEmpty()
            if (url.isNotEmpty()) citationUrls += url
        }

        // 4. Legacy fallback (`choices[0].message.content`)
        if (textChunks.isEmpty()) {
            val choices = parsed["choices"] as? List<*>
            val firstChoice = choices?.firstOrNull() as? Map<*, *>
            val msg = firstChoice?.get("message") as? Map<*, *>
            val legacyContent = (msg?.get("content") as? String)?.trim().orEmpty()
            if (legacyContent.isNotEmpty()) {
                textChunks += legacyContent
            }
        }

        val answer = textChunks.joinToString("\n\n").trim()
        if (answer.isEmpty()) return null

        val citations = citationUrls.take(MAX_CITATIONS)
        return buildString {
            append(answer.take(MAX_RESULT_CHARS))
            if (citations.isNotEmpty()) {
                appendLine()
                appendLine()
                appendLine("Sources:")
                citations.forEachIndexed { index, url ->
                    appendLine("[${index + 1}] $url")
                }
            }
        }.trim()
    }

    companion object {
        private const val MAX_QUERY_CHARS = 1500
        private const val MAX_RESULT_CHARS = 8000
        private const val MAX_PAGE_TEXT_CHARS = 5500
        private const val MAX_HTML_BYTES = 512 * 1024
        private const val MAX_CITATIONS = 6
        private const val MAX_REDIRECT_HOPS = 3
        private const val MIN_SUBSTANTIAL_PAGE_CHARS = 350
        private const val FREE_WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val VALID_EFFORT_LEVELS = setOf("fast", "low", "medium", "high", "xhigh", "ultra")
        private val HTTPS_URL_REGEX = Regex("""https://[^\s<>"')\]}]+""")
        private val TITLE_REGEX = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val ARTICLE_REGEX = Regex("""<article\b[^>]*>(.*?)</article>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val MAIN_REGEX = Regex("""<main\b[^>]*>(.*?)</main>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val BODY_REGEX = Regex("""<body\b[^>]*>(.*?)</body>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val JSON_LD_REGEX = Regex(
            """<script[^>]*type\s*=\s*["']application/ld\+json["'][^>]*>(.*?)</script>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val NOISE_BLOCK_REGEX = Regex(
            """<(script|style|noscript|svg|nav|footer|header|aside|iframe)\b[^>]*>.*?</\1>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val HTML_COMMENT_REGEX = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
        private val BLOCK_BREAK_REGEX = Regex("""</?(p|div|br|li|h[1-6]|tr|section|article|blockquote)[^>]*>""", RegexOption.IGNORE_CASE)
        private val ANY_TAG_REGEX = Regex("""<[^>]+>""")
        private val NUMERIC_ENTITY_REGEX = Regex("""&#(\d+);""")
        private val HEX_ENTITY_REGEX = Regex("""&#x([0-9a-fA-F]+);""")
        private val DDG_HTML_LINK_REGEX = Regex(
            """<a[^>]*class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val DDG_HTML_SNIPPET_REGEX = Regex(
            """<a[^>]*class="[^"]*result__snippet[^"]*"[^>]*>(.*?)</a>|<div[^>]*class="[^"]*result__snippet[^"]*"[^>]*>(.*?)</div>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val DDG_LITE_LINK_REGEX = Regex(
            """<a[^>]*class=['"]result-link['"][^>]*href=['"]([^'"]+)['"][^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val DDG_LITE_SNIPPET_REGEX = Regex(
            """<td[^>]*class=['"]result-snippet['"][^>]*>(.*?)</td>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        /**
         * Maps blank, effort-tier, or legacy Sonar model identifiers to an Agent API effort level.
         * Returns `null` when the caller supplied an explicit `provider/model` string.
         */
        fun resolveEffortLevel(rawModelOrEffort: String): String? {
            val normalized = rawModelOrEffort.trim().lowercase()
            if (normalized.isEmpty()) return "fast"
            if (normalized in VALID_EFFORT_LEVELS) return normalized
            return when (normalized) {
                "sonar", "perplexity/sonar", "fast-search" -> "fast"
                "sonar-pro", "perplexity/sonar-pro", "sonar-reasoning", "pro-search" -> "low"
                "sonar-reasoning-pro", "advanced-deep-search" -> "medium"
                "sonar-deep-research", "deep-research" -> "high"
                else -> if (normalized.contains("/")) null else "fast"
            }
        }

        /**
         * Maps blank, effort-tier, or Sonar shorthand identifiers to an OpenRouter model slug.
         */
        fun resolveOpenRouterModel(rawModelOrEffort: String): String {
            val cleaned = rawModelOrEffort.trim()
            val normalized = cleaned.lowercase()
            if (normalized.isEmpty()) return AppSettings.DEFAULT_OPENROUTER_SEARCH_MODEL
            if (cleaned.contains("/")) return cleaned
            return when (normalized) {
                "fast", "sonar", "fast-search" -> "perplexity/sonar"
                "low", "sonar-pro", "sonar-reasoning", "pro-search" -> "perplexity/sonar-pro"
                "medium", "sonar-reasoning-pro", "advanced-deep-search" -> "perplexity/sonar-reasoning-pro"
                "high", "xhigh", "ultra", "sonar-deep-research", "deep-research" -> "perplexity/sonar-deep-research"
                else -> AppSettings.DEFAULT_OPENROUTER_SEARCH_MODEL
            }
        }

        internal fun extractHttpsUrls(text: String): List<String> =
            HTTPS_URL_REGEX.findAll(text)
                .map { it.value.trimEnd('.', ',', ';', ':', '!', '?') }
                .distinct()
                .toList()

        internal fun buildSearchQueryFromUrl(url: String, originalQuery: String): String {
            val remainder = originalQuery.replace(url, " ").trim()
            val uri = runCatching { URI(url) }.getOrNull()
            val host = uri?.host?.removePrefix("www.").orEmpty()
            val slugWords = uri?.path.orEmpty()
                .split('/', '-', '_', '.')
                .map { it.trim() }
                .filter { it.length >= 2 && it.lowercase() !in setOf("html", "htm", "php", "amp", "article", "articles") }
                .take(10)
                .joinToString(" ")
            return listOf(host, slugWords, remainder)
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .ifBlank { url }
        }

        internal fun unwrapDuckDuckGoUrl(rawHref: String): String {
            val cleaned = rawHref.trim()
            val normalized = when {
                cleaned.startsWith("//") -> "https:$cleaned"
                cleaned.startsWith("/") -> "https://duckduckgo.com$cleaned"
                else -> cleaned
            }
            val uddgMatch = Regex("""[?&]uddg=([^&]+)""").find(normalized)
            if (uddgMatch != null) {
                val decoded = runCatching {
                    URLDecoder.decode(uddgMatch.groupValues[1], "UTF-8")
                }.getOrNull()
                if (!decoded.isNullOrBlank()) return decoded
            }
            return normalized
        }

        internal fun extractMetaContent(html: String, attrName: String, attrValue: String): String? {
            val escaped = Regex.escape(attrValue)
            val pattern1 = Regex(
                """<meta[^>]*\b$attrName\s*=\s*["']$escaped["'][^>]*\bcontent\s*=\s*["']([^"']+)["']""",
                RegexOption.IGNORE_CASE,
            )
            pattern1.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { return it }
            val pattern2 = Regex(
                """<meta[^>]*\bcontent\s*=\s*["']([^"']+)["'][^>]*\b$attrName\s*=\s*["']$escaped["']""",
                RegexOption.IGNORE_CASE,
            )
            return pattern2.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
        }

        internal fun stripHtmlToText(html: String): String {
            val withoutNoise = html
                .replace(HTML_COMMENT_REGEX, " ")
                .replace(NOISE_BLOCK_REGEX, " ")
                .replace(BLOCK_BREAK_REGEX, "\n")
                .replace(ANY_TAG_REGEX, " ")
            val decoded = decodeHtmlEntities(withoutNoise)
            return decoded
                .lines()
                .map { it.replace(Regex("""[ \t\r]+"""), " ").trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
        }

        internal fun decodeHtmlEntities(input: String): String {
            if (!input.contains('&')) return input
            var out = input
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&nbsp;", " ")
                .replace("&mdash;", "—")
                .replace("&ndash;", "–")
                .replace("&rsquo;", "’")
                .replace("&lsquo;", "‘")
                .replace("&rdquo;", "”")
                .replace("&ldquo;", "“")
            out = NUMERIC_ENTITY_REGEX.replace(out) { m ->
                m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
            }
            out = HEX_ENTITY_REGEX.replace(out) { m ->
                m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value
            }
            return out
        }
    }
}
