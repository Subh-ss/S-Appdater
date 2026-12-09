package com.sappdater.domain.verify

import com.sappdater.data.android.ApkArchiveMetadata

sealed interface VerificationResult {
    data class Valid(val archive: ApkArchiveMetadata) : VerificationResult
    data class Rejected(val reason: String) : VerificationResult
}

/**
 * Verifies a downloaded APK against the tracked app's packageName,
 * currently installed versionCode, and pinned signing certificate SHA-256.
 */
object ApkVerifier {

    fun verify(
        expectedPackageName: String,
        installedVersionCode: Long?,
        pinnedCertSha256: String?,
        archive: ApkArchiveMetadata?
    ): VerificationResult {
        if (archive == null) {
            return VerificationResult.Rejected("Corrupt or unreadable APK archive")
        }
        if (archive.packageName != expectedPackageName) {
            return VerificationResult.Rejected(
                "Package mismatch: expected $expectedPackageName, got ${archive.packageName}"
            )
        }
        if (installedVersionCode != null && archive.versionCode <= installedVersionCode) {
            return VerificationResult.Rejected(
                "Archive version (${archive.versionCode}) is not newer than installed ($installedVersionCode)"
            )
        }
        if (!pinnedCertSha256.isNullOrBlank()) {
            val archiveCert = archive.signingCertSha256
            if (archiveCert.isNullOrBlank() || !archiveCert.equals(pinnedCertSha256, ignoreCase = true)) {
                return VerificationResult.Rejected(
                    "Signing certificate mismatch — update rejected for security"
                )
            }
        }
        return VerificationResult.Valid(archive)
    }
}
