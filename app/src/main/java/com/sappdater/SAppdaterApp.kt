package com.sappdater

import android.app.Application
import com.sappdater.data.android.InstalledPackageInspector
import com.sappdater.data.install.ApkDownloadManager
import com.sappdater.data.install.AppInstallerEngine
import com.sappdater.data.local.AppDatabase
import com.sappdater.domain.UpdateRepository
import com.sappdater.domain.source.GitHubReleaseAdapter
import com.sappdater.domain.source.TelegramPublicChannelAdapter
import com.sappdater.domain.source.WebUrlAdapter
import com.sappdater.worker.UpdateCheckWorker
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(application: Application) {
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val database: AppDatabase = AppDatabase.getInstance(application)
    val inspector: InstalledPackageInspector = InstalledPackageInspector(application)
    val downloadManager: ApkDownloadManager = ApkDownloadManager(application, httpClient)
    val installerEngine: AppInstallerEngine = AppInstallerEngine(application, downloadManager, inspector)

    val repository: UpdateRepository = UpdateRepository(
        dao = database.trackedAppDao(),
        inspector = inspector,
        adapters = listOf(
            GitHubReleaseAdapter(httpClient),
            WebUrlAdapter(httpClient),
            TelegramPublicChannelAdapter(httpClient)
        )
    )
}

class SAppdaterApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.downloadManager.purgeAllCachedApks()
        UpdateCheckWorker.schedule(this)
    }
}
