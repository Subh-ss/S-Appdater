package com.sappdater.domain.source

import com.sappdater.data.local.SourceType
import com.sappdater.data.local.TrackedAppEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup

/**
 * Checks public Telegram channels via t.me/s/<channel> previews to detect new
 * .apk document posts without bundling large MTProto native libraries.
 */
class TelegramPublicChannelAdapter(
    private val client: OkHttpClient
) : UpdateSourceAdapter {

    override val supportedTypes = setOf(SourceType.TELEGRAM_PUBLIC_CHANNEL)

    override suspend fun checkLatest(app: TrackedAppEntity): SourceCheckResult =
        withContext(Dispatchers.IO) {
            val previewUrl = normalizeChannelPreviewUrl(app.sourceUrl)
                ?: return@withContext SourceCheckResult.Failure("Invalid Telegram channel: ${app.sourceUrl}")

            val req = Request.Builder()
                .url(previewUrl)
                .header("User-Agent", "S-Appdater/1.0")
                .build()

            runCatching {
                client.newCall(req).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext SourceCheckResult.Failure("Telegram HTTP ${response.code}")
                    }
                    val html = response.body?.string().orEmpty()
                    val doc = Jsoup.parse(html, previewUrl)
                    val filterRegex = app.assetFilterRegex?.takeIf { it.isNotBlank() }?.let {
                        runCatching { Regex(it, RegexOption.IGNORE_CASE) }.getOrNull()
                    } ?: app.displayName.takeIf { it.isNotBlank() }?.let {
                        Regex(Regex.escape(it), RegexOption.IGNORE_CASE)
                    }

                    val posts = doc.select(".tgme_widget_message")
                    var bestVersion: String? = null
                    var bestDownloadUrl: String? = null
                    var bestPostId: String? = null
                    var needsTelegramApp = false

                    for (post in posts) {
                        val docTitle = post.selectFirst(".tgme_widget_message_document_title")
                            ?.text().orEmpty().trim()
                        val msgText = post.selectFirst(".tgme_widget_message_text")
                            ?.text().orEmpty().trim()

                        val isApkPost = docTitle.endsWith(".apk", ignoreCase = true) ||
                            post.select("a[href]").any {
                                it.attr("href").substringBefore('?').endsWith(".apk", ignoreCase = true)
                            }
                        if (!isApkPost) continue

                        val combined = "$docTitle $msgText"
                        if (filterRegex != null && !filterRegex.containsMatchIn(combined)) {
                            continue
                        }

                        val directApkHref = post.select("a[href]")
                            .map { it.absUrl("href").ifBlank { it.attr("href") } }
                            .firstOrNull { it.substringBefore('?').endsWith(".apk", ignoreCase = true) }

                        val postLink = post.selectFirst("a.tgme_widget_message_date")
                            ?.let { it.absUrl("href").ifBlank { it.attr("href") } }
                            ?: previewUrl

                        val version = VersionParser.extractVersionString(docTitle)
                            ?: VersionParser.extractVersionString(msgText)
                            ?: post.attr("data-post").ifBlank { "latest" }

                        bestVersion = version
                        bestPostId = post.attr("data-post").ifBlank { postLink }
                        if (directApkHref != null) {
                            bestDownloadUrl = directApkHref
                            needsTelegramApp = false
                        } else {
                            bestDownloadUrl = postLink
                            needsTelegramApp = true
                        }
                    }

                    if (bestVersion == null || bestDownloadUrl == null) {
                        return@withContext SourceCheckResult.Failure(
                            "No matching .apk posts found in channel"
                        )
                    }

                    if (bestPostId != null && bestPostId == app.lastKnownEtag &&
                        app.latestRemoteVersionName == bestVersion
                    ) {
                        return@withContext SourceCheckResult.NotModified(bestPostId)
                    }

                    SourceCheckResult.Success(
                        RemoteReleaseInfo(
                            versionName = bestVersion,
                            downloadUrl = bestDownloadUrl,
                            etag = bestPostId,
                            requiresManualActionReason = if (needsTelegramApp) {
                                "Open post in Telegram to fetch APK, then Share → S Appdater"
                            } else {
                                null
                            }
                        )
                    )
                }
            }.getOrElse { ex ->
                SourceCheckResult.Failure(ex.message ?: "Telegram check failed")
            }
        }

    companion object {
        fun normalizeChannelPreviewUrl(input: String): String? {
            val trimmed = input.trim()
            if (trimmed.isBlank()) return null

            // Allow local test server URLs cleanly
            if (trimmed.startsWith("http://127.0.0.1") ||
                trimmed.startsWith("http://localhost")
            ) {
                return trimmed
            }

            if (trimmed.startsWith("@")) {
                val handle = trimmed.removePrefix("@").trim()
                return if (handle.isNotBlank()) "https://t.me/s/$handle" else null
            }

            val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                trimmed
            } else {
                "https://$trimmed"
            }

            val match = Regex("""^https?://(?:t\.me|telegram\.me)/(?:s/)?([A-Za-z0-9_]{3,})(?:/.*)?$""")
                .find(withScheme) ?: return null
            val channel = match.groupValues[1]
            return "https://t.me/s/$channel"
        }
    }
}
