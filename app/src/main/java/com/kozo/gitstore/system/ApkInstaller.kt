package com.kozo.gitstore.system

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

object ApkInstaller {
    fun buildUnknownSourcesSettingsIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
