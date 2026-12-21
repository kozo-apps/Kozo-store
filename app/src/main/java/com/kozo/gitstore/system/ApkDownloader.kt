package com.kozo.gitstore.system

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed class DownloadResult {
    data class Success(val file: File) : DownloadResult()
    data class Error(val message: String) : DownloadResult()
    data object Cancelled : DownloadResult()
}

class ApkDownloader(
    private val context: Context,
    private val httpClient: OkHttpClient
) {
    private val apksDir: File
        get() = File(context.cacheDir, "apks").apply { mkdirs() }

    @Volatile
    private var activeCall: Call? = null

    fun cancelActiveDownload() {
        activeCall?.cancel()
        activeCall = null
    }

    fun cleanupStaleApks(maxAgeMs: Long = DEFAULT_STALE_AGE_MS) {
        val dir = File(context.cacheDir, "apks")
        if (!dir.exists() || !dir.isDirectory) return
        val cutoff = System.currentTimeMillis() - maxAgeMs
        dir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            val isPart = file.name.endsWith(".part", ignoreCase = true)
            val isExpired = file.lastModified() < cutoff
            if (isPart || isExpired) {
                runCatching { file.delete() }
            }
        }
    }

    companion object {
        const val DEFAULT_STALE_AGE_MS: Long = 6L * 60L * 60L * 1000L
    }

    suspend fun downloadApk(
        url: String,
        assetName: String,
        pat: String?,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): DownloadResult = withContext(Dispatchers.IO) {
        val safeName = assetName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .let { if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk" }
        val targetFile = File(apksDir, safeName)
        val tempFile = File(apksDir, "$safeName.part")
        if (tempFile.exists()) tempFile.delete()

        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "KozoStore-Android/0.1.0")
            .header("Accept", "application/octet-stream")
        if (!pat.isNullOrBlank()) {
            requestBuilder.header("Authorization", "Bearer ${pat.trim()}")
        }

        val call = httpClient.newCall(requestBuilder.build())
        activeCall = call

        try {
            val response = call.awaitResponse()
            response.use { res ->
                if (!res.isSuccessful) {
                    return@withContext DownloadResult.Error(
                        "Download failed (HTTP ${res.code})."
                    )
                }
                val body = res.body ?: return@withContext DownloadResult.Error(
                    "Empty response body when downloading APK."
                )
                val totalBytes = body.contentLength()
                var bytesRead = 0L
                val buffer = ByteArray(16 * 1024)
                var lastReportedMs = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        while (true) {
                            if (call.isCanceled()) {
                                tempFile.delete()
                                return@withContext DownloadResult.Cancelled
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            bytesRead += read
                            val now = System.currentTimeMillis()
                            if (now - lastReportedMs >= 80L || (totalBytes > 0 && bytesRead >= totalBytes)) {
                                lastReportedMs = now
                                onProgress(bytesRead, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }
                onProgress(bytesRead, if (totalBytes > 0) totalBytes else bytesRead)

                if (targetFile.exists()) targetFile.delete()
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                DownloadResult.Success(targetFile)
            }
        } catch (ce: CancellationException) {
            call.cancel()
            tempFile.delete()
            throw ce
        } catch (ioe: IOException) {
            tempFile.delete()
            if (call.isCanceled()) {
                DownloadResult.Cancelled
            } else {
                DownloadResult.Error(ioe.localizedMessage ?: "Network error while downloading APK.")
            }
        } finally {
            if (activeCall === call) {
                activeCall = null
            }
        }
    }

    private suspend fun Call.awaitResponse(): okhttp3.Response =
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { cancel() }
            enqueue(object : okhttp3.Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: okhttp3.Response) {
                    if (cont.isActive) {
                        cont.resume(response)
                    } else {
                        response.close()
                    }
                }
            })
        }
}
