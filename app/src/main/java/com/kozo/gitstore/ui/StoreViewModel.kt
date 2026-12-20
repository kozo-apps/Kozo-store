package com.kozo.gitstore.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kozo.gitstore.KozoStoreApplication
import com.kozo.gitstore.data.local.model.StoredApkAsset
import com.kozo.gitstore.data.local.prefs.UserSettings
import com.kozo.gitstore.data.remote.ApiResult
import com.kozo.gitstore.data.remote.RateLimitInfo
import com.kozo.gitstore.domain.DownloadState
import com.kozo.gitstore.domain.InstallStatus
import com.kozo.gitstore.domain.InstalledPackageInfo
import com.kozo.gitstore.domain.StoreApp
import com.kozo.gitstore.domain.SyncOutcome
import com.kozo.gitstore.system.ApkInstaller
import com.kozo.gitstore.system.DownloadResult
import com.kozo.gitstore.worker.UpdateWorkScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class AppFilter(val label: String) {
    ALL("All"),
    UPDATES("Updates"),
    INSTALLED("Installed")
}

data class StoreUiState(
    val isSyncing: Boolean = false,
    val isValidatingAccount: Boolean = false,
    val onboardingError: String? = null,
    val settingsMessage: String? = null,
    val settingsError: String? = null,
    val syncError: String? = null,
    val rateLimitResetEpochSeconds: Long? = null,
    val rateLimitInfo: RateLimitInfo? = null,
    val lastSyncFrom304: Boolean = false,
    val downloadState: DownloadState = DownloadState.Idle,
    val snackbarMessage: String? = null,
    val searchQuery: String = "",
    val activeFilter: AppFilter = AppFilter.ALL,
    val selectedAppForDetail: StoreApp? = null,
    val apkPickerApp: StoreApp? = null,
    val linkPackageApp: StoreApp? = null,
    val installedPackagesForPicker: List<InstalledPackageInfo> = emptyList(),
    val isLoadingPackages: Boolean = false,
    val showUnknownSourcesDialog: Boolean = false,
    val pendingInstallApkPath: String? = null
)

class StoreViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as KozoStoreApplication).container
    private val repository = container.repository
    private val packageInspector = container.packageInspector
    private val apkDownloader = container.apkDownloader

    val settings: StateFlow<UserSettings?> = repository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val apps: StateFlow<List<StoreApp>> = repository.observeStoreApps()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _uiState = MutableStateFlow(StoreUiState())
    val uiState: StateFlow<StoreUiState> = _uiState.asStateFlow()

    private var activeDownloadJob: Job? = null
    private var initialSyncTriggered = false

    init {
        viewModelScope.launch {
            repository.settingsFlow.collect { userSettings ->
                if (userSettings.isConfigured && !initialSyncTriggered) {
                    initialSyncTriggered = true
                    UpdateWorkScheduler.syncSchedule(
                        context = getApplication(),
                        enabled = userSettings.backgroundCheckEnabled,
                        intervalHours = userSettings.backgroundCheckIntervalHours
                    )
                    refreshStore()
                }
            }
        }
    }

    fun onAppResumed() {
        repository.refreshInstalledPackageStates()
        val pendingPath = _uiState.value.pendingInstallApkPath
        if (pendingPath != null && packageInspector.canRequestPackageInstalls()) {
            val file = File(pendingPath)
            _uiState.update {
                it.copy(
                    pendingInstallApkPath = null,
                    showUnknownSourcesDialog = false
                )
            }
            if (file.exists()) {
                launchInstaller(file)
            }
        }
    }

    fun validateAndCompleteOnboarding(username: String, optionalPat: String) {
        if (_uiState.value.isValidatingAccount) return
        viewModelScope.launch {
            _uiState.update { it.copy(isValidatingAccount = true, onboardingError = null) }
            val result = repository.validateAndSaveAccount(
                username = username,
                pat = optionalPat,
                updatePat = true
            )
            when (result) {
                is ApiResult.Success -> {
                    val currentSettings = container.preferences.getSettings()
                    UpdateWorkScheduler.syncSchedule(
                        context = getApplication(),
                        enabled = currentSettings.backgroundCheckEnabled,
                        intervalHours = currentSettings.backgroundCheckIntervalHours
                    )
                    initialSyncTriggered = true
                    _uiState.update {
                        it.copy(
                            isValidatingAccount = false,
                            onboardingError = null,
                            rateLimitInfo = result.rateLimit
                        )
                    }
                    refreshStore()
                }

                is ApiResult.NotFound -> {
                    _uiState.update {
                        it.copy(isValidatingAccount = false, onboardingError = result.message)
                    }
                }

                is ApiResult.RateLimited -> {
                    val resetStr = formatResetTime(result.resetEpochSeconds)
                    _uiState.update {
                        it.copy(
                            isValidatingAccount = false,
                            onboardingError = "${result.message} Rate limit resets at $resetStr. You can add an optional GitHub PAT below to raise the limit.",
                            rateLimitResetEpochSeconds = result.resetEpochSeconds,
                            rateLimitInfo = result.rateLimit
                        )
                    }
                }

                is ApiResult.Error -> {
                    _uiState.update {
                        it.copy(isValidatingAccount = false, onboardingError = result.message)
                    }
                }
            }
        }
    }

    fun refreshStore(fromSettings: Boolean = false) {
        if (_uiState.value.isSyncing) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSyncing = true,
                    syncError = null,
                    rateLimitResetEpochSeconds = null,
                    settingsMessage = if (fromSettings) null else it.settingsMessage,
                    settingsError = if (fromSettings) null else it.settingsError
                )
            }
            when (val outcome = repository.syncRepositories()) {
                is SyncOutcome.Success -> {
                    val msg = buildString {
                        append("Synced ${outcome.appCount} APK ")
                        append(if (outcome.appCount == 1) "app" else "apps")
                        if (outcome.updatesAvailable.isNotEmpty()) {
                            append(" • ${outcome.updatesAvailable.size} update")
                            if (outcome.updatesAvailable.size > 1) append("s")
                            append(" available")
                        }
                        if (outcome.allCached304) {
                            append(" (304 cache hit)")
                        }
                    }
                    _uiState.update {
                        it.copy(
                            isSyncing = false,
                            syncError = null,
                            rateLimitResetEpochSeconds = null,
                            rateLimitInfo = outcome.rateLimit ?: it.rateLimitInfo,
                            lastSyncFrom304 = outcome.allCached304,
                            settingsMessage = if (fromSettings) msg else it.settingsMessage,
                            snackbarMessage = if (!fromSettings && outcome.updatesAvailable.isNotEmpty()) {
                                "${outcome.updatesAvailable.size} update(s) available"
                            } else {
                                it.snackbarMessage
                            }
                        )
                    }
                }

                is SyncOutcome.RateLimited -> {
                    val resetStr = formatResetTime(outcome.resetEpochSeconds)
                    val fullMsg = "${outcome.message} Resets at $resetStr. Add a GitHub PAT in Settings for 5,000 req/hr."
                    _uiState.update {
                        it.copy(
                            isSyncing = false,
                            syncError = fullMsg,
                            rateLimitResetEpochSeconds = outcome.resetEpochSeconds,
                            rateLimitInfo = outcome.rateLimit ?: it.rateLimitInfo,
                            settingsError = if (fromSettings) fullMsg else it.settingsError
                        )
                    }
                }

                is SyncOutcome.Error -> {
                    _uiState.update {
                        it.copy(
                            isSyncing = false,
                            syncError = outcome.message,
                            settingsError = if (fromSettings) outcome.message else it.settingsError
                        )
                    }
                }
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun setFilter(filter: AppFilter) {
        _uiState.update { it.copy(activeFilter = filter) }
    }

    fun openAppDetail(app: StoreApp) {
        _uiState.update { it.copy(selectedAppForDetail = app) }
    }

    fun dismissAppDetail() {
        _uiState.update { it.copy(selectedAppForDetail = null) }
    }

    fun requestInstallOrUpdate(app: StoreApp) {
        if (_uiState.value.downloadState is DownloadState.Downloading) {
            _uiState.update { it.copy(snackbarMessage = "Another APK download is already in progress.") }
            return
        }
        if (app.apkAssets.size > 1) {
            _uiState.update { it.copy(apkPickerApp = app) }
        } else {
            startDownloadAndInstall(app, app.primaryAsset)
        }
    }

    fun dismissApkPicker() {
        _uiState.update { it.copy(apkPickerApp = null) }
    }

    fun startDownloadAndInstall(app: StoreApp, asset: StoredApkAsset) {
        _uiState.update { it.copy(apkPickerApp = null) }
        activeDownloadJob?.cancel()
        activeDownloadJob = viewModelScope.launch {
            val pat = container.preferences.getSettings().githubPat.ifBlank { null }
            _uiState.update {
                it.copy(
                    downloadState = DownloadState.Downloading(
                        repoFullName = app.repoFullName,
                        assetName = asset.name,
                        bytesRead = 0L,
                        totalBytes = asset.sizeBytes
                    )
                )
            }

            val result = apkDownloader.downloadApk(
                url = asset.downloadUrl,
                assetName = asset.name,
                pat = pat
            ) { bytesRead, totalBytes ->
                val effectiveTotal = if (totalBytes > 0L) totalBytes else asset.sizeBytes
                _uiState.update {
                    it.copy(
                        downloadState = DownloadState.Downloading(
                            repoFullName = app.repoFullName,
                            assetName = asset.name,
                            bytesRead = bytesRead,
                            totalBytes = effectiveTotal
                        )
                    )
                }
            }

            _uiState.update { it.copy(downloadState = DownloadState.Idle) }

            when (result) {
                is DownloadResult.Success -> {
                    val archiveInfo = withContext(Dispatchers.IO) {
                        packageInspector.parseApkArchive(result.file)
                    }
                    if (archiveInfo != null) {
                        repository.recordDownloadedApkMapping(
                            repoFullName = app.repoFullName,
                            releaseTag = app.latestTag,
                            archiveInfo = archiveInfo
                        )
                    }

                    if (!packageInspector.canRequestPackageInstalls()) {
                        _uiState.update {
                            it.copy(
                                showUnknownSourcesDialog = true,
                                pendingInstallApkPath = result.file.absolutePath
                            )
                        }
                    } else {
                        launchInstaller(result.file)
                    }
                }

                is DownloadResult.Cancelled -> {
                    _uiState.update { it.copy(snackbarMessage = "Download cancelled.") }
                }

                is DownloadResult.Error -> {
                    _uiState.update { it.copy(snackbarMessage = result.message) }
                }
            }
        }
    }

    fun cancelDownload() {
        apkDownloader.cancelActiveDownload()
        activeDownloadJob?.cancel()
        activeDownloadJob = null
        _uiState.update {
            it.copy(
                downloadState = DownloadState.Idle,
                snackbarMessage = "Download cancelled."
            )
        }
    }

    fun dismissUnknownSourcesDialog() {
        _uiState.update {
            it.copy(showUnknownSourcesDialog = false, pendingInstallApkPath = null)
        }
    }

    fun openUnknownSourcesSettings() {
        val intent = ApkInstaller.buildUnknownSourcesSettingsIntent(getApplication())
        runCatching { getApplication<Application>().startActivity(intent) }
            .onFailure {
                _uiState.update {
                    it.copy(
                        showUnknownSourcesDialog = false,
                        snackbarMessage = "Could not open Unknown App Sources settings."
                    )
                }
            }
    }

    fun launchInstalledApp(app: StoreApp) {
        val pkg = app.mappedPackageName ?: return
        val intent = packageInspector.getLaunchIntent(pkg)
        if (intent != null) {
            runCatching { getApplication<Application>().startActivity(intent) }
                .onFailure {
                    _uiState.update { it.copy(snackbarMessage = "Unable to launch $pkg.") }
                }
        } else {
            _uiState.update { it.copy(snackbarMessage = "No launcher activity found for $pkg.") }
        }
    }

    fun openLinkPackageDialog(app: StoreApp) {
        _uiState.update {
            it.copy(
                linkPackageApp = app,
                isLoadingPackages = true,
                installedPackagesForPicker = emptyList()
            )
        }
        viewModelScope.launch {
            val packages = withContext(Dispatchers.IO) {
                packageInspector.getInstalledPackages()
            }
            _uiState.update {
                it.copy(
                    isLoadingPackages = false,
                    installedPackagesForPicker = packages
                )
            }
        }
    }

    fun dismissLinkPackageDialog() {
        _uiState.update { it.copy(linkPackageApp = null) }
    }

    fun linkInstalledPackage(app: StoreApp, pkg: InstalledPackageInfo) {
        viewModelScope.launch {
            repository.linkPackageManually(app.repoFullName, pkg)
            _uiState.update {
                it.copy(
                    linkPackageApp = null,
                    selectedAppForDetail = null,
                    snackbarMessage = "Linked ${app.repoName} to ${pkg.packageName}"
                )
            }
        }
    }

    fun unlinkInstalledPackage(app: StoreApp) {
        viewModelScope.launch {
            repository.unlinkPackage(app.repoFullName)
            _uiState.update {
                it.copy(
                    selectedAppForDetail = null,
                    snackbarMessage = "Unlinked package for ${app.repoName}"
                )
            }
        }
    }

    fun updateUsernameFromSettings(newUsername: String) {
        if (_uiState.value.isValidatingAccount) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isValidatingAccount = true,
                    settingsError = null,
                    settingsMessage = null
                )
            }
            when (val res = repository.validateAndSaveAccount(newUsername, updatePat = false)) {
                is ApiResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isValidatingAccount = false,
                            settingsMessage = "Connected to @${res.data.login}. Syncing repositories…",
                            rateLimitInfo = res.rateLimit
                        )
                    }
                    refreshStore(fromSettings = true)
                }

                is ApiResult.NotFound -> {
                    _uiState.update {
                        it.copy(isValidatingAccount = false, settingsError = res.message)
                    }
                }

                is ApiResult.RateLimited -> {
                    val resetStr = formatResetTime(res.resetEpochSeconds)
                    _uiState.update {
                        it.copy(
                            isValidatingAccount = false,
                            settingsError = "${res.message} Resets at $resetStr.",
                            rateLimitResetEpochSeconds = res.resetEpochSeconds,
                            rateLimitInfo = res.rateLimit
                        )
                    }
                }

                is ApiResult.Error -> {
                    _uiState.update {
                        it.copy(isValidatingAccount = false, settingsError = res.message)
                    }
                }
            }
        }
    }

    fun savePatFromSettings(rawPat: String) {
        viewModelScope.launch {
            repository.savePat(rawPat)
            val msg = if (rawPat.isBlank()) {
                "GitHub token cleared (using unauthenticated API with ETag caching)."
            } else {
                "GitHub Personal Access Token saved securely."
            }
            _uiState.update { it.copy(settingsMessage = msg, settingsError = null) }
        }
    }

    fun updateBackgroundSchedule(enabled: Boolean, intervalHours: Long? = null) {
        viewModelScope.launch {
            val current = container.preferences.getSettings()
            val targetInterval = intervalHours ?: current.backgroundCheckIntervalHours
            repository.updateBackgroundCheck(enabled, targetInterval)
            UpdateWorkScheduler.syncSchedule(
                context = getApplication(),
                enabled = enabled,
                intervalHours = targetInterval
            )
            _uiState.update {
                it.copy(
                    settingsMessage = if (enabled) {
                        "Background update checks enabled every ${targetInterval}h."
                    } else {
                        "Background update checks disabled."
                    },
                    settingsError = null
                )
            }
        }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun clearSettingsFeedback() {
        _uiState.update { it.copy(settingsMessage = null, settingsError = null) }
    }

    private fun launchInstaller(apkFile: File) {
        ApkInstaller.launchSystemInstaller(getApplication(), apkFile).onFailure { err ->
            _uiState.update {
                it.copy(snackbarMessage = "Failed to launch installer: ${err.localizedMessage}")
            }
        }
    }

    companion object {
        fun formatResetTime(epochSeconds: Long?): String {
            if (epochSeconds == null || epochSeconds <= 0L) return "soon"
            return runCatching {
                val formatter = DateTimeFormatter.ofPattern("HH:mm:ss z", Locale.getDefault())
                Instant.ofEpochSecond(epochSeconds)
                    .atZone(ZoneId.systemDefault())
                    .format(formatter)
            }.getOrDefault("soon")
        }

        fun formatTimestamp(epochMs: Long): String {
            if (epochMs <= 0L) return "Never"
            return runCatching {
                val formatter = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.getDefault())
                Instant.ofEpochMilli(epochMs)
                    .atZone(ZoneId.systemDefault())
                    .format(formatter)
            }.getOrDefault("Unknown")
        }
    }
}
