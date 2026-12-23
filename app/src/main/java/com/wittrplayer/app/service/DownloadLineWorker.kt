package com.wittrplayer.app.service

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.wittrplayer.app.data.repository.DownloadRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps the app running in the background for as long as downloads wait for their turn. The app itself starts them, see
 * [DownloadRepository.watchDownloads]. While the phone sleeps this has to wait, and [DownloadCompleteReceiver] takes over.
 */
@HiltWorker
class DownloadLineWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val downloadRepository: DownloadRepository
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val isEmpty = withTimeoutOrNull(MAX_RUN_MS) { downloadRepository.hasWaitingDownloads().first { !it } } != null
        return if (isEmpty) Result.success() else Result.retry()
    }

    companion object {
        /** Android stops a worker after ten minutes. */
        private const val MAX_RUN_MS = 9 * 60_000L

        fun schedule(workManager: WorkManager) {
            val request = OneTimeWorkRequestBuilder<DownloadLineWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            workManager.enqueueUniqueWork("download_line", ExistingWorkPolicy.KEEP, request)
        }
    }
}
