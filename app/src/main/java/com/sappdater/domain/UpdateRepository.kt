package com.sappdater.domain

import com.sappdater.data.android.InstalledAppInfo
import com.sappdater.data.android.InstalledPackageInspector
import com.sappdater.data.local.SourceType
import com.sappdater.data.local.TrackedAppDao
import com.sappdater.data.local.TrackedAppEntity
import com.sappdater.domain.source.SourceCheckResult
import com.sappdater.domain.source.UpdateSourceAdapter
import com.sappdater.domain.source.VersionParser
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * UI-ready state combining a tracked source record with the currently installed Android package.
 */
data class TrackedAppStatus(
    val entity: TrackedAppEntity,
    val installed: InstalledAppInfo?,
    val hasUpdate: Boolean,
    val requiresManualTelegramAction: Boolean
)

class UpdateRepository(
    private val dao: TrackedAppDao,
    private val inspector: InstalledPackageInspector,
    private val adapters: List<UpdateSourceAdapter>
) {
    fun observeStatuses(): Flow<List<TrackedAppStatus>> =
        dao.observeAll().combine(kotlinx.coroutines.flow.flowOf(Unit)) { list, _ ->
            list.map { toStatus(it) }
        }

    suspend fun getStatusesSnapshot(): List<TrackedAppStatus> =
        dao.getAll().map { toStatus(it) }

    suspend fun upsertTrackedApp(
        packageName: String,
        displayName: String,
        sourceType: SourceType,
        sourceUrl: String,
        assetFilterRegex: String?,
        pinnedCertSha256: String?
    ) {
        val existing = dao.getByPackageName(packageName)
        val installed = inspector.getInstalledApp(packageName)
        val resolvedCert = pinnedCertSha256
            ?: installed?.signingCertSha256
            ?: existing?.pinnedCertSha256

        dao.upsert(
            TrackedAppEntity(
                packageName = packageName.trim(),
                displayName = displayName.trim().ifBlank { installed?.displayName ?: packageName },
                sourceType = sourceType,
                sourceUrl = sourceUrl.trim(),
                assetFilterRegex = assetFilterRegex?.trim()?.takeIf { it.isNotBlank() },
                pinnedCertSha256 = resolvedCert,
                lastKnownEtag = if (existing?.sourceUrl == sourceUrl.trim()) existing.lastKnownEtag else null,
                latestRemoteVersionName = if (existing?.sourceUrl == sourceUrl.trim()) existing.latestRemoteVersionName else null,
                latestRemoteVersionCode = if (existing?.sourceUrl == sourceUrl.trim()) existing.latestRemoteVersionCode else null,
                latestDownloadUrl = if (existing?.sourceUrl == sourceUrl.trim()) existing.latestDownloadUrl else null,
                lastError = null,
                lastCheckedAtEpochMs = existing?.lastCheckedAtEpochMs
            )
        )
    }

    suspend fun ensureSelfTracked(selfPackageName: String) {
        if (dao.getByPackageName(selfPackageName) == null) {
            upsertTrackedApp(
                packageName = selfPackageName,
                displayName = "S Appdater",
                sourceType = SourceType.GITHUB_RELEASE,
                sourceUrl = "Subh-ss/S-Appdater",
                assetFilterRegex = ".*\\.apk$",
                pinnedCertSha256 = null
            )
        }
    }

    suspend fun removeTrackedApp(packageName: String) {
        dao.deleteByPackageName(packageName)
    }

    suspend fun refreshAll(): List<TrackedAppStatus> = coroutineScope {
        val apps = dao.getAll()
        apps.map { app ->
            async { refreshOne(app) }
        }.awaitAll()
        getStatusesSnapshot()
    }

    suspend fun refreshByPackage(packageName: String): TrackedAppStatus? {
        val app = dao.getByPackageName(packageName) ?: return null
        refreshOne(app)
        return dao.getByPackageName(packageName)?.let(::toStatus)
    }

    private suspend fun refreshOne(app: TrackedAppEntity) {
        val adapter = adapters.firstOrNull { app.sourceType in it.supportedTypes }
        if (adapter == null) {
            dao.upsert(
                app.copy(
                    lastError = "No adapter for ${app.sourceType}",
                    lastCheckedAtEpochMs = System.currentTimeMillis()
                )
            )
            return
        }

        val now = System.currentTimeMillis()
        when (val result = adapter.checkLatest(app)) {
            is SourceCheckResult.NotModified -> {
                dao.upsert(
                    app.copy(
                        lastKnownEtag = result.etag ?: app.lastKnownEtag,
                        lastError = null,
                        lastCheckedAtEpochMs = now
                    )
                )
            }
            is SourceCheckResult.Success -> {
                val rel = result.release
                val installedCert = inspector.getInstalledApp(app.packageName)?.signingCertSha256
                dao.upsert(
                    app.copy(
                        pinnedCertSha256 = app.pinnedCertSha256 ?: installedCert,
                        lastKnownEtag = rel.etag ?: app.lastKnownEtag,
                        latestRemoteVersionName = rel.versionName,
                        latestRemoteVersionCode = rel.versionCode,
                        latestDownloadUrl = rel.downloadUrl,
                        lastError = rel.requiresManualActionReason,
                        lastCheckedAtEpochMs = now
                    )
                )
            }
            is SourceCheckResult.Failure -> {
                dao.upsert(
                    app.copy(
                        lastError = result.reason,
                        lastCheckedAtEpochMs = now
                    )
                )
            }
        }
    }

    private fun toStatus(entity: TrackedAppEntity): TrackedAppStatus {
        val installed = inspector.getInstalledApp(entity.packageName)
        val remoteVer = entity.latestRemoteVersionName
        val hasUpdate = when {
            entity.latestDownloadUrl.isNullOrBlank() -> false
            installed == null -> true
            entity.latestRemoteVersionCode != null &&
                entity.latestRemoteVersionCode > installed.versionCode -> true
            !remoteVer.isNullOrBlank() && installed.versionName.isNotBlank() ->
                VersionParser.compareVersions(remoteVer, installed.versionName) > 0
            else -> !remoteVer.isNullOrBlank() && remoteVer != installed.versionName
        }

        val isTelegramPostLink = entity.sourceType == SourceType.TELEGRAM_PUBLIC_CHANNEL &&
            entity.latestDownloadUrl?.let {
                it.contains("t.me/") && !it.substringBefore('?').endsWith(".apk", ignoreCase = true)
            } == true

        return TrackedAppStatus(
            entity = entity,
            installed = installed,
            hasUpdate = hasUpdate,
            requiresManualTelegramAction = isTelegramPostLink
        )
    }
}
