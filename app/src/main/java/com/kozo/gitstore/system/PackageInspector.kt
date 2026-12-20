package com.kozo.gitstore.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.kozo.gitstore.domain.ApkArchiveInfo
import com.kozo.gitstore.domain.InstalledPackageInfo
import java.io.File

interface PackageInspector {
    fun getInstalledPackageInfo(packageName: String): InstalledPackageInfo?
    fun parseApkArchive(apkFile: File): ApkArchiveInfo?
    fun getInstalledPackages(): List<InstalledPackageInfo>
    fun getLaunchIntent(packageName: String): Intent?
    fun canRequestPackageInstalls(): Boolean
    fun supportedAbis(): List<String>
}

class AndroidPackageInspector(
    private val context: Context
) : PackageInspector {

    private val pm: PackageManager get() = context.packageManager

    override fun getInstalledPackageInfo(packageName: String): InstalledPackageInfo? {
        if (packageName.isBlank()) return null
        return runCatching {
            val info: PackageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
            val label = info.applicationInfo?.loadLabel(pm)?.toString() ?: packageName
            InstalledPackageInfo(
                packageName = info.packageName,
                appLabel = label,
                versionCode = PackageInfoCompat.getLongVersionCode(info),
                versionName = info.versionName
            )
        }.getOrNull()
    }

    override fun parseApkArchive(apkFile: File): ApkArchiveInfo? {
        if (!apkFile.exists() || !apkFile.isFile) return null
        val info: PackageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
        } ?: return null

        return ApkArchiveInfo(
            packageName = info.packageName,
            versionCode = PackageInfoCompat.getLongVersionCode(info),
            versionName = info.versionName
        )
    }

    override fun getInstalledPackages(): List<InstalledPackageInfo> {
        val packages = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(0)
            }
        }.getOrDefault(emptyList())

        return packages.mapNotNull { info ->
            val appInfo = info.applicationInfo ?: return@mapNotNull null
            val label = runCatching { appInfo.loadLabel(pm).toString() }.getOrDefault(info.packageName)
            InstalledPackageInfo(
                packageName = info.packageName,
                appLabel = label,
                versionCode = PackageInfoCompat.getLongVersionCode(info),
                versionName = info.versionName
            )
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.appLabel })
    }

    override fun getLaunchIntent(packageName: String): Intent? {
        return pm.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    override fun canRequestPackageInstalls(): Boolean {
        return pm.canRequestPackageInstalls()
    }

    override fun supportedAbis(): List<String> {
        return Build.SUPPORTED_ABIS?.toList().orEmpty()
    }
}
