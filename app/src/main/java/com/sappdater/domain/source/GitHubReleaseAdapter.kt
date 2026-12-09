package com.sappdater.domain.source

import com.sappdater.data.local.SourceType
import com.sappdater.data.local.TrackedAppEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
internal data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String? = null,
    val assets: List<GitHubAssetDto> = emptyList()
)

@Serializable
internal data class GitHubAssetDto(
    val name: String = "",
    @SerialName("browser_download_url") val browserDownloadUrl: String = ""
)

/**
 * Checks GitHub Releases (/releases/latest) with ETag caching so unchanged repos
 * return 304 Not Modified without consuming payload bandwidth.
 */
class GitHubReleaseAdapter(
    private val client: OkHttpClient,
    private val apiBaseUrl: String = "https://api.github.com"
) : UpdateSourceAdapter {

    override val supportedTypes = setOf(SourceType.GITHUB_RELEASE)

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun checkLatest(app: TrackedAppEntity): SourceCheckResult =
        withContext(Dispatchers.IO) {
            val repoSlug = parseOwnerRepo(app.sourceUrl)
                ?: return@withContext SourceCheckResult.Failure("Invalid GitHub repo: ${app.sourceUrl}")

            val url = "${apiBaseUrl.trimEnd('/')}/repos/$repoSlug/releases/latest"
            val reqBuilder = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "S-Appdater/1.0")

            app.lastKnownEtag?.takeIf { it.isNotBlank() }?.let {
                reqBuilder.header("If-None-Match", it)
            }

            runCatching {
                client.newCall(reqBuilder.build()).execute().use { response ->
                    if (response.code == 304) {
                        return@withContext SourceCheckResult.NotModified(app.lastKnownEtag)
                    }
                    if (!response.isSuccessful) {
                        return@withContext SourceCheckResult.Failure("GitHub HTTP ${response.code}")
                    }
                    val body = response.body?.string().orEmpty()
                    val dto = json.decodeFromString<GitHubReleaseDto>(body)
                    val asset = pickApkAsset(dto.assets, app.assetFilterRegex)
                        ?: return@withContext SourceCheckResult.Failure("No matching .apk asset in ${dto.tagName}")

                    val version = VersionParser.normalizeTag(
                        dto.tagName.ifBlank { dto.name.orEmpty() }
                    )
                    SourceCheckResult.Success(
                        RemoteReleaseInfo(
                            versionName = version,
                            downloadUrl = asset.browserDownloadUrl,
                            etag = response.header("ETag")
                        )
                    )
                }
            }.getOrElse { ex ->
                SourceCheckResult.Failure(ex.message ?: "GitHub request failed")
            }
        }

    internal fun pickApkAsset(
        assets: List<GitHubAssetDto>,
        filterRegex: String?
    ): GitHubAssetDto? {
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (apks.isEmpty()) return null

        if (!filterRegex.isNullOrBlank()) {
            val regex = runCatching { Regex(filterRegex, RegexOption.IGNORE_CASE) }.getOrNull()
            if (regex != null) {
                apks.firstOrNull { regex.containsMatchIn(it.name) }?.let { return it }
            }
        }
        return apks.firstOrNull { it.name.contains("arm64", ignoreCase = true) }
            ?: apks.firstOrNull { it.name.contains("universal", ignoreCase = true) }
            ?: apks.first()
    }

    companion object {
        private val githubUrlRegex = Regex("""(?:https?://)?(?:www\.)?github\.com/([^/\s]+/[^/\s#?]+)""")
        private val slugRegex = Regex("""^([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)$""")

        fun parseOwnerRepo(input: String): String? {
            val trimmed = input.trim().removeSuffix(".git").trimEnd('/')
            githubUrlRegex.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
            return slugRegex.find(trimmed)?.groupValues?.getOrNull(1)
        }
    }
}
