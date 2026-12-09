package com.sappdater.domain.verify

import com.sappdater.data.android.ApkArchiveMetadata
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkVerifierTest {

    private val baseArchive = ApkArchiveMetadata(
        packageName = "com.lemon.lvoverseas",
        displayName = "CapCut",
        versionName = "13.4.0",
        versionCode = 130400L,
        signingCertSha256 = "abcdef123456"
    )

    @Test
    fun `accepts matching package, newer version, and matching signature`() {
        val result = ApkVerifier.verify(
            expectedPackageName = "com.lemon.lvoverseas",
            installedVersionCode = 120100L,
            pinnedCertSha256 = "ABCDEF123456",
            archive = baseArchive
        )
        assertTrue(result is VerificationResult.Valid)
    }

    @Test
    fun `rejects mismatched signing certificate`() {
        val result = ApkVerifier.verify(
            expectedPackageName = "com.lemon.lvoverseas",
            installedVersionCode = 120100L,
            pinnedCertSha256 = "deadbeef0000",
            archive = baseArchive
        )
        assertTrue(result is VerificationResult.Rejected)
    }

    @Test
    fun `rejects downgrade or same versionCode`() {
        val result = ApkVerifier.verify(
            expectedPackageName = "com.lemon.lvoverseas",
            installedVersionCode = 130400L,
            pinnedCertSha256 = "abcdef123456",
            archive = baseArchive
        )
        assertTrue(result is VerificationResult.Rejected)
    }

    @Test
    fun `rejects different package name`() {
        val result = ApkVerifier.verify(
            expectedPackageName = "com.other.app",
            installedVersionCode = 100L,
            pinnedCertSha256 = null,
            archive = baseArchive
        )
        assertTrue(result is VerificationResult.Rejected)
    }
}
