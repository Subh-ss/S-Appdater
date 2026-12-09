package com.sappdater.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.sappdater.SAppdaterApp
import com.sappdater.ui.MainActivity
import java.util.concurrent.TimeUnit

/**
 * Lightweight periodic metadata check via WorkManager (runs only when online and
 * battery is not low, without keeping any persistent foreground daemon alive).
 */
class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? SAppdaterApp ?: return Result.failure()
        val statuses = runCatching { app.container.repository.refreshAll() }
            .getOrElse { return Result.retry() }

        val updatesReady = statuses.filter { it.hasUpdate }
        if (updatesReady.isNotEmpty()) {
            postSummaryNotification(updatesReady.size, updatesReady.joinToString(", ") { it.entity.displayName })
        }
        return Result.success()
    }

    private fun postSummaryNotification(count: Int, names: String) {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "App Updates",
                NotificationManager.IMPORTANCE_DEFAULT
            )
            nm.createNotificationChannel(channel)
        }

        val openIntent = PendingIntent.getActivity(
            applicationContext,
            0,
            Intent(applicationContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("$count app update${if (count > 1) "s" else ""} ready")
            .setContentText(names)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()

        runCatching { nm.notify(NOTIFICATION_ID, notification) }
    }

    companion object {
        private const val WORK_NAME = "s_appdater_periodic_check"
        private const val CHANNEL_ID = "updates_channel"
        private const val NOTIFICATION_ID = 1001

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()

            val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(12, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
