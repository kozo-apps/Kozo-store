package com.kozo.gitstore.data.remote

import com.kozo.gitstore.data.remote.model.GitHubReleaseDto
import com.kozo.gitstore.data.remote.model.GitHubRepoDto
import com.kozo.gitstore.data.remote.model.GitHubUserDto
import com.kozo.gitstore.data.remote.model.ReleaseMetaDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class RateLimitInfo(
    val limit: Int? = null,
    val remaining: Int? = null,
    val resetEpochSeconds: Long? = null
)

sealed class ApiResult<out T> {
    data class Success<T>(
        val data: T,
        val fromCache304: Boolean = false,
        val rateLimit: RateLimitInfo? = null
    ) : ApiResult<T>()

    data class NotFound(val message: String) : ApiResult<Nothing>()

    data class RateLimited(
        val resetEpochSeconds: Long?,
        val message: String,
        val rateLimit: RateLimitInfo? = null
    ) : ApiResult<Nothing>()

    data class Error(
        val code: Int? = null,
        val message: String
    ) : ApiResult<Nothing>()
}

class GitHubApiClient(
    private val httpClient: OkHttpClient,
    private val cacheStore: HttpCacheStore,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val json: Json = defaultJson()
) {
    suspend fun validateUser(username: String, pat: String?): ApiResult<GitHubUserDto> {
        val clean = username.trim()
        if (clean.isEmpty()) {
            return ApiResult.Error(message = "GitHub username cannot be empty.")
        }
        val encoded = URLEncoder.encode(clean, StandardCharsets.UTF_8.name())
        val url = "${baseUrl.trimEnd('/')}/users/$encoded"
        // Validate live (bypass ETag so username validity & PAT status are checked directly)
        return executeGet(
            url = url,
            pat = pat,
            deserializer = GitHubUserDto.serializer(),
            useEtagCache = false
        ).let { result ->
            when (result) {
                is PageResult.Success -> ApiResult.Success(
                    data = result.data,
                    fromCache304 = result.fromCache304,
                    rateLimit = result.rateLimit
                )
                is PageResult.NotFound -> ApiResult.NotFound("GitHub user \"$clean\" was not found.")
                is PageResult.RateLimited -> ApiResult.RateLimited(
                    resetEpochSeconds = result.resetEpochSeconds,
                    message = result.message,
                    rateLimit = result.rateLimit
                )
                is PageResult.Error -> ApiResult.Error(result.code, result.message)
            }
        }
    }

    suspend fun fetchUserRepos(username: String, pat: String?): ApiResult<List<GitHubRepoDto>> {
        val encoded = URLEncoder.encode(username.trim(), StandardCharsets.UTF_8.name())
        var nextUrl: String? = "${baseUrl.trimEnd('/')}/users/$encoded/repos?per_page=100"
        val allRepos = mutableListOf<GitHubRepoDto>()
        var allFrom304 = true
        var latestRateLimit: RateLimitInfo? = null
        var pageCount = 0

        while (nextUrl != null && pageCount < MAX_PAGES) {
            pageCount++
            when (
                val page = executeGet(
                    url = nextUrl,
                    pat = pat,
                    deserializer = ListSerializer(GitHubRepoDto.serializer()),
                    useEtagCache = true
                )
            ) {
                is PageResult.Success -> {
                    allRepos.addAll(page.data)
                    if (!page.fromCache304) allFrom304 = false
                    if (page.rateLimit != null) latestRateLimit = page.rateLimit
                    nextUrl = page.nextPageUrl
                }
                is PageResult.NotFound -> return ApiResult.NotFound("GitHub user \"$username\" not found.")
                is PageResult.RateLimited -> return ApiResult.RateLimited(
                    resetEpochSeconds = page.resetEpochSeconds,
                    message = page.message,
                    rateLimit = page.rateLimit
                )
                is PageResult.Error -> return ApiResult.Error(page.code, page.message)
            }
        }

        return ApiResult.Success(
            data = allRepos,
            fromCache304 = allFrom304 && pageCount > 0,
            rateLimit = latestRateLimit
        )
    }

    suspend fun fetchReleases(
        owner: String,
        repo: String,
        pat: String?
    ): ApiResult<List<GitHubReleaseDto>> {
        val encodedOwner = URLEncoder.encode(owner, StandardCharsets.UTF_8.name())
        val encodedRepo = URLEncoder.encode(repo, StandardCharsets.UTF_8.name())
        val url = "${baseUrl.trimEnd('/')}/repos/$encodedOwner/$encodedRepo/releases?per_page=15"
        return when (
            val page = executeGet(
                url = url,
                pat = pat,
                deserializer = ListSerializer(GitHubReleaseDto.serializer()),
                useEtagCache = true
            )
        ) {
            is PageResult.Success -> ApiResult.Success(
                data = page.data,
                fromCache304 = page.fromCache304,
                rateLimit = page.rateLimit
            )
            is PageResult.NotFound -> ApiResult.NotFound("No releases found for $owner/$repo.")
            is PageResult.RateLimited -> ApiResult.RateLimited(
                resetEpochSeconds = page.resetEpochSeconds,
                message = page.message,
                rateLimit = page.rateLimit
            )
            is PageResult.Error -> ApiResult.Error(page.code, page.message)
        }
    }

    suspend fun fetchReleaseMeta(metaUrl: String, pat: String?): ReleaseMetaDto? {
        return when (
            val page = executeGet(
                url = metaUrl,
                pat = pat,
                deserializer = ReleaseMetaDto.serializer(),
                useEtagCache = true,
                acceptHeader = "application/json"
            )
        ) {
            is PageResult.Success -> page.data
            else -> null
        }
    }

    private sealed class PageResult<out T> {
        data class Success<T>(
            val data: T,
            val nextPageUrl: String?,
            val fromCache304: Boolean,
            val rateLimit: RateLimitInfo?
        ) : PageResult<T>()

        data class NotFound(val message: String) : PageResult<Nothing>()
        data class RateLimited(
            val resetEpochSeconds: Long?,
            val message: String,
            val rateLimit: RateLimitInfo?
        ) : PageResult<Nothing>()

        data class Error(val code: Int? = null, val message: String) : PageResult<Nothing>()
    }

    private suspend fun <T> executeGet(
        url: String,
        pat: String?,
        deserializer: DeserializationStrategy<T>,
        useEtagCache: Boolean,
        acceptHeader: String = GITHUB_ACCEPT_HEADER
    ): PageResult<T> = withContext(Dispatchers.IO) {
        val cached = if (useEtagCache) cacheStore.get(url) else null
        val requestBuilder = Request.Builder()
            .url(url)
            .header("Accept", acceptHeader)
            .header("User-Agent", USER_AGENT)
            .header("X-GitHub-Api-Version", "2022-11-28")

        if (!pat.isNullOrBlank()) {
            requestBuilder.header("Authorization", "Bearer ${pat.trim()}")
        }
        if (useEtagCache && !cached?.etag.isNullOrBlank()) {
            requestBuilder.header("If-None-Match", cached!!.etag!!)
        }

        try {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                val rateLimit = parseRateLimit(response)
                when (response.code) {
                    304 -> {
                        if (cached != null) {
                            val parsed = runCatching {
                                json.decodeFromString(deserializer, cached.bodyJson)
                            }.getOrNull()
                            if (parsed != null) {
                                return@withContext PageResult.Success(
                                    data = parsed,
                                    nextPageUrl = cached.nextPageUrl,
                                    fromCache304 = true,
                                    rateLimit = rateLimit
                                )
                            }
                        }
                        PageResult.Error(304, "Received 304 Not Modified without valid local cache.")
                    }

                    in 200..299 -> {
                        val bodyStr = response.body?.string().orEmpty()
                        val nextUrl = LinkHeaderParser.parseNextUrl(response.header("Link"))
                        val etag = response.header("ETag")
                        val parsed = try {
                            json.decodeFromString(deserializer, bodyStr)
                        } catch (e: Exception) {
                            return@withContext PageResult.Error(
                                code = response.code,
                                message = "Failed to parse GitHub API response: ${e.message}"
                            )
                        }
                        if (useEtagCache && !etag.isNullOrBlank()) {
                            cacheStore.put(
                                CachedHttpResponse(
                                    url = url,
                                    etag = etag,
                                    bodyJson = bodyStr,
                                    nextPageUrl = nextUrl,
                                    updatedAtMs = System.currentTimeMillis()
                                )
                            )
                        }
                        PageResult.Success(
                            data = parsed,
                            nextPageUrl = nextUrl,
                            fromCache304 = false,
                            rateLimit = rateLimit
                        )
                    }

                    401 -> PageResult.Error(
                        code = 401,
                        message = "GitHub authentication failed (401). Check your Personal Access Token in Settings."
                    )

                    404 -> PageResult.NotFound("Resource not found (404).")

                    403, 429 -> {
                        val errorBody = response.body?.string().orEmpty()
                        val isRateLimit = response.code == 429 ||
                            rateLimit?.remaining == 0 ||
                            errorBody.contains("rate limit", ignoreCase = true) ||
                            response.header("Retry-After") != null

                        if (isRateLimit) {
                            val resetSec = rateLimit?.resetEpochSeconds
                                ?: response.header("Retry-After")?.toLongOrNull()?.let {
                                    (System.currentTimeMillis() / 1000L) + it
                                }
                            PageResult.RateLimited(
                                resetEpochSeconds = resetSec,
                                message = "GitHub API rate limit exceeded (${response.code}).",
                                rateLimit = rateLimit
                            )
                        } else {
                            PageResult.Error(
                                code = response.code,
                                message = "Access forbidden (403). Check permissions or add a GitHub PAT."
                            )
                        }
                    }

                    else -> PageResult.Error(
                        code = response.code,
                        message = "GitHub API returned HTTP ${response.code}."
                    )
                }
            }
        } catch (e: IOException) {
            PageResult.Error(message = "Network error: ${e.localizedMessage ?: "Unable to reach GitHub"}")
        }
    }

    private fun parseRateLimit(response: Response): RateLimitInfo? {
        val limit = response.header("X-RateLimit-Limit")?.toIntOrNull()
        val remaining = response.header("X-RateLimit-Remaining")?.toIntOrNull()
        val reset = response.header("X-RateLimit-Reset")?.toLongOrNull()
        return if (limit != null || remaining != null || reset != null) {
            RateLimitInfo(limit = limit, remaining = remaining, resetEpochSeconds = reset)
        } else {
            null
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.github.com"
        private const val GITHUB_ACCEPT_HEADER = "application/vnd.github+json"
        private const val USER_AGENT = "KozoStore-Android/0.1.0"
        private const val MAX_PAGES = 20

        fun defaultJson(): Json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            isLenient = true
        }
    }
}
