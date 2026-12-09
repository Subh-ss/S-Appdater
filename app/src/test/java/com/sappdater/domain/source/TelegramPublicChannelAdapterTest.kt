package com.sappdater.domain.source

import com.sappdater.data.local.SourceType
import com.sappdater.data.local.TrackedAppEntity
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TelegramPublicChannelAdapterTest {

    private lateinit var server: MockWebServer
    private lateinit var adapter: TelegramPublicChannelAdapter

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        adapter = TelegramPublicChannelAdapter(OkHttpClient())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `normalizes telegram channel handles and urls`() {
        assertEquals(
            "https://t.me/s/my_apks",
            TelegramPublicChannelAdapter.normalizeChannelPreviewUrl("@my_apks")
        )
        assertEquals(
            "https://t.me/s/my_apks",
            TelegramPublicChannelAdapter.normalizeChannelPreviewUrl("https://t.me/my_apks")
        )
    }

    @Test
    fun `extracts latest matching apk post from channel preview html`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    <div class="tgme_widget_message" data-post="apks/101">
                      <div class="tgme_widget_message_document_title">CapCut_12.1.0.apk</div>
                      <a class="tgme_widget_message_date" href="https://t.me/apks/101">10:00</a>
                    </div>
                    <div class="tgme_widget_message" data-post="apks/102">
                      <div class="tgme_widget_message_document_title">CapCut_13.4.0.apk</div>
                      <a class="tgme_widget_message_date" href="https://t.me/apks/102">12:00</a>
                    </div>
                    """.trimIndent()
                )
        )

        val app = TrackedAppEntity(
            packageName = "com.lemon.lvoverseas",
            displayName = "CapCut",
            sourceType = SourceType.TELEGRAM_PUBLIC_CHANNEL,
            sourceUrl = server.url("/s/apks").toString(),
            assetFilterRegex = "CapCut"
        )

        val result = adapter.checkLatest(app)
        assertTrue(result is SourceCheckResult.Success)
        val success = result as SourceCheckResult.Success
        assertEquals("13.4.0", success.release.versionName)
        assertEquals("https://t.me/apks/102", success.release.downloadUrl)
        assertNotNull(success.release.requiresManualActionReason)
    }
}
