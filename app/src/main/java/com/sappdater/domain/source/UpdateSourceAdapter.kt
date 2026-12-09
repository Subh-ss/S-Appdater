package com.sappdater.domain.source

import com.sappdater.data.local.SourceType
import com.sappdater.data.local.TrackedAppEntity

/**
 * Normalized upstream release metadata returned by any source adapter.
 */
data class RemoteReleaseInfo(
    val versionName: String,
    val versionCode: Long? = null,
    val downloadUrl: String?,
    val etag: String? = null,
    val unchanged: Boolean = false,
    val requiresManualActionReason: String? = null
)

sealed interface SourceCheckResult {
    data class Success(val release: RemoteReleaseInfo) : SourceCheckResult
    data class NotModified(val etag: String?) : SourceCheckResult
    data class Failure(val reason: String) : SourceCheckResult
}

interface UpdateSourceAdapter {
    val supportedTypes: Set<SourceType>
    suspend fun checkLatest(app: TrackedAppEntity): SourceCheckResult
}

/**
 * Extracts a comparable numeric version score or semantic tag from release names/filenames
 * when a source does not publish Android versionCode directly.
 */
object VersionParser {
    private val semverRegex = Regex("""v?(\d+(?:\.\d+){0,3})""")

    fun normalizeTag(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")

    fun extractVersionString(text: String): String? =
        semverRegex.find(text)?.groupValues?.getOrNull(1)

    /**
     * Compares dotted numeric versions (e.g. "2.10.1" vs "2.9.0").
     * Returns > 0 if remote > local, 0 if equal, < 0 if remote < local.
     */
    fun compareVersions(remote: String, local: String): Int {
        val rParts = normalizeTag(remote).split('.', '-', '_').mapNotNull { it.toIntOrNull() }
        val lParts = normalizeTag(local).split('.', '-', '_').mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r != l) return r.compareTo(l)
        }
        return 0
    }
}
