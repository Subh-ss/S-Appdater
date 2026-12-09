package com.sappdater.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Supported update tracking sources for S Appdater.
 */
enum class SourceType(val displayLabel: String) {
    GITHUB_RELEASE("GitHub"),
    WEB_DIRECT_APK("Direct URL"),
    WEB_HTML_PAGE("Web Page"),
    TELEGRAM_PUBLIC_CHANNEL("Telegram")
}

/**
 * Persisted record mapping an Android packageName to its upstream update source
 * and last-checked metadata.
 */
@Entity(tableName = "tracked_apps")
data class TrackedAppEntity(
    @PrimaryKey val packageName: String,
    val displayName: String,
    val sourceType: SourceType,
    val sourceUrl: String,
    val assetFilterRegex: String? = null,
    val pinnedCertSha256: String? = null,
    val lastKnownEtag: String? = null,
    val latestRemoteVersionName: String? = null,
    val latestRemoteVersionCode: Long? = null,
    val latestDownloadUrl: String? = null,
    val lastError: String? = null,
    val lastCheckedAtEpochMs: Long? = null
)
