package com.sappdater.domain.source

import com.sappdater.data.local.SourceType
import com.sappdater.data.local.TrackedAppEntity
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GitHubReleaseAdapterTest {

    private lateinit var server: MockWebServer
    private lateinit var adapter: GitHubReleaseAdapter

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        adapter = GitHubReleaseAdapter(
            client = OkHttpClient(),
            apiBaseUrl = server.url("/").toString().trimEnd('/')
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `parses release tag and matching arm64 apk asset`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("ETag", "\"etag-123\"")
                .setBody(
                    """
                    {
                      "tag_name": "v2.4.1",
                      "assets": [
                        {"name": "app-armeabi-v7a.apk", "browser_download_url": "https://dl.example.com/v7a.apk"},
                        {"name": "app-arm64-v8a.apk", "browser_download_url": "https://dl.example.com/arm64.apk"}
                      ]
                    }
                    """.trimIndent()
                )
        )

        val app = TrackedAppEntity(
            packageName = "com.example.ecomusic",
            displayName = "Eco Music",
            sourceType = SourceType.GITHUB_RELEASE,
            sourceUrl = "https://github.com/user/eco-music"
        )

        val result = adapter.checkLatest(app)
        assertTrue(result is SourceCheckResult.Success)
        val success = result as SourceCheckResult.Success
        assertEquals("2.4.1", success.release.versionName)
        assertEquals("https://dl.example.com/arm64.apk", success.release.downloadUrl)
        assertEquals("\"etag-123\"", success.release.etag)
    }

    @Test
    fun `returns NotModified on 304 when ETag matches`() = runTest {
        server.enqueue(MockResponse().setResponseCode(304))

        val app = TrackedAppEntity(
            packageName = "com.example.slocker",
            displayName = "S Locker",
            sourceType = SourceType.GITHUB_RELEASE,
            sourceUrl = "subham/s-locker",
            lastKnownEtag = "\"etag-123\""
        )

        val result = adapter.checkLatest(app)
        assertTrue(result is SourceCheckResult.NotModified)
        assertEquals("\"etag-123\"", (result as SourceCheckResult.NotModified).etag)

        val recorded = server.takeRequest()
        assertEquals("\"etag-123\"", recorded.getHeader("If-None-Match"))
        assertEquals("/repos/subham/s-locker/releases/latest", recorded.path)
    }
}
