package com.sappdater.ui.share

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.sappdater.SAppdaterApp
import com.sappdater.data.android.ApkArchiveMetadata
import com.sappdater.data.install.BatchInstallItemResult
import com.sappdater.data.local.SourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Receives APKs shared from WhatsApp, Telegram, or file managers, inspects packageName
 * and signing key without needing storage permissions, and lets the user link an update source.
 */
class ShareApkActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as SAppdaterApp
        val sharedUri = extractSharedUri(intent)

        if (sharedUri == null) {
            Toast.makeText(this, "No APK file received", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val tempApk = copyUriToCache(sharedUri)
        val metadata = tempApk?.let { app.container.inspector.inspectApkFile(it) }
        if (tempApk == null || metadata == null) {
            tempApk?.delete()
            Toast.makeText(this, "Could not read shared APK", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setContent {
            MaterialTheme {
                ShareApkScreen(
                    metadata = metadata,
                    onSaveOnly = { sourceType, sourceUrl, filter ->
                        lifecycleScopeLaunchSave(app, metadata, sourceType, sourceUrl, filter)
                    },
                    onSaveAndInstall = { sourceType, sourceUrl, filter ->
                        lifecycleScopeLaunchSaveAndInstall(app, tempApk, metadata, sourceType, sourceUrl, filter)
                    },
                    onCancel = {
                        tempApk.delete()
                        finish()
                    }
                )
            }
        }
    }

    private fun lifecycleScopeLaunchSave(
        app: SAppdaterApp,
        metadata: ApkArchiveMetadata,
        sourceType: SourceType,
        sourceUrl: String,
        filter: String?
    ) {
        lifecycleScope.launch {
            app.container.repository.upsertTrackedApp(
                packageName = metadata.packageName,
                displayName = metadata.displayName,
                sourceType = sourceType,
                sourceUrl = sourceUrl,
                assetFilterRegex = filter,
                pinnedCertSha256 = metadata.signingCertSha256
            )
            Toast.makeText(this@ShareApkActivity, "Saved ${metadata.displayName}", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun lifecycleScopeLaunchSaveAndInstall(
        app: SAppdaterApp,
        apkFile: File,
        metadata: ApkArchiveMetadata,
        sourceType: SourceType,
        sourceUrl: String,
        filter: String?
    ) {
        lifecycleScope.launch {
            if (sourceUrl.isNotBlank()) {
                app.container.repository.upsertTrackedApp(
                    packageName = metadata.packageName,
                    displayName = metadata.displayName,
                    sourceType = sourceType,
                    sourceUrl = sourceUrl,
                    assetFilterRegex = filter,
                    pinnedCertSha256 = metadata.signingCertSha256
                )
            }
            val res = app.container.installerEngine.installLocalApkUri(
                packageName = metadata.packageName,
                apkFile = apkFile,
                preferShizuku = true
            )
            val msg = when (res) {
                is BatchInstallItemResult.Installed -> "Installed ${metadata.displayName}"
                is BatchInstallItemResult.Failed -> "Install failed: ${res.reason}"
            }
            Toast.makeText(this@ShareApkActivity, msg, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun copyUriToCache(uri: Uri): File? {
        val dir = File(cacheDir, "apks").apply { mkdirs() }
        val file = File(dir, "shared_${System.currentTimeMillis()}.apk")
        return runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            file
        }.getOrNull()
    }

    private fun extractSharedUri(intent: Intent?): Uri? {
        if (intent == null) return null
        if (intent.action == Intent.ACTION_VIEW) return intent.data
        if (intent.action == Intent.ACTION_SEND) {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
        }
        return null
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShareApkScreen(
    metadata: ApkArchiveMetadata,
    onSaveOnly: (SourceType, String, String?) -> Unit,
    onSaveAndInstall: (SourceType, String, String?) -> Unit,
    onCancel: () -> Unit
) {
    var sourceType by remember { mutableStateOf(SourceType.TELEGRAM_PUBLIC_CHANNEL) }
    var sourceUrl by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(metadata.displayName) }
    var busy by remember { mutableStateOf(false) }

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Shared APK Detected", style = MaterialTheme.typography.headlineSmall)
            Text(
                text = "${metadata.displayName} (${metadata.packageName}) • v${metadata.versionName} (${metadata.versionCode})",
                style = MaterialTheme.typography.bodyMedium
            )
            metadata.signingCertSha256?.let { cert ->
                Text(
                    text = "Signing SHA-256: ${cert.take(16)}…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SourceType.entries.forEach { type ->
                    FilterChip(
                        selected = sourceType == type,
                        onClick = { sourceType = type },
                        label = { Text(type.displayLabel) }
                    )
                }
            }

            OutlinedTextField(
                value = sourceUrl,
                onValueChange = { sourceUrl = it },
                label = { Text("Upstream Source (Telegram channel / GitHub / URL)") },
                placeholder = { Text("https://t.me/s/channel or owner/repo") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = filter,
                onValueChange = { filter = it },
                label = { Text("APK Filter (keyword/regex)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = onCancel,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel")
                }
                OutlinedButton(
                    enabled = !busy && sourceUrl.isNotBlank(),
                    onClick = {
                        busy = true
                        onSaveOnly(sourceType, sourceUrl, filter.ifBlank { null })
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Track Only")
                }
            }

            Button(
                enabled = !busy,
                onClick = {
                    busy = true
                    onSaveAndInstall(sourceType, sourceUrl, filter.ifBlank { null })
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Save Source & Install APK")
            }
        }
    }
}
