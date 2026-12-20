package com.kozo.gitstore.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.kozo.gitstore.KozoStoreApplication
import com.kozo.gitstore.domain.SyncOutcome

class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? KozoStoreApplication ?: return Result.failure()
        val settings = app.container.preferences.getSettings()
        if (!settings.isConfigured) {
            return Result.success()
        }

        return when (val outcome = app.container.repository.syncRepositories()) {
            is SyncOutcome.Success -> {
                if (outcome.updatesAvailable.isNotEmpty()) {
                    UpdateNotificationHelper.postUpdatesNotification(
                        context = applicationContext,
                        updates = outcome.updatesAvailable
                    )
                }
                Result.success()
            }

            is SyncOutcome.RateLimited -> {
                // Do not hammer GitHub if rate-limited; wait for next scheduled window
                Result.success()
            }

            is SyncOutcome.Error -> Result.retry()
        }
    }
}
