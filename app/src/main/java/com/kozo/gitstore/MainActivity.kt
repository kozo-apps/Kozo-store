package com.kozo.gitstore

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.kozo.gitstore.ui.StoreViewModel
import com.kozo.gitstore.ui.screens.OnboardingScreen
import com.kozo.gitstore.ui.screens.SettingsScreen
import com.kozo.gitstore.ui.screens.StoreScreen
import com.kozo.gitstore.ui.theme.KozoStoreTheme
import com.kozo.gitstore.worker.UpdateNotificationHelper

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            KozoStoreTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    KozoStoreRoot()
                }
            }
        }
    }
}

private object Routes {
    const val STORE = "store"
    const val SETTINGS = "settings"
}

@Composable
private fun KozoStoreRoot(
    viewModel: StoreViewModel = viewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val apps by viewModel.apps.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var hasNotifPermission by remember {
        mutableStateOf(UpdateNotificationHelper.hasNotificationPermission(context))
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotifPermission = UpdateNotificationHelper.hasNotificationPermission(context)
                viewModel.onAppResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val loadedSettings = settings
    if (loadedSettings == null) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator()
        }
        return
    }

    if (!loadedSettings.isConfigured) {
        OnboardingScreen(
            isValidating = uiState.isValidatingAccount,
            errorMessage = uiState.onboardingError,
            onConnect = { username, optionalPat ->
                viewModel.validateAndCompleteOnboarding(username, optionalPat)
            }
        )
        return
    }

    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = Routes.STORE
    ) {
        composable(Routes.STORE) {
            StoreScreen(
                username = loadedSettings.githubUsername,
                apps = apps,
                uiState = uiState,
                onRefresh = { viewModel.refreshStore(fromSettings = false) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                onSearchQueryChange = viewModel::updateSearchQuery,
                onFilterChange = viewModel::setFilter,
                onOpenDetail = viewModel::openAppDetail,
                onDismissDetail = viewModel::dismissAppDetail,
                onInstallOrUpdate = { app -> viewModel.requestInstallOrUpdate(app) },
                onCleanReinstall = viewModel::requestCleanReinstall,
                onPickApkAsset = { app, asset -> viewModel.startDownloadAndInstall(app, asset) },
                onDismissApkPicker = viewModel::dismissApkPicker,
                onCancelDownload = viewModel::cancelDownload,
                onLaunchApp = viewModel::launchInstalledApp,
                onOpenLinkPackage = viewModel::openLinkPackageDialog,
                onDismissLinkPackage = viewModel::dismissLinkPackageDialog,
                onSelectLinkPackage = viewModel::linkInstalledPackage,
                onUnlinkPackage = viewModel::unlinkInstalledPackage,
                onOpenUnknownSourcesSettings = viewModel::openUnknownSourcesSettings,
                onDismissUnknownSourcesDialog = viewModel::dismissUnknownSourcesDialog,
                onConfirmUninstall = viewModel::confirmUninstall,
                onCancelInstallFlow = viewModel::cancelInstallFlow,
                onExportSelfUpdateToDownloads = viewModel::exportSelfUpdateToDownloads,
                onExportSelfUpdateToUri = viewModel::exportSelfUpdateToUri,
                onDismissInfoDialog = viewModel::dismissInfoDialog,
                onSnackbarShown = viewModel::clearSnackbar
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(
                settings = loadedSettings,
                uiState = uiState,
                hasNotificationPermission = hasNotifPermission,
                onBack = { navController.popBackStack() },
                onSaveUsername = viewModel::updateUsernameFromSettings,
                onSavePat = viewModel::savePatFromSettings,
                onToggleBackgroundCheck = viewModel::updateBackgroundSchedule,
                onToggleCleanReinstall = viewModel::setCleanReinstallOnUpdate,
                onResetSkipConfirm = viewModel::resetSkipCleanReinstallConfirm,
                onRequestNotificationPermission = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                onCheckNow = { viewModel.refreshStore(fromSettings = true) },
                onClearFeedback = viewModel::clearSettingsFeedback
            )
        }
    }
}
