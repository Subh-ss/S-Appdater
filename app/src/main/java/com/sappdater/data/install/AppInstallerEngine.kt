package com.sappdater.data.install

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.sappdater.BuildConfig
import com.sappdater.data.android.InstalledPackageInspector
import com.sappdater.domain.TrackedAppStatus
import com.sappdater.domain.verify.ApkVerifier
import com.sappdater.domain.verify.VerificationResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

sealed interface BatchInstallItemResult {
    data class Installed(val packageName: String) : BatchInstallItemResult
    data class Failed(val packageName: String, val reason: String) : BatchInstallItemResult
}

/**
 * Orchestrates safe APK download -> signature/version verification -> install -> cache cleanup.
 * Uses Shizuku silently when available and authorized, otherwise falls back cleanly to
 * Android's PackageInstaller session queue.
 */
class AppInstallerEngine(
    private val context: Context,
    private val downloadManager: ApkDownloadManager,
    private val inspector: InstalledPackageInspector
) {
    fun canRequestPackageInstalls(): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun isShizukuReady(): Boolean = runCatching {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun isShizukuAvailable(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun requestShizukuPermission(requestCode: Int = 4001) {
        runCatching {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(requestCode)
            }
        }
    }

    suspend fun installBatch(
        targets: List<TrackedAppStatus>,
        preferShizuku: Boolean,
        onProgress: (packageName: String, stage: String) -> Unit
    ): List<BatchInstallItemResult> {
        val results = mutableListOf<BatchInstallItemResult>()
        val useShizuku = preferShizuku && isShizukuReady()

        for (target in targets) {
            val pkg = target.entity.packageName
            val url = target.entity.latestDownloadUrl
            if (url.isNullOrBlank() || target.requiresManualTelegramAction) {
                results += BatchInstallItemResult.Failed(pkg, "Requires manual Telegram download")
                continue
            }

            onProgress(pkg, "Downloading…")
            val downloadResult = downloadManager.downloadToCache(pkg, url)
            val downloadedFile = downloadResult.getOrNull()
            if (downloadedFile == null) {
                results += BatchInstallItemResult.Failed(
                    pkg,
                    downloadResult.exceptionOrNull()?.message ?: "Download failed"
                )
                continue
            }

            try {
                onProgress(pkg, "Verifying…")
                val archive = inspector.inspectApkFile(downloadedFile)
                when (val check = ApkVerifier.verify(
                    expectedPackageName = pkg,
                    installedVersionCode = target.installed?.versionCode,
                    pinnedCertSha256 = target.entity.pinnedCertSha256,
                    archive = archive
                )) {
                    is VerificationResult.Rejected -> {
                        results += BatchInstallItemResult.Failed(pkg, check.reason)
                        continue
                    }
                    is VerificationResult.Valid -> Unit
                }

                onProgress(pkg, if (useShizuku) "Installing (Shizuku)…" else "Installing…")
                val installResult = if (useShizuku) {
                    installViaShizuku(pkg, downloadedFile)
                } else {
                    installViaPackageInstaller(pkg, downloadedFile)
                }
                results += installResult
            } finally {
                // Always purge APK from cache immediately after attempt
                downloadManager.deleteCachedApk(downloadedFile)
            }
        }
        return results
    }

    suspend fun installLocalApkUri(
        packageName: String,
        apkFile: File,
        preferShizuku: Boolean
    ): BatchInstallItemResult {
        return try {
            if (preferShizuku && isShizukuReady()) {
                installViaShizuku(packageName, apkFile)
            } else {
                installViaPackageInstaller(packageName, apkFile)
            }
        } finally {
            downloadManager.deleteCachedApk(apkFile)
        }
    }

    private suspend fun installViaPackageInstaller(
        packageName: String,
        apkFile: File
    ): BatchInstallItemResult = withContext(Dispatchers.IO) {
        runCatching {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL
            ).apply {
                setAppPackageName(packageName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
            }

            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("base.apk", 0, apkFile.length()).use { out ->
                    apkFile.inputStream().use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                    session.fsync(out)
                }

                val callbackIntent = Intent(context, InstallResultReceiver::class.java).apply {
                    putExtra(InstallResultReceiver.EXTRA_TARGET_PACKAGE, packageName)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val pendingIntent = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    callbackIntent,
                    flags
                )
                session.commit(pendingIntent.intentSender)
            }

            val outcome = withTimeoutOrNull(180_000L) {
                InstallEventBus.events
                    .filter { it.packageName == packageName }
                    .first()
            } ?: return@withContext BatchInstallItemResult.Failed(packageName, "Install timed out")

            if (outcome.status == PackageInstaller.STATUS_SUCCESS) {
                BatchInstallItemResult.Installed(packageName)
            } else {
                BatchInstallItemResult.Failed(
                    packageName,
                    outcome.message ?: "Installer failed (status=${outcome.status})"
                )
            }
        }.getOrElse { ex ->
            BatchInstallItemResult.Failed(packageName, ex.message ?: "PackageInstaller error")
        }
    }

    private suspend fun installViaShizuku(
        packageName: String,
        apkFile: File
    ): BatchInstallItemResult = withContext(Dispatchers.IO) {
        val args = Shizuku.UserServiceArgs(
            ComponentName(BuildConfig.APPLICATION_ID, ShizukuInstallerUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("installer")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)

        val deferredBinder = CompletableDeferred<IBinder>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (service != null && !deferredBinder.isCompleted) {
                    deferredBinder.complete(service)
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (!deferredBinder.isCompleted) {
                    deferredBinder.completeExceptionally(IllegalStateException("Shizuku service disconnected"))
                }
            }
        }

        return@withContext try {
            withContext(Dispatchers.Main) {
                Shizuku.bindUserService(args, connection)
            }
            val binder = withTimeoutOrNull(15_000L) { deferredBinder.await() }
                ?: return@withContext BatchInstallItemResult.Failed(packageName, "Shizuku service timeout")

            val service = IShizukuInstaller.Stub.asInterface(binder)
            val result = ParcelFileDescriptor.open(apkFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                service.installApkFromFd(pfd, apkFile.length())
            }

            if (result == "SUCCESS") {
                BatchInstallItemResult.Installed(packageName)
            } else {
                BatchInstallItemResult.Failed(packageName, result)
            }
        } catch (t: Throwable) {
            BatchInstallItemResult.Failed(packageName, t.message ?: "Shizuku install error")
        } finally {
            runCatching {
                withContext(Dispatchers.Main) {
                    Shizuku.unbindUserService(args, connection, true)
                }
            }
        }
    }
}
