package com.sappdater.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sappdater.data.local.SourceType
import com.sappdater.data.local.TrackedAppEntity

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddEditSourceDialog(
    initial: TrackedAppEntity? = null,
    onDismiss: () -> Unit,
    onSave: (
        packageName: String,
        displayName: String,
        sourceType: SourceType,
        sourceUrl: String,
        assetFilterRegex: String?
    ) -> Unit
) {
    var packageName by remember { mutableStateOf(initial?.packageName.orEmpty()) }
    var displayName by remember { mutableStateOf(initial?.displayName.orEmpty()) }
    var sourceType by remember { mutableStateOf(initial?.sourceType ?: SourceType.GITHUB_RELEASE) }
    var sourceUrl by remember { mutableStateOf(initial?.sourceUrl.orEmpty()) }
    var assetFilter by remember { mutableStateOf(initial?.assetFilterRegex.orEmpty()) }

    val urlPlaceholder = when (sourceType) {
        SourceType.GITHUB_RELEASE -> "owner/repo or https://github.com/owner/repo"
        SourceType.WEB_DIRECT_APK -> "https://example.com/latest/app.apk"
        SourceType.WEB_HTML_PAGE -> "https://example.com/downloads"
        SourceType.TELEGRAM_PUBLIC_CHANNEL -> "https://t.me/s/channel_name or @channel"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Track New App" else "Edit Source") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Source Type", style = MaterialTheme.typography.labelMedium)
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
                    value = packageName,
                    onValueChange = { packageName = it },
                    enabled = initial == null,
                    label = { Text("Android Package Name") },
                    placeholder = { Text("com.example.app") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text("App Name") },
                    placeholder = { Text("Eco Music / S Locker / CapCut") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = sourceUrl,
                    onValueChange = { sourceUrl = it },
                    label = { Text("Source URL / Repo") },
                    placeholder = { Text(urlPlaceholder) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = assetFilter,
                    onValueChange = { assetFilter = it },
                    label = { Text("APK Filter (optional regex/keyword)") },
                    placeholder = { Text("e.g. arm64 or CapCut") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = packageName.isNotBlank() && sourceUrl.isNotBlank(),
                onClick = {
                    onSave(
                        packageName.trim(),
                        displayName.trim(),
                        sourceType,
                        sourceUrl.trim(),
                        assetFilter.trim().ifBlank { null }
                    )
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
