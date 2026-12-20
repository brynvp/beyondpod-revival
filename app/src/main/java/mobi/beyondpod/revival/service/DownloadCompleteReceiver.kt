package mobi.beyondpod.revival.service

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import mobi.beyondpod.revival.data.local.dao.EpisodeDao
import mobi.beyondpod.revival.data.local.entity.DownloadStateEnum
import mobi.beyondpod.revival.data.repository.FinishedDownloads

private const val TAG = "BP.DownloadReceiver"

/**
 * Receives [DownloadManager.ACTION_DOWNLOAD_COMPLETE] and updates the episode's
 * download state in the database.
 *
 * The Android [DownloadManager] runs in the system process — the actual download
 * bytes never touch this app's process. When the download finishes (success or
 * failure), the system broadcasts ACTION_DOWNLOAD_COMPLETE with the download ID.
 *
 * We store the system download ID in [EpisodeEntity.downloadId] at enqueue time,
 * so we can look the episode up here and update its state accordingly. The broadcast can be missed, for example when
 * the app is force-stopped. [FinishedDownloads] then records the file at the next app start or feed update.
 *
 * After marking the episode DOWNLOADED we immediately call [DownloadChain.startNext]
 * for the same feed, which has a time limit. This chains downloads without requiring WorkManager to schedule the next
 * run — critical for keeping downloads alive while the screen is locked and Doze mode has
 * deferred WorkManager. ACTION_DOWNLOAD_COMPLETE is a system broadcast delivered even during
 * Doze, so this chain continues regardless of screen state.
 *
 * Not an `@AndroidEntryPoint`: see [canUseHilt].
 */
class DownloadCompleteReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        val episodeDao: EpisodeDao
        val downloadManager: DownloadManager
        val finishedDownloads: FinishedDownloads
        val downloadChain: DownloadChain
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        val dmId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
        if (dmId == -1L || !context.canUseHilt) return

        val dependencies = EntryPointAccessors.fromApplication(context, Dependencies::class.java)
        launchAsync(TAG, "Handling finished download $dmId") { dependencies.handleDownloadComplete(dmId) }
    }

    private suspend fun Dependencies.handleDownloadComplete(dmId: Long) {
        // Find the episode that was downloading with this system download ID
        val episode = episodeDao.getEpisodeByDownloadManagerId(dmId) ?: return

        if (finishedDownloads.record(episode)) {
            // Chain: immediately queue the next episode for this feed.
            // WorkManager is deferred during Doze, so without this the download
            // queue stalls when the screen is locked. ACTION_DOWNLOAD_COMPLETE is
            // a system broadcast — it fires even during Doze — keeping the chain alive.
            //
            // mobileAllowed stays false: the repository checks the Wi-Fi-only setting itself and
            // uses mobile data when that is off. Passing true here would let a chained download
            // carry on over mobile data after Wi-Fi drops.
            AppLog.d(TAG, "episode=${episode.id} DOWNLOADED — triggering next auto-download for feed=${episode.feedId}")
            downloadChain.startNext(episode.feedId)
            return
        }

        if (episode.downloadState != DownloadStateEnum.DOWNLOADING && episode.downloadState != DownloadStateEnum.QUEUED) return
        val reason = downloadManager.query(DownloadManager.Query().setFilterById(dmId)).use { cursor ->
            if (!cursor.moveToFirst()) return   // removed, for example because the user cancelled it
            val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            // reason codes are documented in DownloadManager. Successful here means that the file is gone.
            // PAUSED, PENDING and RUNNING should not arrive here; if they do, the state stays as it is.
            val reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
            if (status != DownloadManager.STATUS_FAILED && status != DownloadManager.STATUS_SUCCESSFUL) return
            AppLog.w(TAG, "Download failed for episode ${episode.id}, dmId=$dmId, status=$status, reason=$reason")
            if (status == DownloadManager.STATUS_FAILED) FailureReasons.forDownload(reason)
            else "the file disappeared after the download"
        }
        finishedDownloads.fail(episode, reason)
    }
}
