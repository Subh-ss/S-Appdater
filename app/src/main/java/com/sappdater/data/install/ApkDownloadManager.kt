package com.sappdater.data.install

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/**
 * Downloads APKs strictly into S Appdater's private cache directory (cacheDir/apks)
 * and purges cached files immediately after install or failure to minimize storage footprint.
 */
class ApkDownloadManager(
    private val context: Context,
    private val client: OkHttpClient
) {
    private val apkCacheDir: File
        get() = File(context.cacheDir, "apks").apply { mkdirs() }

    fun purgeAllCachedApks() {
        apkCacheDir.listFiles()?.forEach { file ->
            runCatching { file.delete() }
        }
    }

    fun deleteCachedApk(file: File?) {
        if (file != null && file.exists()) {
            runCatching { file.delete() }
        }
    }

    suspend fun downloadToCache(
        packageName: String,
        url: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = packageName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val target = File(apkCacheDir, "$safeName.apk")
            if (target.exists()) target.delete()

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "S-Appdater/1.0")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Download failed with HTTP ${response.code}")
                }
                val body = response.body ?: error("Empty response body")
                body.byteStream().use { input ->
                    target.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
            }
            target
        }
    }
}
