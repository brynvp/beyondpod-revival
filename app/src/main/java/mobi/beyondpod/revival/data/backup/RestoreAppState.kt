package mobi.beyondpod.revival.data.backup

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import mobi.beyondpod.revival.service.BackupScheduler
import mobi.beyondpod.revival.service.FeedUpdateScheduler
import mobi.beyondpod.revival.service.FeedUpdateWorker
import mobi.beyondpod.revival.service.PlaybackService
import mobi.beyondpod.revival.service.PlaybackStateHolder
import mobi.beyondpod.revival.service.logErrors
import mobi.beyondpod.revival.widget.FeedListWidgetProvider
import mobi.beyondpod.revival.widget.PlaybackWidgetState
import mobi.beyondpod.revival.widget.PlayerWidgetProvider
import javax.inject.Inject

/** What runs in the app while its data is replaced. An interface, so that a test can leave it out. */
interface RestoreAppState {
    suspend fun pause()
    suspend fun resume()
}

class RunningApp @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workManager: WorkManager,
    private val feedUpdateScheduler: FeedUpdateScheduler,
    private val backupScheduler: BackupScheduler
) : RestoreAppState {

    /** Stops playback and feed updates. After the restore, the same ID can be another episode. */
    override suspend fun pause() {
        if (PlaybackStateHolder.currentlyPlayingEpisodeId > 0L) {
            context.startService(PlaybackService.intent(context, PlaybackService.ACTION_STOP_PLAYBACK))
            withTimeoutOrNull(5_000) { while (PlaybackStateHolder.currentlyPlayingEpisodeId > 0L) delay(20) }
            PlaybackStateHolder.savingPosition?.join()
        }
        workManager.cancelAllWorkByTag(FeedUpdateWorker::class.java.name).await()
    }

    /** Applies the settings, which may be other ones now, and updates the podcasts. Automatic downloads start with that. */
    override suspend fun resume() = logErrors("BP.Backup", "Starting again after a restore") {
        feedUpdateScheduler.applySettings()
        backupScheduler.applySettings()
        workManager.enqueueUniqueWork(
            "restore_refresh", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<FeedUpdateWorker>().setInputData(workDataOf(
                FeedUpdateWorker.KEY_FEED_ID to FeedUpdateWorker.ALL_FEEDS, FeedUpdateWorker.KEY_IS_MANUAL to true
            )).build()
        )
        PlaybackWidgetState.clear(context)
        PlayerWidgetProvider.notifyUpdate(context)
        FeedListWidgetProvider.notifyUpdate(context)
    }
}
