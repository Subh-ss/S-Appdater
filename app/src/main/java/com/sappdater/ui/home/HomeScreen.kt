package com.sappdater.ui.home

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sappdater.data.local.TrackedAppEntity
import com.sappdater.domain.TrackedAppStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(viewModel: HomeViewModel) {
    val apps by viewModel.apps.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    var showAddDialog by remember { mutableStateOf(false) }
    var editingApp by remember { mutableStateOf<TrackedAppEntity?>(null) }

    val directUpdateCount = apps.count { it.hasUpdate && !it.requiresManualTelegramAction }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("S Appdater", fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(
                        enabled = !uiState.isRefreshing && !uiState.isBatchInstalling,
                        onClick = { viewModel.refreshAll() }
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh sources")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddDialog = true }) {
                Icon(Icons.Default.Add, contentDescription = "Add app")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (uiState.isRefreshing || uiState.isBatchInstalling) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (!uiState.canInstallUnknownApps) {
                PermissionWarningCard(
                    onGrantClick = {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${context.packageName}")
                        )
                        context.startActivity(intent)
                    }
                )
            }

            if (uiState.shizukuInstalled) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (uiState.shizukuAuthorized) {
                            "Shizuku ready (silent batch updates)"
                        } else {
                            "Shizuku detected (authorize for 1-tap silent updates)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    if (!uiState.shizukuAuthorized) {
                        TextButton(onClick = { viewModel.requestShizukuPermission() }) {
                            Text("Authorize")
                        }
                    }
                }
            }

            uiState.statusBanner?.let { msg ->
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = MaterialTheme.shapes.medium
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.dismissBanner() }) {
                            Text("OK")
                        }
                    }
                }
            }

            if (directUpdateCount > 0) {
                Button(
                    enabled = !uiState.isBatchInstalling,
                    onClick = { viewModel.updateAll() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.SystemUpdate, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Update All ($directUpdateCount)")
                }
            }

            if (apps.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No apps tracked yet.\nTap + to add GitHub repos (like Eco Music or S Locker), web URLs, or public Telegram channels—or Share an APK from WhatsApp to S Appdater.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(apps, key = { it.entity.packageName }) { item ->
                        TrackedAppCard(
                            status = item,
                            progressLabel = uiState.activeProgressByPackage[item.entity.packageName],
                            isBusy = uiState.isBatchInstalling,
                            onUpdate = { viewModel.updateSingle(item) },
                            onOpenUrl = { url ->
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            },
                            onEdit = { editingApp = item.entity },
                            onDelete = { viewModel.deleteTrackedApp(item.entity.packageName) }
                        )
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddEditSourceDialog(
            onDismiss = { showAddDialog = false },
            onSave = { pkg, name, type, url, filter ->
                viewModel.saveTrackedApp(pkg, name, type, url, filter)
                showAddDialog = false
            }
        )
    }

    editingApp?.let { existing ->
        AddEditSourceDialog(
            initial = existing,
            onDismiss = { editingApp = null },
            onSave = { pkg, name, type, url, filter ->
                viewModel.saveTrackedApp(pkg, name, type, url, filter)
                editingApp = null
            }
        )
    }
}

@Composable
private fun PermissionWarningCard(onGrantClick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Allow \"Install unknown apps\" so S Appdater can install updates.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onGrantClick) {
                Text("Allow")
            }
        }
    }
}

@Composable
private fun TrackedAppCard(
    status: TrackedAppStatus,
    progressLabel: String?,
    isBusy: Boolean,
    onUpdate: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val entity = status.entity
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entity.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = entity.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                AssistChip(
                    onClick = onEdit,
                    label = { Text(entity.sourceType.displayLabel) }
                )
            }

            Spacer(Modifier.height(8.dp))

            val installedVer = status.installed?.versionName?.ifBlank { "v${status.installed.versionCode}" } ?: "Not installed"
            val remoteVer = entity.latestRemoteVersionName ?: "—"
            Text(
                text = "Installed: $installedVer  •  Latest: $remoteVer",
                style = MaterialTheme.typography.bodySmall
            )

            entity.lastError?.let { err ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            progressLabel?.let { stage ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stage,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit source")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Remove app")
                }
                Spacer(Modifier.width(4.dp))

                when {
                    status.requiresManualTelegramAction && entity.latestDownloadUrl != null -> {
                        OutlinedButton(onClick = { onOpenUrl(entity.latestDownloadUrl) }) {
                            Text("Open Telegram")
                        }
                    }
                    status.hasUpdate -> {
                        Button(enabled = !isBusy, onClick = onUpdate) {
                            Text(if (status.installed == null) "Install" else "Update")
                        }
                    }
                    else -> {
                        Text(
                            text = "Up to date",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        )
                    }
                }
            }
        }
    }
}
