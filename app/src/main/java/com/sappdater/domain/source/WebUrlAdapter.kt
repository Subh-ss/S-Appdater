package com.sappdater.domain.source

import com.sappdater.data.local.SourceType
import com.sappdater.data.local.TrackedAppEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup

/**
 * Checks direct APK URLs via HEAD headers (ETag / Last-Modified / Content-Length)
 * and HTML download pages via Jsoup link extraction.
 */
class WebUrlAdapter(
    private val client: OkHttpClient
) : UpdateSourceAdapter {

    override val supportedTypes = setOf(
        SourceType.WEB_DIRECT_APK,
        SourceType.WEB_HTML_PAGE
    )

    override suspend fun checkLatest(app: TrackedAppEntity): SourceCheckResult =
        withContext(Dispatchers.IO) {
            when (app.sourceType) {
                SourceType.WEB_DIRECT_APK -> checkDirectApk(app)
                SourceType.WEB_HTML_PAGE -> checkHtmlPage(app)
                else -> SourceCheckResult.Failure("Unsupported web source type: ${app.sourceType}")
            }
        }

    private fun checkDirectApk(app: TrackedAppEntity): SourceCheckResult {
        val reqBuilder = Request.Builder()
            .url(app.sourceUrl)
            .head()
            .header("User-Agent", "S-Appdater/1.0")

        app.lastKnownEtag?.takeIf { it.isNotBlank() }?.let {
            reqBuilder.header("If-None-Match", it)
        }

        return runCatching {
            client.newCall(reqBuilder.build()).execute().use { response ->
                if (response.code == 304) {
                    return SourceCheckResult.NotModified(app.lastKnownEtag)
                }
                if (!response.isSuccessful) {
                    return SourceCheckResult.Failure("HTTP ${response.code} checking URL")
                }

                val fingerprint = buildHeaderFingerprint(
                    etag = response.header("ETag"),
                    lastModified = response.header("Last-Modified"),
                    contentLength = response.header("Content-Length")
                )

                if (fingerprint != null && fingerprint == app.lastKnownEtag) {
                    return SourceCheckResult.NotModified(fingerprint)
                }

                val disposition = response.header("Content-Disposition").orEmpty()
                val detectedVersion = VersionParser.extractVersionString(disposition)
                    ?: VersionParser.extractVersionString(app.sourceUrl)
                    ?: "updated"

                SourceCheckResult.Success(
                    RemoteReleaseInfo(
                        versionName = detectedVersion,
                        downloadUrl = app.sourceUrl,
                        etag = fingerprint
                    )
                )
            }
        }.getOrElse { ex ->
            SourceCheckResult.Failure(ex.message ?: "Direct URL check failed")
        }
    }

    private fun checkHtmlPage(app: TrackedAppEntity): SourceCheckResult {
        val reqBuilder = Request.Builder()
            .url(app.sourceUrl)
            .header("User-Agent", "S-Appdater/1.0")

        app.lastKnownEtag?.takeIf { it.isNotBlank() }?.let {
            reqBuilder.header("If-None-Match", it)
        }

        return runCatching {
            client.newCall(reqBuilder.build()).execute().use { response ->
                if (response.code == 304) {
                    return SourceCheckResult.NotModified(app.lastKnownEtag)
                }
                if (!response.isSuccessful) {
                    return SourceCheckResult.Failure("HTTP ${response.code} loading page")
                }

                val html = response.body?.string().orEmpty()
                val doc = Jsoup.parse(html, app.sourceUrl)
                val filterRegex = app.assetFilterRegex?.takeIf { it.isNotBlank() }?.let {
                    runCatching { Regex(it, RegexOption.IGNORE_CASE) }.getOrNull()
                }

                val candidates = doc.select("a[href]").mapNotNull { el ->
                    val absHref = el.absUrl("href").ifBlank { el.attr("href") }
                    val lower = absHref.lowercase()
                    val isApkLink = lower.substringBefore('?').endsWith(".apk")
                    if (!isApkLink) return@mapNotNull null

                    val label = el.text().trim()
                    if (filterRegex != null &&
                        !filterRegex.containsMatchIn(absHref) &&
                        !filterRegex.containsMatchIn(label)
                    ) {
                        return@mapNotNull null
                    }
                    val ver = VersionParser.extractVersionString(label)
                        ?: VersionParser.extractVersionString(absHref)
                        ?: "latest"
                    absHref to ver
                }

                val picked = candidates.maxWithOrNull { a, b ->
                    VersionParser.compareVersions(a.second, b.second)
                } ?: return SourceCheckResult.Failure("No matching .apk links found on page")

                SourceCheckResult.Success(
                    RemoteReleaseInfo(
                        versionName = picked.second,
                        downloadUrl = picked.first,
                        etag = response.header("ETag")
                    )
                )
            }
        }.getOrElse { ex ->
            SourceCheckResult.Failure(ex.message ?: "Web page check failed")
        }
    }

    internal fun buildHeaderFingerprint(
        etag: String?,
        lastModified: String?,
        contentLength: String?
    ): String? {
        if (!etag.isNullOrBlank()) return etag
        val parts = listOfNotNull(
            lastModified?.takeIf { it.isNotBlank() },
            contentLength?.takeIf { it.isNotBlank() }
        )
        return if (parts.isEmpty()) null else parts.joinToString("|")
    }
}
