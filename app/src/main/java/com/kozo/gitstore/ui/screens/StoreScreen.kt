package com.kozo.gitstore.ui.screens

import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Launch
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.kozo.gitstore.data.local.model.StoredApkAsset
import com.kozo.gitstore.domain.ApkAssetSelector
import com.kozo.gitstore.domain.DownloadState
import com.kozo.gitstore.domain.InstallFlowState
import com.kozo.gitstore.domain.InstallStatus
import com.kozo.gitstore.domain.InstalledPackageInfo
import com.kozo.gitstore.domain.StoreApp
import com.kozo.gitstore.domain.UninstallReason
import com.kozo.gitstore.ui.AppFilter
import com.kozo.gitstore.ui.StoreUiState
import com.kozo.gitstore.ui.StoreViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoreScreen(
    username: String,
    apps: List<StoreApp>,
    uiState: StoreUiState,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onFilterChange: (AppFilter) -> Unit,
    onOpenDetail: (StoreApp) -> Unit,
    onDismissDetail: () -> Unit,
    onInstallOrUpdate: (StoreApp) -> Unit,
    onCleanReinstall: (StoreApp) -> Unit,
    onPickApkAsset: (StoreApp, StoredApkAsset) -> Unit,
    onDismissApkPicker: () -> Unit,
    onCancelDownload: () -> Unit,
    onLaunchApp: (StoreApp) -> Unit,
    onOpenLinkPackage: (StoreApp) -> Unit,
    onDismissLinkPackage: () -> Unit,
    onSelectLinkPackage: (StoreApp, InstalledPackageInfo) -> Unit,
    onUnlinkPackage: (StoreApp) -> Unit,
    onOpenUnknownSourcesSettings: () -> Unit,
    onDismissUnknownSourcesDialog: () -> Unit,
    onConfirmUninstall: (skipFuture: Boolean) -> Unit,
    onCancelInstallFlow: () -> Unit,
    onExportSelfUpdateToDownloads: () -> Unit,
    onExportSelfUpdateToUri: (Uri) -> Unit,
    onDismissInfoDialog: () -> Unit,
    onSnackbarShown: () -> Unit
) {
    val context = LocalContext.current
    val selfPackage = context.packageName
    val isBusy = uiState.downloadState is DownloadState.Downloading ||
        uiState.installFlow !is InstallFlowState.Idle
    val snackbarHostState = remember { SnackbarHostState() }

    val saveSelfUpdateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri ->
        if (uri != null) {
            onExportSelfUpdateToUri(uri)
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            onSnackbarShown()
        }
    }

    val updatesCount = remember(apps) { apps.count { it.installStatus == InstallStatus.UPDATE_AVAILABLE } }
    val installedCount = remember(apps) { apps.count { it.installStatus != InstallStatus.NOT_INSTALLED } }

    val filteredApps = remember(apps, uiState.searchQuery, uiState.activeFilter) {
        val q = uiState.searchQuery.trim()
        apps.filter { app ->
            val matchesFilter = when (uiState.activeFilter) {
                AppFilter.ALL -> true
                AppFilter.UPDATES -> app.installStatus == InstallStatus.UPDATE_AVAILABLE
                AppFilter.INSTALLED -> app.installStatus != InstallStatus.NOT_INSTALLED
            }
            val matchesQuery = q.isEmpty() ||
                app.repoName.contains(q, ignoreCase = true) ||
                app.description.contains(q, ignoreCase = true) ||
                app.latestTag.contains(q, ignoreCase = true)
            matchesFilter && matchesQuery
        }.sortedWith(
            compareByDescending<StoreApp> { it.installStatus == InstallStatus.UPDATE_AVAILABLE }
                .thenBy { it.repoName.lowercase() }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Kozo Store",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "@$username",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onRefresh, enabled = !uiState.isSyncing) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh repositories")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = uiState.isSyncing,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                when (val flow = uiState.installFlow) {
                    is InstallFlowState.Uninstalling -> InstallProgressBanner(
                        title = "Uninstalling ${flow.job.packageName ?: flow.job.repoName}…",
                        subtitle = "Confirm uninstall in the system dialog to continue installing ${flow.job.releaseTag}."
                    )

                    is InstallFlowState.Installing -> InstallProgressBanner(
                        title = "Installing ${flow.job.repoName} ${flow.job.releaseTag}…",
                        subtitle = "Confirm installation in the system prompt if shown."
                    )

                    else -> Unit
                }

                if (!uiState.syncError.isNullOrBlank()) {
                    ErrorOrRateLimitBanner(
                        message = uiState.syncError,
                        isRateLimit = uiState.rateLimitResetEpochSeconds != null,
                        onRetry = onRefresh,
                        onOpenSettings = onOpenSettings
                    )
                }

                if (apps.isNotEmpty()) {
                    OutlinedTextField(
                        value = uiState.searchQuery,
                        onValueChange = onSearchQueryChange,
                        placeholder = { Text("Search APK repositories…") },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        trailingIcon = {
                            if (uiState.searchQuery.isNotEmpty()) {
                                IconButton(onClick = { onSearchQueryChange("") }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = uiState.activeFilter == AppFilter.ALL,
                            onClick = { onFilterChange(AppFilter.ALL) },
                            label = { Text("All (${apps.size})") }
                        )
                        FilterChip(
                            selected = uiState.activeFilter == AppFilter.UPDATES,
                            onClick = { onFilterChange(AppFilter.UPDATES) },
                            label = { Text("Updates ($updatesCount)") }
                        )
                        FilterChip(
                            selected = uiState.activeFilter == AppFilter.INSTALLED,
                            onClick = { onFilterChange(AppFilter.INSTALLED) },
                            label = { Text("Installed ($installedCount)") }
                        )
                    }
                }

                when {
                    apps.isEmpty() && uiState.isSyncing -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator()
                                Spacer(modifier = Modifier.height(14.dp))
                                Text(
                                    text = "Scanning @$username repositories for APK releases…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    filteredApps.isEmpty() -> {
                        EmptyStoreState(
                            hasUnfilteredApps = apps.isNotEmpty(),
                            username = username,
                            onRefresh = onRefresh,
                            onOpenSettings = onOpenSettings
                        )
                    }

                    else -> {
                        LazyColumn(
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(filteredApps, key = { it.repoFullName }) { app ->
                                val activeDownload = (uiState.downloadState as? DownloadState.Downloading)
                                    ?.takeIf { it.repoFullName == app.repoFullName }
                                AppCard(
                                    app = app,
                                    isSelfApp = app.mappedPackageName == selfPackage,
                                    activeDownload = activeDownload,
                                    actionsDisabled = isBusy,
                                    onCardClick = { onOpenDetail(app) },
                                    onInstallOrUpdate = { onInstallOrUpdate(app) },
                                    onCleanReinstall = { onCleanReinstall(app) },
                                    onCancelDownload = onCancelDownload,
                                    onLaunchApp = { onLaunchApp(app) },
                                    onOpenLinkPackage = { onOpenLinkPackage(app) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Detail Bottom Sheet
    uiState.selectedAppForDetail?.let { detailApp ->
        val latestSnapshot = apps.firstOrNull { it.repoFullName == detailApp.repoFullName } ?: detailApp
        AppDetailSheet(
            app = latestSnapshot,
            isSelfApp = latestSnapshot.mappedPackageName == selfPackage,
            actionsDisabled = isBusy,
            onDismiss = onDismissDetail,
            onInstallOrUpdate = {
                onDismissDetail()
                onInstallOrUpdate(latestSnapshot)
            },
            onCleanReinstall = {
                onDismissDetail()
                onCleanReinstall(latestSnapshot)
            },
            onSelectAsset = { asset ->
                onDismissDetail()
                onPickApkAsset(latestSnapshot, asset)
            },
            onLaunchApp = { onLaunchApp(latestSnapshot) },
            onLinkPackage = { onOpenLinkPackage(latestSnapshot) },
            onUnlinkPackage = { onUnlinkPackage(latestSnapshot) }
        )
    }

    // Multi-APK Picker Dialog
    uiState.apkPickerApp?.let { pickerApp ->
        ApkAssetPickerDialog(
            app = pickerApp,
            onSelect = { asset -> onPickApkAsset(pickerApp, asset) },
            onDismiss = onDismissApkPicker
        )
    }

    // Manual Installed Package Linker Dialog
    uiState.linkPackageApp?.let { linkApp ->
        LinkInstalledPackageDialog(
            app = linkApp,
            isLoading = uiState.isLoadingPackages,
            packages = uiState.installedPackagesForPicker,
            onSelect = { pkg -> onSelectLinkPackage(linkApp, pkg) },
            onDismiss = onDismissLinkPackage
        )
    }

    // Install Unknown Apps Permission Guidance Dialog
    if (uiState.showUnknownSourcesDialog) {
        AlertDialog(
            onDismissRequest = onDismissUnknownSourcesDialog,
            icon = { Icon(Icons.Outlined.Android, contentDescription = null) },
            title = { Text("Allow App Installs") },
            text = {
                Text(
                    "Android requires permission for Kozo Store to install downloaded APKs. " +
                        "Tap \"Open Settings\", toggle on \"Allow from this source\", then press Back — installation will resume automatically."
                )
            },
            confirmButton = {
                Button(onClick = onOpenUnknownSourcesSettings) {
                    Text("Open Settings")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissUnknownSourcesDialog) {
                    Text("Cancel")
                }
            }
        )
    }

    // Clean Reinstall / Conflict Recovery Confirmation Dialog
    val flowState = uiState.installFlow
    if (flowState is InstallFlowState.AwaitingUninstallConfirm) {
        val isConflict = flowState.reason == UninstallReason.CONFLICT
        var skipFuture by remember(flowState.job.repoFullName, flowState.reason) {
            mutableStateOf(false)
        }
        AlertDialog(
            onDismissRequest = onCancelInstallFlow,
            icon = { Icon(Icons.Outlined.WarningAmber, contentDescription = null) },
            title = {
                Text(
                    if (isConflict) "Signature conflict" else "Clean reinstall ${flowState.job.repoName}?"
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val pkgLabel = flowState.job.packageName ?: flowState.job.repoName
                    if (isConflict) {
                        Text(
                            "The installed copy of $pkgLabel appears to be signed with a different key or has a newer version code. " +
                                "Uninstalling it will wipe all local app data, then Kozo Store will automatically install ${flowState.job.releaseTag}."
                        )
                        if (!flowState.detail.isNullOrBlank()) {
                            Text(
                                text = "Details: ${flowState.detail}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Text(
                            "Uninstalling $pkgLabel will wipe all local app data. " +
                                "Once removed, Kozo Store will automatically install ${flowState.job.releaseTag}."
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { skipFuture = !skipFuture }
                        ) {
                            Checkbox(
                                checked = skipFuture,
                                onCheckedChange = { skipFuture = it }
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Don't ask again for clean reinstalls",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { onConfirmUninstall(if (isConflict) false else skipFuture) }) {
                    Text("Uninstall & Install")
                }
            },
            dismissButton = {
                TextButton(onClick = onCancelInstallFlow) {
                    Text("Cancel")
                }
            }
        )
    }

    // Self-Update Conflict Fallback Dialog
    if (flowState is InstallFlowState.SelfUpdateConflict) {
        AlertDialog(
            onDismissRequest = onCancelInstallFlow,
            icon = { Icon(Icons.Outlined.WarningAmber, contentDescription = null) },
            title = { Text("Self-update conflict") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Kozo Store cannot uninstall itself to resolve a signing conflict or downgrade. " +
                            "Copy the downloaded APK to your Downloads folder to uninstall and install manually."
                    )
                    if (!flowState.detail.isNullOrBlank()) {
                        Text(
                            text = "Details: ${flowState.detail}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            onExportSelfUpdateToDownloads()
                        } else {
                            saveSelfUpdateLauncher.launch(
                                StoreViewModel.sanitizeExportFileName(flowState.job.releaseTag)
                            )
                        }
                    }
                ) {
                    Text("Copy APK to Downloads")
                }
            },
            dismissButton = {
                TextButton(onClick = onCancelInstallFlow) {
                    Text("Cancel")
                }
            }
        )
    }

    // Informational Dialog (e.g., manual self-update steps after export)
    uiState.infoDialogMessage?.let { message ->
        AlertDialog(
            onDismissRequest = onDismissInfoDialog,
            title = { Text("Manual Update Instructions") },
            text = { Text(message) },
            confirmButton = {
                Button(onClick = onDismissInfoDialog) {
                    Text("OK")
                }
            }
        )
    }
}

@Composable
private fun InstallProgressBanner(
    title: String,
    subtitle: String
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ErrorOrRateLimitBanner(
    message: String,
    isRateLimit: Boolean,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isRateLimit) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.errorContainer
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = if (isRateLimit) {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.onErrorContainer
                    }
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isRateLimit) "GitHub API Rate Limit" else "Sync Warning",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isRateLimit) {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.onErrorContainer
                    }
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = if (isRateLimit) {
                    MaterialTheme.colorScheme.onTertiaryContainer
                } else {
                    MaterialTheme.colorScheme.onErrorContainer
                }
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onRetry) { Text("Retry") }
                if (isRateLimit) {
                    TextButton(onClick = onOpenSettings) { Text("Add PAT in Settings") }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppCard(
    app: StoreApp,
    isSelfApp: Boolean,
    activeDownload: DownloadState.Downloading?,
    actionsDisabled: Boolean,
    onCardClick: () -> Unit,
    onInstallOrUpdate: () -> Unit,
    onCleanReinstall: () -> Unit,
    onCancelDownload: () -> Unit,
    onLaunchApp: () -> Unit,
    onOpenLinkPackage: () -> Unit
) {
    Card(
        onClick = onCardClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.repoName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = buildString {
                            append(app.latestTag)
                            append(" • ")
                            append(ApkAssetSelector.formatFileSize(app.primaryAsset.sizeBytes))
                            if (app.apkAssets.size > 1) {
                                append(" • ${app.apkAssets.size} APKs")
                            }
                            if (app.isPrerelease) {
                                append(" • Pre-release")
                            }
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                StatusBadge(status = app.installStatus)
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = app.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            if (app.installedVersionName != null || app.installedTag != null) {
                Spacer(modifier = Modifier.height(6.dp))
                val installedLabel = app.installedVersionName?.let { v ->
                    val codePart = app.installedVersionCode?.let { " ($it)" }.orEmpty()
                    "Installed: $v$codePart"
                } ?: "Installed tag: ${app.installedTag}"
                Text(
                    text = installedLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (app.releaseNotes.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = cleanReleaseNotesPreview(app.releaseNotes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (activeDownload != null) {
                DownloadProgressRow(
                    download = activeDownload,
                    onCancel = onCancelDownload
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        when (app.installStatus) {
                            InstallStatus.NOT_INSTALLED -> {
                                Button(
                                    onClick = onInstallOrUpdate,
                                    enabled = !actionsDisabled
                                ) {
                                    Icon(
                                        Icons.Outlined.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Install")
                                }
                            }

                            InstallStatus.UPDATE_AVAILABLE -> {
                                Button(
                                    onClick = onInstallOrUpdate,
                                    enabled = !actionsDisabled
                                ) {
                                    Icon(
                                        Icons.Outlined.SystemUpdate,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Update")
                                }
                                if (!isSelfApp) {
                                    OutlinedButton(
                                        onClick = onCleanReinstall,
                                        enabled = !actionsDisabled
                                    ) {
                                        Text("Clean Reinstall")
                                    }
                                }
                                OutlinedButton(onClick = onLaunchApp) {
                                    Text("Open")
                                }
                            }

                            InstallStatus.UP_TO_DATE -> {
                                FilledTonalButton(onClick = onLaunchApp) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.Launch,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Open")
                                }
                                if (!isSelfApp) {
                                    OutlinedButton(
                                        onClick = onCleanReinstall,
                                        enabled = !actionsDisabled
                                    ) {
                                        Text("Clean Reinstall")
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = onInstallOrUpdate,
                                        enabled = !actionsDisabled
                                    ) {
                                        Text("Reinstall")
                                    }
                                }
                            }
                        }
                    }

                    IconButton(onClick = onOpenLinkPackage) {
                        Icon(
                            imageVector = Icons.Outlined.Link,
                            contentDescription = "Link installed package"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(status: InstallStatus) {
    val (label, container, content) = when (status) {
        InstallStatus.NOT_INSTALLED -> Triple(
            "Not Installed",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant
        )

        InstallStatus.UP_TO_DATE -> Triple(
            "Up to Date",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer
        )

        InstallStatus.UPDATE_AVAILABLE -> Triple(
            "Update Available",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer
        )
    }

    Surface(
        color = container,
        shape = MaterialTheme.shapes.small
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            if (status == InstallStatus.UP_TO_DATE) {
                Icon(
                    imageVector = Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = content,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = content
            )
        }
    }
}

@Composable
private fun DownloadProgressRow(
    download: DownloadState.Downloading,
    onCancel: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val pctText = download.progressPercent?.let { "$it%" }
                ?: ApkAssetSelector.formatFileSize(download.bytesRead)
            Text(
                text = "Downloading ${download.assetName} • $pctText",
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onCancel) {
                Icon(
                    imageVector = Icons.Outlined.Cancel,
                    contentDescription = "Cancel download",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
        val fraction = download.progressFraction
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun EmptyStoreState(
    hasUnfilteredApps: Boolean,
    username: String,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Outlined.Inventory2,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(56.dp)
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = if (hasUnfilteredApps) {
                    "No matching APK apps"
                } else {
                    "No APK releases found for @$username"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (hasUnfilteredApps) {
                    "Try clearing your search or switching the status filter."
                } else {
                    "Kozo Store only lists public repositories that have at least one release containing an .apk asset."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!hasUnfilteredApps) {
                Spacer(modifier = Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onRefresh) { Text("Check Again") }
                    OutlinedButton(onClick = onOpenSettings) { Text("Settings") }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AppDetailSheet(
    app: StoreApp,
    isSelfApp: Boolean,
    actionsDisabled: Boolean,
    onDismiss: () -> Unit,
    onInstallOrUpdate: () -> Unit,
    onCleanReinstall: () -> Unit,
    onSelectAsset: (StoredApkAsset) -> Unit,
    onLaunchApp: () -> Unit,
    onLinkPackage: () -> Unit,
    onUnlinkPackage: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.repoName,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = app.repoFullName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusBadge(status = app.installStatus)
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = app.description,
                style = MaterialTheme.typography.bodyMedium
            )

            Spacer(modifier = Modifier.height(14.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onInstallOrUpdate,
                    enabled = !actionsDisabled
                ) {
                    Text(
                        when (app.installStatus) {
                            InstallStatus.NOT_INSTALLED -> "Install ${app.latestTag}"
                            InstallStatus.UPDATE_AVAILABLE -> "Update to ${app.latestTag}"
                            InstallStatus.UP_TO_DATE -> "Reinstall ${app.latestTag}"
                        }
                    )
                }
                if (app.installStatus != InstallStatus.NOT_INSTALLED) {
                    if (!isSelfApp) {
                        OutlinedButton(
                            onClick = onCleanReinstall,
                            enabled = !actionsDisabled
                        ) {
                            Text("Clean Reinstall")
                        }
                    }
                    FilledTonalButton(onClick = onLaunchApp) { Text("Open") }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "Package Mapping",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(4.dp))
            if (app.mappedPackageName != null) {
                Text(
                    text = "Package: ${app.mappedPackageName}",
                    style = MaterialTheme.typography.bodySmall
                )
                if (app.installedVersionName != null) {
                    Text(
                        text = "Installed: ${app.installedVersionName} (code ${app.installedVersionCode ?: "?"})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onLinkPackage) {
                        Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Change Link")
                    }
                    TextButton(onClick = onUnlinkPackage) {
                        Icon(Icons.Outlined.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Unlink")
                    }
                }
            } else {
                Text(
                    text = "Not linked yet. Installing through Kozo Store links automatically, or you can link an already-installed app manually.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = onLinkPackage) {
                    Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Link Installed App Manually")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "Release Assets (${app.apkAssets.size} APK${if (app.apkAssets.size == 1) "" else "s"})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(6.dp))
            app.apkAssets.forEach { asset ->
                val isPrimary = asset.id == app.primaryAsset.id
                ListItem(
                    headlineContent = { Text(asset.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Text(
                            buildString {
                                append(ApkAssetSelector.formatFileSize(asset.sizeBytes))
                                if (isPrimary && app.apkAssets.size > 1) append(" • Recommended for this device")
                            }
                        )
                    },
                    trailingContent = {
                        TextButton(
                            onClick = { onSelectAsset(asset) },
                            enabled = !actionsDisabled
                        ) {
                            Text("Download")
                        }
                    }
                )
            }

            if (app.releaseNotes.isNotBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Release Notes (${app.releaseName})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = app.releaseNotes.trim(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ApkAssetPickerDialog(
    app: StoreApp,
    onSelect: (StoredApkAsset) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose APK for ${app.repoName}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "This release includes multiple APK files. Select the build for your device:",
                    style = MaterialTheme.typography.bodySmall
                )
                app.apkAssets.forEach { asset ->
                    val isRecommended = asset.id == app.primaryAsset.id
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(asset) },
                        colors = CardDefaults.cardColors(
                            containerColor = if (isRecommended) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            }
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = asset.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = ApkAssetSelector.formatFileSize(asset.sizeBytes),
                                    style = MaterialTheme.typography.labelSmall
                                )
                                if (isRecommended) {
                                    AssistChip(
                                        onClick = { onSelect(asset) },
                                        label = { Text("Recommended") }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun LinkInstalledPackageDialog(
    app: StoreApp,
    isLoading: Boolean,
    packages: List<InstalledPackageInfo>,
    onSelect: (InstalledPackageInfo) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(packages, query) {
        val q = query.trim()
        if (q.isEmpty()) packages else packages.filter {
            it.appLabel.contains(q, ignoreCase = true) ||
                it.packageName.contains(q, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Link Installed App to ${app.repoName}") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Filter by name or package…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                        items(filtered, key = { it.packageName }) { pkg ->
                            ListItem(
                                headlineContent = {
                                    Text(pkg.appLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                supportingContent = {
                                    Text(
                                        "${pkg.packageName} • v${pkg.versionName ?: pkg.versionCode}",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.clickable { onSelect(pkg) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

private fun cleanReleaseNotesPreview(notes: String): String {
    return notes
        .replace(Regex("""^#+\s*""", RegexOption.MULTILINE), "")
        .replace(Regex("""[*_`]+"""), "")
        .lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n")
}
