package com.sappdater.ui.home

import android.app.Application
import android.content.pm.PackageManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sappdater.BuildConfig
import com.sappdater.SAppdaterApp
import com.sappdater.data.install.BatchInstallItemResult
import com.sappdater.data.local.SourceType
import com.sappdater.domain.TrackedAppStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

data class HomeUiState(
    val isRefreshing: Boolean = false,
    val isBatchInstalling: Boolean = false,
    val activeProgressByPackage: Map<String, String> = emptyMap(),
    val statusBanner: String? = null,
    val canInstallUnknownApps: Boolean = false,
    val shizukuInstalled: Boolean = false,
    val shizukuAuthorized: Boolean = false,
    val preferShizuku: Boolean = true
)

class HomeViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as SAppdaterApp
    private val repository = app.container.repository
    private val installer = app.container.installerEngine

    val apps: StateFlow<List<TrackedAppStatus>> = repository.observeStatuses()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        _uiState.update {
            it.copy(shizukuAuthorized = grantResult == PackageManager.PERMISSION_GRANTED)
        }
    }

    init {
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuPermissionListener) }
        refreshPermissions()
        viewModelScope.launch {
            repository.ensureSelfTracked(BuildConfig.APPLICATION_ID)
            refreshAll()
        }
    }

    override fun onCleared() {
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener) }
        super.onCleared()
    }

    fun refreshPermissions() {
        _uiState.update {
            it.copy(
                canInstallUnknownApps = installer.canRequestPackageInstalls(),
                shizukuInstalled = installer.isShizukuAvailable(),
                shizukuAuthorized = installer.isShizukuReady()
            )
        }
    }

    fun requestShizukuPermission() {
        installer.requestShizukuPermission()
    }

    fun togglePreferShizuku(enabled: Boolean) {
        _uiState.update { it.copy(preferShizuku = enabled) }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun refreshAll() {
        if (_uiState.value.isRefreshing) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true, statusBanner = null) }
            runCatching { repository.refreshAll() }
                .onFailure { ex ->
                    _uiState.update { it.copy(statusBanner = ex.message ?: "Refresh failed") }
                }
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    fun saveTrackedApp(
        packageName: String,
        displayName: String,
        sourceType: SourceType,
        sourceUrl: String,
        assetFilterRegex: String?
    ) {
        viewModelScope.launch {
            repository.upsertTrackedApp(
                packageName = packageName,
                displayName = displayName,
                sourceType = sourceType,
                sourceUrl = sourceUrl,
                assetFilterRegex = assetFilterRegex,
                pinnedCertSha256 = null
            )
            repository.refreshByPackage(packageName.trim())
        }
    }

    fun deleteTrackedApp(packageName: String) {
        viewModelScope.launch {
            repository.removeTrackedApp(packageName)
        }
    }

    fun updateSingle(target: TrackedAppStatus) {
        updateBatch(listOf(target))
    }

    fun updateAll() {
        val ready = apps.value
            .filter { it.hasUpdate && !it.requiresManualTelegramAction }
            .sortedBy { it.entity.packageName == BuildConfig.APPLICATION_ID }
        if (ready.isEmpty()) {
            _uiState.update { it.copy(statusBanner = "All direct-download apps are up to date") }
            return
        }
        updateBatch(ready)
    }

    private fun updateBatch(targets: List<TrackedAppStatus>) {
        if (_uiState.value.isBatchInstalling) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBatchInstalling = true, statusBanner = null) }
            val results = installer.installBatch(
                targets = targets,
                preferShizuku = _uiState.value.preferShizuku
            ) { pkg, stage ->
                _uiState.update { state ->
                    state.copy(activeProgressByPackage = state.activeProgressByPackage + (pkg to stage))
                }
            }

            val okCount = results.count { it is BatchInstallItemResult.Installed }
            val failures = results.filterIsInstance<BatchInstallItemResult.Failed>()
            val summary = buildString {
                if (okCount > 0) append("Updated $okCount app${if (okCount > 1) "s" else ""}. ")
                if (failures.isNotEmpty()) {
                    append(failures.joinToString("; ") { "${it.packageName}: ${it.reason}" })
                }
            }.trim().ifBlank { null }

            _uiState.update {
                it.copy(
                    isBatchInstalling = false,
                    activeProgressByPackage = emptyMap(),
                    statusBanner = summary
                )
            }
            repository.refreshAll()
        }
    }
}
