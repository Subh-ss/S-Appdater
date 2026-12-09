package com.sappdater.data.install

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

data class InstallOutcomeEvent(
    val packageName: String,
    val status: Int,
    val message: String?
)

/**
 * Receives Android PackageInstaller session commit callbacks and forwards
 * user-confirmation intents or completion events to AppInstallerEngine.
 */
class InstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val pkgName = intent.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty()
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
            confirmIntent?.let {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(it)
            }
            return
        }

        InstallEventBus.emit(
            InstallOutcomeEvent(
                packageName = pkgName,
                status = status,
                message = msg
            )
        )
    }

    companion object {
        const val EXTRA_TARGET_PACKAGE = "com.sappdater.EXTRA_TARGET_PACKAGE"
    }
}

object InstallEventBus {
    private val _events = MutableSharedFlow<InstallOutcomeEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<InstallOutcomeEvent> = _events.asSharedFlow()

    fun emit(event: InstallOutcomeEvent) {
        _events.tryEmit(event)
    }
}
