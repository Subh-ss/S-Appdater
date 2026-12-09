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

class WebUrlAdapterTest {

    private lateinit var server: MockWebServer
    private lateinit var adapter: WebUrlAdapter

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        adapter = WebUrlAdapter(OkHttpClient())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `direct apk uses HEAD and skips re-download when ETag unchanged`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("ETag", "\"build-9\"")
                .addHeader("Content-Disposition", "attachment; filename=\"MyApp-3.1.0.apk\"")
        )
        server.enqueue(MockResponse().setResponseCode(304))

        val url = server.url("/downloads/MyApp.apk").toString()
        val firstApp = TrackedAppEntity(
            packageName = "com.example.web",
            displayName = "WebApp",
            sourceType = SourceType.WEB_DIRECT_APK,
            sourceUrl = url
        )

        val first = adapter.checkLatest(firstApp)
        assertTrue(first is SourceCheckResult.Success)
        assertEquals("3.1.0", (first as SourceCheckResult.Success).release.versionName)
        assertEquals("HEAD", server.takeRequest().method)

        val second = adapter.checkLatest(firstApp.copy(lastKnownEtag = first.release.etag))
        assertTrue(second is SourceCheckResult.NotModified)
    }

    @Test
    fun `html page picks highest version matching apk link`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    <html><body>
                      <a href="/files/app-1.2.0.apk">Download v1.2.0</a>
                      <a href="/files/app-1.10.0.apk">Download v1.10.0</a>
                      <a href="/files/other-9.0.0.apk">Other App</a>
                    </body></html>
                    """.trimIndent()
                )
        )

        val app = TrackedAppEntity(
            packageName = "com.example.page",
            displayName = "MyApp",
            sourceType = SourceType.WEB_HTML_PAGE,
            sourceUrl = server.url("/releases").toString(),
            assetFilterRegex = "app-.*\\.apk"
        )

        val result = adapter.checkLatest(app)
        assertTrue(result is SourceCheckResult.Success)
        val success = result as SourceCheckResult.Success
        assertEquals("1.10.0", success.release.versionName)
        assertTrue(success.release.downloadUrl!!.endsWith("/files/app-1.10.0.apk"))
    }
}
