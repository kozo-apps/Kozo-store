package com.kozo.gitstore.data.remote

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GitHubApiClientTest {

    private lateinit var server: MockWebServer
    private lateinit var cacheStore: InMemoryHttpCacheStore
    private lateinit var client: GitHubApiClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        cacheStore = InMemoryHttpCacheStore()
        client = GitHubApiClient(
            httpClient = OkHttpClient(),
            cacheStore = cacheStore,
            baseUrl = server.url("/").toString()
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `fetchReleases caches ETag and hydrates from 304 Not Modified without losing data`() = runTest {
        val releaseJson = """
            [
              {
                "id": 101,
                "tag_name": "v0.1.0-beta.1",
                "name": "Initial Beta",
                "body": "First APK release",
                "draft": false,
                "prerelease": true,
                "assets": [
                  {
                    "id": 500,
                    "name": "kozo-store-debug.apk",
                    "size": 8388608,
                    "browser_download_url": "https://github.com/kozo-apps/Kozo-store/releases/download/v0.1.0-beta.1/kozo-store-debug.apk",
                    "content_type": "application/vnd.android.package-archive"
                  }
                ]
              }
            ]
        """.trimIndent()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("ETag", "W/\"abc123\"")
                .addHeader("X-RateLimit-Limit", "60")
                .addHeader("X-RateLimit-Remaining", "59")
                .addHeader("X-RateLimit-Reset", "1800000000")
                .setBody(releaseJson)
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(304)
                .addHeader("ETag", "W/\"abc123\"")
                .addHeader("X-RateLimit-Limit", "60")
                .addHeader("X-RateLimit-Remaining", "59")
                .addHeader("X-RateLimit-Reset", "1800000000")
        )

        val first = client.fetchReleases("kozo-apps", "Kozo-store", pat = null)
        assertTrue(first is ApiResult.Success)
        first as ApiResult.Success
        assertFalse(first.fromCache304)
        assertEquals(1, first.data.size)
        assertEquals("v0.1.0-beta.1", first.data.first().tagName)
        assertEquals("kozo-store-debug.apk", first.data.first().assets.first().name)

        val firstReq = server.takeRequest()
        assertNull(firstReq.getHeader("If-None-Match"))
        assertNull(firstReq.getHeader("Authorization"))

        val second = client.fetchReleases("kozo-apps", "Kozo-store", pat = null)
        assertTrue(second is ApiResult.Success)
        second as ApiResult.Success
        assertTrue(second.fromCache304)
        assertEquals(1, second.data.size)
        assertEquals("v0.1.0-beta.1", second.data.first().tagName)

        val secondReq = server.takeRequest()
        assertEquals("W/\"abc123\"", secondReq.getHeader("If-None-Match"))
    }

    @Test
    fun `fetchUserRepos follows pagination Link header across multiple pages`() = runTest {
        val page2Url = server.url("/users/kozo-apps/repos?per_page=100&page=2").toString()
        val page1Body = """
            [{"id": 1, "name": "AppOne", "full_name": "kozo-apps/AppOne", "owner": {"login": "kozo-apps"}}]
        """.trimIndent()
        val page2Body = """
            [{"id": 2, "name": "AppTwo", "full_name": "kozo-apps/AppTwo", "owner": {"login": "kozo-apps"}}]
        """.trimIndent()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("ETag", "\"p1\"")
                .addHeader("Link", "<$page2Url>; rel=\"next\"")
                .setBody(page1Body)
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("ETag", "\"p2\"")
                .setBody(page2Body)
        )

        val result = client.fetchUserRepos("kozo-apps", pat = "ghp_secret_test")
        assertTrue(result is ApiResult.Success)
        result as ApiResult.Success
        assertEquals(listOf("AppOne", "AppTwo"), result.data.map { it.name })

        val req1 = server.takeRequest()
        assertEquals("Bearer ghp_secret_test", req1.getHeader("Authorization"))
    }

    @Test
    fun `validateUser surfaces rate limit reset time on 403`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .addHeader("X-RateLimit-Limit", "60")
                .addHeader("X-RateLimit-Remaining", "0")
                .addHeader("X-RateLimit-Reset", "1799999999")
                .setBody("""{"message": "API rate limit exceeded"}""")
        )

        val result = client.validateUser("kozo-apps", pat = null)
        assertTrue(result is ApiResult.RateLimited)
        result as ApiResult.RateLimited
        assertEquals(1799999999L, result.resetEpochSeconds)
    }

    @Test
    fun `validateUser returns NotFound on 404`() = runTest {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))

        val result = client.validateUser("no-such-user-xyz", pat = null)
        assertTrue(result is ApiResult.NotFound)
    }

    private class InMemoryHttpCacheStore : HttpCacheStore {
        private val map = mutableMapOf<String, CachedHttpResponse>()
        override suspend fun get(url: String): CachedHttpResponse? = map[url]
        override suspend fun put(entry: CachedHttpResponse) {
            map[entry.url] = entry
        }
    }
}
