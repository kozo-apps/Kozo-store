package com.kozo.gitstore.system

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

class SessionPackageInstaller(
    private val context: Context
) {
    private val packageInstaller: PackageInstaller
        get() = context.packageManager.packageInstaller

    suspend fun install(
        apkFile: File,
        packageName: String?,
        opId: Long
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (!apkFile.exists() || !apkFile.isFile) {
            return@withContext Result.failure(IllegalStateException("APK file not found."))
        }
        val length = apkFile.length()
        if (length <= 0L) {
            return@withContext Result.failure(IllegalStateException("Downloaded APK is empty."))
        }

        var sessionId = -1
        runCatching {
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL
            ).apply {
                if (!packageName.isNullOrBlank()) {
                    setAppPackageName(packageName)
                }
                setSize(length)
                setInstallReason(PackageManager.INSTALL_REASON_USER)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    setPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
                }
            }

            sessionId = packageInstaller.createSession(params)
            packageInstaller.openSession(sessionId).use { session ->
                session.openWrite("base.apk", 0L, length).use { out ->
                    FileInputStream(apkFile).use { input ->
                        input.copyTo(out)
                    }
                    session.fsync(out)
                }
                session.commit(statusIntentSender(opId, InstallerOperation.INSTALL))
            }
            sessionId
        }.onFailure {
            if (sessionId != -1) {
                runCatching { packageInstaller.abandonSession(sessionId) }
            }
        }
    }

    fun uninstall(packageName: String, opId: Long): Result<Unit> = runCatching {
        packageInstaller.uninstall(
            packageName,
            statusIntentSender(opId, InstallerOperation.UNINSTALL)
        )
    }

    private fun statusIntentSender(opId: Long, operation: InstallerOperation): IntentSender {
        val intent = Intent(context, InstallStatusReceiver::class.java).apply {
            action = "${context.packageName}.INSTALL_STATUS"
            putExtra(EXTRA_OP_ID, opId)
            putExtra(EXTRA_OP_TYPE, operation.name)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE
        } else {
            0
        }
        val requestCode = (opId % Int.MAX_VALUE).toInt()
        return PendingIntent.getBroadcast(context, requestCode, intent, flags).intentSender
    }

    companion object {
        const val EXTRA_OP_ID = "com.kozo.gitstore.extra.OP_ID"
        const val EXTRA_OP_TYPE = "com.kozo.gitstore.extra.OP_TYPE"
    }
}
