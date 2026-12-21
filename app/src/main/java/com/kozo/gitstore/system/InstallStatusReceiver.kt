package com.kozo.gitstore.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import com.kozo.gitstore.domain.InstallerStatus

class InstallStatusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val opId = intent.getLongExtra(SessionPackageInstaller.EXTRA_OP_ID, -1L)
        val opTypeName = intent.getStringExtra(SessionPackageInstaller.EXTRA_OP_TYPE)
        val operation = runCatching {
            if (opTypeName != null) InstallerOperation.valueOf(opTypeName) else InstallerOperation.INSTALL
        }.getOrDefault(InstallerOperation.INSTALL)

        val rawStatus = intent.getIntExtra(
            PackageInstaller.EXTRA_STATUS,
            PackageInstaller.STATUS_FAILURE
        )
        val statusMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)

        if (rawStatus == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmIntent = IntentCompat.getParcelableExtra(
                intent,
                Intent.EXTRA_INTENT,
                Intent::class.java
            )
            if (confirmIntent != null) {
                runCatching {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(confirmIntent)
                }
            }
        }

        InstallEventBus.emit(
            InstallerCallback(
                opId = opId,
                operation = operation,
                status = InstallerStatus.fromPlatform(rawStatus, statusMessage),
                rawStatus = rawStatus,
                message = statusMessage
            )
        )
    }
}
