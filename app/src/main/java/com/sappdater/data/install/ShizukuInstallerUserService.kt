package com.sappdater.data.install

import android.os.ParcelFileDescriptor
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Runs inside Shizuku's privileged user-service process so APKs from private app
 * cache can be piped via ParcelFileDescriptor into `pm install -r -S <size>`
 * without exposing files to shared storage.
 */
class ShizukuInstallerUserService : IShizukuInstaller.Stub() {

    override fun installApkFromFd(pfd: ParcelFileDescriptor, sizeBytes: Long): String {
        return pfd.use { descriptor ->
            val process = ProcessBuilder(
                "pm", "install", "-r", "-S", sizeBytes.toString()
            ).redirectErrorStream(true).start()

            ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { apkStream ->
                process.outputStream.use { stdin ->
                    apkStream.copyTo(stdin, bufferSize = 64 * 1024)
                    stdin.flush()
                }
            }

            val output = BufferedReader(InputStreamReader(process.inputStream)).use {
                it.readText().trim()
            }
            val code = process.waitFor()
            if (code == 0 && output.contains("Success", ignoreCase = true)) {
                "SUCCESS"
            } else {
                output.ifBlank { "pm install exited with code $code" }
            }
        }
    }
}
