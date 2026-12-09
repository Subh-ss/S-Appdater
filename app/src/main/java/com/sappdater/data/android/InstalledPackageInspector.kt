package com.sappdater.data.android

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.security.MessageDigest

data class InstalledAppInfo(
    val packageName: String,
    val displayName: String,
    val versionName: String,
    val versionCode: Long,
    val signingCertSha256: String?,
    val icon: Drawable?
)

data class ApkArchiveMetadata(
    val packageName: String,
    val displayName: String,
    val versionName: String,
    val versionCode: Long,
    val signingCertSha256: String?
)

/**
 * Reads installed app metadata and inspects APK archives using Android PackageManager.
 */
class InstalledPackageInspector(private val context: Context) {

    private val pm: PackageManager = context.packageManager

    fun getInstalledApp(packageName: String): InstalledAppInfo? {
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, signingFlag())
            }
        }.getOrNull() ?: return null

        val appInfo = info.applicationInfo
        val label = appInfo?.loadLabel(pm)?.toString().orEmpty().ifBlank { packageName }
        val icon = runCatching { appInfo?.loadIcon(pm) }.getOrNull()

        return InstalledAppInfo(
            packageName = info.packageName,
            displayName = label,
            versionName = info.versionName.orEmpty(),
            versionCode = PackageInfoCompat.getLongVersionCode(info),
            signingCertSha256 = extractPrimaryCertSha256(info),
            icon = icon
        )
    }

    fun inspectApkFile(apkFile: File): ApkArchiveMetadata? {
        if (!apkFile.exists() || !apkFile.isFile) return null
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, signingFlag())
        } ?: return null

        info.applicationInfo?.apply {
            sourceDir = apkFile.absolutePath
            publicSourceDir = apkFile.absolutePath
        }
        val label = info.applicationInfo?.loadLabel(pm)?.toString().orEmpty()
            .ifBlank { info.packageName }

        return ApkArchiveMetadata(
            packageName = info.packageName,
            displayName = label,
            versionName = info.versionName.orEmpty(),
            versionCode = PackageInfoCompat.getLongVersionCode(info),
            signingCertSha256 = extractPrimaryCertSha256(info)
        )
    }

    /**
     * Copies a shared content:// URI to a temporary file inside private cacheDir,
     * inspects its package metadata, and deletes the temporary copy.
     */
    fun inspectSharedUri(uri: Uri): ApkArchiveMetadata? {
        val tempFile = File(context.cacheDir, "inspect_${System.currentTimeMillis()}.apk")
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            inspectApkFile(tempFile)
        } finally {
            tempFile.delete()
        }
    }

    @Suppress("DEPRECATION")
    private fun signingFlag(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }

    @Suppress("DEPRECATION")
    private fun extractPrimaryCertSha256(info: PackageInfo): String? {
        val signatureBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return null
            val signers = if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
            signers?.firstOrNull()?.toByteArray()
        } else {
            info.signatures?.firstOrNull()?.toByteArray()
        }

        return signatureBytes?.let(::sha256Hex)
    }

    companion object {
        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
