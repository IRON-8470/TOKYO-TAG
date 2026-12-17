package com.example.data.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.TokyoTagApp
import com.example.domain.model.AppPlayMode
import com.example.ui.map.OsmNetworkMonitor
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class GpsSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? TokyoTagApp ?: return Result.failure()
        val container = app.container

        val settings = container.preferencesDataStore.settingsFlow.first()
        val simulatedOffline = container.gameRepository.simulatedOffline.value
        val hasNetwork = OsmNetworkMonitor.isOnlineNow(applicationContext)
        if (!hasNetwork || simulatedOffline) {
            return Result.retry()
        }

        if (settings.playMode == AppPlayMode.ONLINE_FIREBASE && !container.authGateway.authState.value.isSignedIn) {
            // サインイン待機中はリトライ対象としてローカルデータを保持する
            return Result.retry()
        }

        val syncResult = container.locationRepository.syncPendingLogsBatch(isOnline = true)
        return when {
            syncResult.hadError -> Result.retry()
            syncResult.hasRemaining -> Result.retry()
            else -> Result.success()
        }
    }
}

object GpsSyncScheduler {
    private const val UNIQUE_GPS_SYNC_WORK = "tokyo_tag_gps_sync_work"

    fun enqueueOneTimeSync(context: Context) {
        runCatching {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<GpsSyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.SECONDS)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_GPS_SYNC_WORK,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                request,
            )
        }
    }
}
