package com.kozo.gitstore.system

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File
import java.io.FileInputStream
import java.io.IOException

object PublicDownloadsExporter {
    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

    @RequiresApi(Build.VERSION_CODES.Q)
    fun exportToDownloads(
        context: Context,
        source: File,
        displayName: String
    ): Result<String> = runCatching {
        if (!source.exists() || !source.isFile) {
            throw IOException("Source APK not found.")
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, APK_MIME_TYPE)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Failed to create Downloads entry.")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(source).use { input ->
                    input.copyTo(out)
                }
            } ?: throw IOException("Unable to open Downloads output stream.")

            val doneValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(uri, doneValues, null, null)
            "Downloads/$displayName"
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    fun exportToUri(
        context: Context,
        source: File,
        uri: Uri
    ): Result<Unit> = runCatching {
        if (!source.exists() || !source.isFile) {
            throw IOException("Source APK not found.")
        }
        val out = context.contentResolver.openOutputStream(uri)
            ?: throw IOException("Unable to open destination URI.")
        out.use { stream ->
            FileInputStream(source).use { input ->
                input.copyTo(stream)
            }
        }
    }
}
