package com.kozo.gitstore.domain

import com.kozo.gitstore.data.local.model.StoredApkAsset
import com.kozo.gitstore.data.remote.RateLimitInfo

enum class InstallStatus {
    NOT_INSTALLED,
    UP_TO_DATE,
    UPDATE_AVAILABLE
}

data class InstalledPackageInfo(
    val packageName: String,
    val appLabel: String,
    val versionCode: Long,
    val versionName: String?
)

data class ApkArchiveInfo(
    val packageName: String,
    val versionCode: Long,
    val versionName: String?
)

data class StoreApp(
    val repoFullName: String,
    val owner: String,
    val repoName: String,
    val description: String,
    val htmlUrl: String,
    val latestTag: String,
    val releaseName: String,
    val releaseNotes: String,
    val isPrerelease: Boolean,
    val publishedAt: String?,
    val apkAssets: List<StoredApkAsset>,
    val primaryAsset: StoredApkAsset,
    val metaPackageName: String?,
    val metaVersionCode: Long?,
    val metaVersionName: String?,
    val mappedPackageName: String?,
    val installedVersionCode: Long?,
    val installedVersionName: String?,
    val installedTag: String?,
    val installStatus: InstallStatus
)

sealed class DownloadState {
    data object Idle : DownloadState()
    data class Downloading(
        val repoFullName: String,
        val assetName: String,
        val bytesRead: Long,
        val totalBytes: Long
    ) : DownloadState() {
        val progressFraction: Float?
            get() = if (totalBytes > 0L) (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null
        val progressPercent: Int?
            get() = progressFraction?.let { (it * 100f).toInt() }
    }
}

sealed class SyncOutcome {
    data class Success(
        val appCount: Int,
        val updatesAvailable: List<StoreApp>,
        val rateLimit: RateLimitInfo?,
        val allCached304: Boolean
    ) : SyncOutcome()

    data class RateLimited(
        val resetEpochSeconds: Long?,
        val message: String,
        val rateLimit: RateLimitInfo?
    ) : SyncOutcome()

    data class Error(val message: String) : SyncOutcome()
}
