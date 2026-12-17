package com.example.tools

import com.example.data.network.MAX_API_RESPONSE_BYTES
import com.example.data.network.readStringBounded
import com.example.security.AppSettings
import com.example.security.DiagnosticRedactor
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit

@JsonClass(generateAdapter = true)
internal data class GitHubContentItem(
    val name: String? = null,
    val path: String? = null,
    val type: String? = null,
    val size: Long? = null,
    val content: String? = null,
    val encoding: String? = null,
)

@JsonClass(generateAdapter = true)
internal data class GitHubErrorResponse(
    val message: String? = null,
)

/**
 * Strictly read-only GitHub REST API client restricted exclusively to `https://api.github.com`.
 * Supports listing directory contents and reading UTF-8 text files only — never uploads memories,
 * journals, or writes to remote repositories. Zero logging interceptors and no redirects.
 */
class GitHubReadClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val moshi = Moshi.Builder().build()
    private val itemAdapter = moshi.adapter(GitHubContentItem::class.java)
    private val listAdapter = moshi.adapter<List<GitHubContentItem>>(
        Types.newParameterizedType(List::class.java, GitHubContentItem::class.java)
    )
    private val errorAdapter = moshi.adapter(GitHubErrorResponse::class.java)

    suspend fun listFiles(
        ownerRepo: String,
        path: String = "",
        ref: String? = null,
        pat: String = "",
    ): Result<String> = withContext(Dispatchers.IO) {
        val urlResult = buildContentsUrl(ownerRepo = ownerRepo, path = path, ref = ref)
        if (urlResult.isFailure) {
            return@withContext Result.failure(urlResult.exceptionOrNull() ?: IllegalStateException("Invalid GitHub contents URL."))
        }

        val request = buildGetRequest(url = urlResult.getOrThrow(), pat = pat)
        try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.readStringBounded(MAX_API_RESPONSE_BYTES, "GitHub").orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException(formatGitHubError(response.code, rawBody)))
                }

                val trimmed = rawBody.trim()
                if (trimmed.startsWith("[")) {
                    val items = try {
                        listAdapter.fromJson(trimmed).orEmpty()
                    } catch (_: Exception) {
                        emptyList()
                    }
                    if (items.isEmpty()) {
                        return@withContext Result.success("Directory is empty.")
                    }
                    val lines = items.take(MAX_LIST_ITEMS).map { item ->
                        val kind = item.type ?: "file"
                        val sizePart = item.size?.let { " (${it} B)" } ?: ""
                        "- [$kind] ${item.path ?: item.name ?: "?"}$sizePart"
                    }
                    val suffix = if (items.size > MAX_LIST_ITEMS) {
                        "\n… (${items.size - MAX_LIST_ITEMS} more entries omitted)"
                    } else {
                        ""
                    }
                    Result.success(lines.joinToString("\n") + suffix)
                } else {
                    val single = try {
                        itemAdapter.fromJson(trimmed)
                    } catch (_: Exception) {
                        null
                    }
                    if (single != null) {
                        Result.success("- [${single.type ?: "file"}] ${single.path ?: single.name ?: "?"} (${single.size ?: 0} B)")
                    } else {
                        Result.failure(IOException("Unexpected GitHub contents response."))
                    }
                }
            }
        } catch (_: IOException) {
            Result.failure(IOException("GitHub read request failed. Check network connection."))
        } catch (_: Exception) {
            Result.failure(IOException("Unexpected error while reading GitHub repository."))
        }
    }

    suspend fun getFile(
        ownerRepo: String,
        path: String,
        ref: String? = null,
        pat: String = "",
    ): Result<String> = withContext(Dispatchers.IO) {
        if (path.trim().trim('/').isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("File path is required for github_get_file."))
        }
        val urlResult = buildContentsUrl(ownerRepo = ownerRepo, path = path, ref = ref)
        if (urlResult.isFailure) {
            return@withContext Result.failure(urlResult.exceptionOrNull() ?: IllegalStateException("Invalid GitHub contents URL."))
        }

        val request = buildGetRequest(url = urlResult.getOrThrow(), pat = pat)
        try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.readStringBounded(MAX_API_RESPONSE_BYTES, "GitHub").orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException(formatGitHubError(response.code, rawBody)))
                }

                val item = try {
                    itemAdapter.fromJson(rawBody)
                } catch (_: Exception) {
                    null
                } ?: return@withContext Result.failure(IOException("Path is not a readable file."))

                if (item.type != null && item.type != "file") {
                    return@withContext Result.failure(
                        IllegalArgumentException("Path '${item.path ?: path}' is a ${item.type}, not a file.")
                    )
                }
                val encoded = item.content
                    ?: return@withContext Result.failure(IOException("File content unavailable (file may be too large)."))

                val decodedText = if (item.encoding.equals("base64", ignoreCase = true)) {
                    val bytes = Base64.getMimeDecoder().decode(encoded)
                    String(bytes, Charsets.UTF_8)
                } else {
                    encoded
                }

                val clamped = if (decodedText.length > MAX_FILE_CHARS) {
                    "${decodedText.take(MAX_FILE_CHARS)}\n… [truncated at $MAX_FILE_CHARS chars]"
                } else {
                    decodedText
                }
                Result.success("File: ${item.path ?: path}\n$clamped")
            }
        } catch (_: IOException) {
            Result.failure(IOException("GitHub file read failed. Check network connection."))
        } catch (_: Exception) {
            Result.failure(IOException("Unexpected error while reading GitHub file."))
        }
    }

    private fun buildContentsUrl(
        ownerRepo: String,
        path: String,
        ref: String?,
    ): Result<String> {
        val repoCheck = EndpointValidator.validateGitHubRepo(ownerRepo)
        if (repoCheck !is UrlValidationResult.Valid) {
            return Result.failure(IllegalArgumentException((repoCheck as UrlValidationResult.Invalid).reason))
        }
        val pathCheck = EndpointValidator.validateGitHubFilePath(path)
        if (pathCheck !is UrlValidationResult.Valid) {
            return Result.failure(IllegalArgumentException((pathCheck as UrlValidationResult.Invalid).reason))
        }

        val (owner, repo) = repoCheck.normalizedUrl.split('/')
        val baseUrl = AppSettings.GITHUB_API_BASE_URL.toHttpUrlOrNull()
            ?: return Result.failure(IllegalStateException("Invalid GitHub API base URL."))

        val builder = baseUrl.newBuilder()
            .addPathSegment("repos")
            .addPathSegment(owner)
            .addPathSegment(repo)
            .addPathSegment("contents")

        if (pathCheck.normalizedUrl.isNotEmpty()) {
            pathCheck.normalizedUrl.split('/').forEach { segment ->
                builder.addPathSegment(segment)
            }
        }

        val cleanRef = ref?.trim().orEmpty()
        if (cleanRef.isNotEmpty()) {
            if (!REF_REGEX.matches(cleanRef)) {
                return Result.failure(IllegalArgumentException("Invalid Git ref."))
            }
            builder.addQueryParameter("ref", cleanRef)
        }

        val finalUrl = builder.build().toString()
        val apiCheck = EndpointValidator.validateGitHubApiUrl(finalUrl)
        if (apiCheck !is UrlValidationResult.Valid) {
            return Result.failure(IllegalArgumentException((apiCheck as UrlValidationResult.Invalid).reason))
        }
        return Result.success(apiCheck.normalizedUrl)
    }

    private fun buildGetRequest(url: String, pat: String): Request {
        val builder = Request.Builder()
            .url(url)
            .addHeader("Accept", "application/vnd.github+json")
            .addHeader("X-GitHub-Api-Version", "2022-11-28")
            .addHeader("User-Agent", "ADHD-Android-Client")
            .get()
        val trimmedPat = pat.trim()
        if (trimmedPat.isNotEmpty()) {
            builder.addHeader("Authorization", "Bearer $trimmedPat")
        }
        return builder.build()
    }

    private fun formatGitHubError(code: Int, rawBody: String): String {
        val msg = try {
            errorAdapter.fromJson(rawBody)?.message
        } catch (_: Exception) {
            null
        }
        val safeDetail = msg?.let { DiagnosticRedactor.redactSecrets(it).take(140) } ?: "HTTP $code"
        return "GitHub error: $safeDetail"
    }

    companion object {
        private const val MAX_LIST_ITEMS = 100
        private const val MAX_FILE_CHARS = 100_000
        private val REF_REGEX = Regex("^[A-Za-z0-9._/\\-]{1,120}$")
    }
}
