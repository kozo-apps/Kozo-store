package com.kozo.gitstore.ui

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kozo.gitstore.KozoStoreApplication
import com.kozo.gitstore.data.local.model.StoredApkAsset
import com.kozo.gitstore.data.local.prefs.UserSettings
import com.kozo.gitstore.data.remote.ApiResult
import com.kozo.gitstore.data.remote.RateLimitInfo
import com.kozo.gitstore.domain.ApkArchiveInfo
import com.kozo.gitstore.domain.DownloadState
import com.kozo.gitstore.domain.InstallEffect
import com.kozo.gitstore.domain.InstallFlowEvent
import com.kozo.gitstore.domain.InstallFlowMachine
import com.kozo.gitstore.domain.InstallFlowState
import com.kozo.gitstore.domain.InstallJob
import com.kozo.gitstore.domain.InstalledPackageInfo
import com.kozo.gitstore.domain.InstallerStatus
import com.kozo.gitstore.domain.StoreApp
import com.kozo.gitstore.domain.SyncOutcome
import com.kozo.gitstore.system.ApkInstaller
import com.kozo.gitstore.system.DownloadResult
import com.kozo.gitstore.system.InstallEventBus
import com.kozo.gitstore.system.InstallerOperation
import com.kozo.gitstore.system.PublicDownloadsExporter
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
import java.util.concurrent.atomic.AtomicLong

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
    val installFlow: InstallFlowState = InstallFlowState.Idle,
    val snackbarMessage: String? = null,
    val infoDialogMessage: String? = null,
    val searchQuery: String = "",
    val activeFilter: AppFilter = AppFilter.ALL,
    val selectedAppForDetail: StoreApp? = null,
    val apkPickerApp: StoreApp? = null,
    val apkPickerCleanReinstall: Boolean = false,
    val linkPackageApp: StoreApp? = null,
    val installedPackagesForPicker: List<InstalledPackageInfo> = emptyList(),
    val isLoadingPackages: Boolean = false,
    val showUnknownSourcesDialog: Boolean = false
)

class StoreViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as KozoStoreApplication).container
    private val repository = container.repository
    private val packageInspector = container.packageInspector
    private val apkDownloader = container.apkDownloader
    private val sessionInstaller = container.sessionInstaller

    val settings: StateFlow<UserSettings?> = repository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val apps: StateFlow<List<StoreApp>> = repository.observeStoreApps()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _uiState = MutableStateFlow(StoreUiState())
    val uiState: StateFlow<StoreUiState> = _uiState.asStateFlow()

    private val opIdCounter = AtomicLong(1L)
    @Volatile
    private var activeOpId: Long = -1L
    private var pendingInstallJob: InstallJob? = null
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
        viewModelScope.launch {
            InstallEventBus.events.collect { callback ->
                if (callback.opId != activeOpId) return@collect
                when (callback.operation) {
                    InstallerOperation.INSTALL -> dispatch(
                        InstallFlowEvent.InstallResult(
                            status = callback.status,
                            message = callback.message
                        )
                    )
                    InstallerOperation.UNINSTALL -> dispatch(
                        InstallFlowEvent.UninstallResult(
                            status = callback.status,
                            message = callback.message
                        )
                    )
                }
            }
        }
    }

    fun onAppResumed() {
        repository.refreshInstalledPackageStates()
        val job = pendingInstallJob
        if (job != null && packageInspector.canRequestPackageInstalls()) {
            pendingInstallJob = null
            _uiState.update { it.copy(showUnknownSourcesDialog = false) }
            executeStartInstall(job)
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

    fun requestInstallOrUpdate(app: StoreApp, cleanReinstall: Boolean = false) {
        if (_uiState.value.downloadState is DownloadState.Downloading ||
            _uiState.value.installFlow !is InstallFlowState.Idle
        ) {
            _uiState.update { it.copy(snackbarMessage = "Another installation is in progress.") }
            return
        }
        if (app.apkAssets.size > 1) {
            _uiState.update {
                it.copy(
                    apkPickerApp = app,
                    apkPickerCleanReinstall = cleanReinstall
                )
            }
        } else {
            startDownloadAndInstall(app, app.primaryAsset, cleanReinstall = cleanReinstall)
        }
    }

    fun requestCleanReinstall(app: StoreApp) {
        requestInstallOrUpdate(app, cleanReinstall = true)
    }

    fun dismissApkPicker() {
        _uiState.update { it.copy(apkPickerApp = null, apkPickerCleanReinstall = false) }
    }

    fun startDownloadAndInstall(
        app: StoreApp,
        asset: StoredApkAsset,
        cleanReinstall: Boolean = _uiState.value.apkPickerCleanReinstall
    ) {
        _uiState.update { it.copy(apkPickerApp = null, apkPickerCleanReinstall = false) }
        activeDownloadJob?.cancel()
        activeDownloadJob = viewModelScope.launch {
            val currentSettings = container.preferences.getSettings()
            val pat = currentSettings.githubPat.ifBlank { null }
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
                        repository.linkDownloadedPackage(
                            repoFullName = app.repoFullName,
                            packageName = archiveInfo.packageName
                        )
                    }

                    val targetPackage = archiveInfo?.packageName ?: app.mappedPackageName
                    val selfPackage = getApplication<Application>().packageName
                    val isSelfUpdate = targetPackage == selfPackage
                    val targetInstalled = targetPackage?.let {
                        packageInspector.getInstalledPackageInfo(it) != null
                    } ?: false

                    val job = InstallJob(
                        repoFullName = app.repoFullName,
                        repoName = app.repoName,
                        releaseTag = app.latestTag,
                        apkPath = result.file.absolutePath,
                        packageName = targetPackage,
                        versionCode = archiveInfo?.versionCode,
                        versionName = archiveInfo?.versionName,
                        isSelfUpdate = isSelfUpdate
                    )

                    val latestSettings = container.preferences.getSettings()
                    dispatch(
                        InstallFlowEvent.DownloadCompleted(
                            job = job,
                            targetInstalled = targetInstalled,
                            cleanReinstall = cleanReinstall || latestSettings.cleanReinstallOnUpdate,
                            skipConfirm = latestSettings.skipCleanReinstallConfirm
                        )
                    )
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

    fun confirmUninstall(skipFuture: Boolean) {
        viewModelScope.launch {
            if (skipFuture) {
                repository.setSkipCleanReinstallConfirm(true)
            }
            dispatch(InstallFlowEvent.UserConfirmedUninstall)
        }
    }

    fun cancelInstallFlow() {
        pendingInstallJob = null
        _uiState.update { it.copy(showUnknownSourcesDialog = false) }
        dispatch(InstallFlowEvent.UserCancelled)
    }

    fun exportSelfUpdateToDownloads() {
        val state = _uiState.value.installFlow as? InstallFlowState.SelfUpdateConflict ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val job = state.job
        val displayName = sanitizeExportFileName(job.releaseTag)
        viewModelScope.launch {
            val exportResult = withContext(Dispatchers.IO) {
                PublicDownloadsExporter.exportToDownloads(
                    context = getApplication(),
                    source = File(job.apkPath),
                    displayName = displayName
                )
            }
            exportResult.onSuccess { location ->
                showSelfUpdateExportedDialog(location)
                dispatch(InstallFlowEvent.SelfUpdateExported)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(snackbarMessage = "Failed to copy APK: ${err.localizedMessage ?: "Unknown error"}")
                }
            }
        }
    }

    fun exportSelfUpdateToUri(uri: Uri) {
        val state = _uiState.value.installFlow as? InstallFlowState.SelfUpdateConflict ?: return
        val job = state.job
        viewModelScope.launch {
            val exportResult = withContext(Dispatchers.IO) {
                PublicDownloadsExporter.exportToUri(
                    context = getApplication(),
                    source = File(job.apkPath),
                    uri = uri
                )
            }
            exportResult.onSuccess {
                showSelfUpdateExportedDialog("selected location")
                dispatch(InstallFlowEvent.SelfUpdateExported)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(snackbarMessage = "Failed to save APK: ${err.localizedMessage ?: "Unknown error"}")
                }
            }
        }
    }

    fun dismissInfoDialog() {
        _uiState.update { it.copy(infoDialogMessage = null) }
    }

    fun dismissUnknownSourcesDialog() {
        pendingInstallJob = null
        _uiState.update { it.copy(showUnknownSourcesDialog = false) }
        dispatch(InstallFlowEvent.UserCancelled)
    }

    fun openUnknownSourcesSettings() {
        val intent = ApkInstaller.buildUnknownSourcesSettingsIntent(getApplication())
        runCatching { getApplication<Application>().startActivity(intent) }
            .onFailure {
                pendingInstallJob = null
                _uiState.update {
                    it.copy(
                        showUnknownSourcesDialog = false,
                        snackbarMessage = "Could not open Unknown App Sources settings."
                    )
                }
                dispatch(InstallFlowEvent.UserCancelled)
            }
    }

    private fun showSelfUpdateExportedDialog(location: String) {
        _uiState.update {
            it.copy(
                infoDialogMessage = "Saved to $location. To update Kozo Store manually:\n" +
                    "1) Uninstall Kozo Store (saved username/token and mappings will be lost).\n" +
                    "2) Open Files → Downloads and tap the APK to install."
            )
        }
    }

    private fun dispatch(event: InstallFlowEvent) {
        val transition = InstallFlowMachine.reduce(_uiState.value.installFlow, event)
        _uiState.update { it.copy(installFlow = transition.state) }

        transition.effects.forEach { effect ->
            when (effect) {
                is InstallEffect.StartInstall -> executeStartInstall(effect.job)
                is InstallEffect.StartUninstall -> executeStartUninstall(effect.job)
                is InstallEffect.DeleteApk -> runCatching { File(effect.path).delete() }
                is InstallEffect.RecordInstalledMapping -> {
                    val job = effect.job
                    val pkg = job.packageName
                    val code = job.versionCode
                    if (!pkg.isNullOrBlank() && code != null) {
                        viewModelScope.launch {
                            repository.recordDownloadedApkMapping(
                                repoFullName = job.repoFullName,
                                releaseTag = job.releaseTag,
                                archiveInfo = ApkArchiveInfo(
                                    packageName = pkg,
                                    versionCode = code,
                                    versionName = job.versionName
                                )
                            )
                        }
                    }
                }
            }
        }

        val finalState = transition.state
        if (finalState is InstallFlowState.Completed) {
            _uiState.update { it.copy(snackbarMessage = finalState.message) }
            dispatch(InstallFlowEvent.Acknowledge)
        }
    }

    private fun executeStartInstall(job: InstallJob) {
        if (!packageInspector.canRequestPackageInstalls()) {
            pendingInstallJob = job
            _uiState.update { it.copy(showUnknownSourcesDialog = true) }
            return
        }
        val apkFile = File(job.apkPath)
        if (!apkFile.exists()) {
            dispatch(InstallFlowEvent.InstallResult(InstallerStatus.FAILURE, "Cached APK file is missing."))
            return
        }
        val opId = opIdCounter.getAndIncrement()
        activeOpId = opId
        viewModelScope.launch {
            val result = sessionInstaller.install(
                apkFile = apkFile,
                packageName = job.packageName,
                opId = opId
            )
            result.onFailure { err ->
                if (activeOpId == opId) {
                    dispatch(
                        InstallFlowEvent.InstallResult(
                            status = InstallerStatus.FAILURE,
                            message = err.localizedMessage ?: "Unable to start install session."
                        )
                    )
                }
            }
        }
    }

    private fun executeStartUninstall(job: InstallJob) {
        val pkg = job.packageName
        if (pkg.isNullOrBlank() || job.isSelfUpdate) {
            dispatch(InstallFlowEvent.UninstallResult(InstallerStatus.FAILURE, "Uninstall not permitted."))
            return
        }
        val opId = opIdCounter.getAndIncrement()
        activeOpId = opId
        sessionInstaller.uninstall(pkg, opId).onFailure { err ->
            if (activeOpId == opId) {
                dispatch(
                    InstallFlowEvent.UninstallResult(
                        status = InstallerStatus.FAILURE,
                        message = err.localizedMessage ?: "Unable to start uninstall."
                    )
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

    fun setCleanReinstallOnUpdate(enabled: Boolean) {
        viewModelScope.launch {
            repository.setCleanReinstallOnUpdate(enabled)
            _uiState.update {
                it.copy(
                    settingsMessage = if (enabled) {
                        "Clean reinstall enabled: installed apps (except Kozo Store) will be uninstalled before updating."
                    } else {
                        "Clean reinstall disabled: updates will install in-place with conflict recovery."
                    },
                    settingsError = null
                )
            }
        }
    }

    fun resetSkipCleanReinstallConfirm() {
        viewModelScope.launch {
            repository.setSkipCleanReinstallConfirm(false)
            _uiState.update {
                it.copy(
                    settingsMessage = "Clean reinstall data-loss confirmation re-enabled.",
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

    companion object {
        fun sanitizeExportFileName(releaseTag: String): String {
            val safeTag = releaseTag.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "latest" }
            return "kozo-store-$safeTag.apk"
        }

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
