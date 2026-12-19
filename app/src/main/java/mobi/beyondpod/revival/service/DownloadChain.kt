package mobi.beyondpod.revival.service

import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.withTimeoutOrNull
import mobi.beyondpod.revival.data.repository.DownloadRepository
import javax.inject.Inject

/**
 * Starts the next automatic download of a feed after one has finished.
 *
 * It runs inside the broadcast of the finished download, because that also arrives while the phone sleeps (Doze),
 * when WorkManager has to wait. Android reports the app as not responding after 60 seconds, and the podcast servers
 * can be slower than that, so after [TIMEOUT_MS] the rest is left to [FeedUpdateWorker].
 */
class DownloadChain @Inject constructor(
    private val downloadRepository: DownloadRepository,
    private val workManager: WorkManager
) {
    suspend fun startNext(feedId: Long) {
        val finished = withTimeoutOrNull(TIMEOUT_MS) {
            downloadRepository.autoDownloadNewEpisodes(feedId)
            true
        }
        if (finished != null) return

        Log.w("BP.DownloadChain", "feed=$feedId took over $TIMEOUT_MS ms, handing it to WorkManager")
        workManager.enqueueUniqueWork(
            "refresh_feed_$feedId",
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<FeedUpdateWorker>()
                .setInputData(workDataOf(FeedUpdateWorker.KEY_FEED_ID to feedId))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
        )
    }

    companion object {
        const val TIMEOUT_MS = 25_000L
    }
}
