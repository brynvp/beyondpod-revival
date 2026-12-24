package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.service.AppLog
import com.wittrplayer.app.service.DownloadErrors
import com.wittrplayer.app.service.FailureReasons
import java.io.File
import javax.inject.Inject
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.room.withTransaction
import kotlinx.coroutines.flow.first
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.QueueSnapshotItemEntity
import com.wittrplayer.app.data.settings.FeedSettings
import com.wittrplayer.app.data.settings.MyEpisodesPlace
import com.wittrplayer.app.data.settings.manualDownloadPlace
import com.wittrplayer.app.service.PlaybackStateHolder
import com.wittrplayer.app.service.UserNotifications

/** Records how a download ended: the file is there, or it failed. */
class FinishedDownloads @Inject constructor(
    private val db: WittrPlayerDatabase,
    private val dataStore: DataStore<Preferences>,
    private val notifications: UserNotifications
) {
    private val episodeDao = db.episodeDao()

    /** Marks [episode] downloaded, with its complete [file]. Returns false when it is not being downloaded any more. */
    suspend fun record(episode: EpisodeEntity, file: File): Boolean {
        val prefs = dataStore.data.first()
        val changed = db.withTransaction { store(episode, file, prefs) }
        if (changed) {
            AppLog.i("WP.Download", "episode=${episode.id} is complete, marked DOWNLOADED")
            notifications.downloadComplete(episode.title)
        }
        return changed
    }

    /**
     * A manual download that goes to the top of My Episodes also plays next when My Episodes is playing. This is the
     * one addition by the app that changes the queue, and only because the user asked for the episode.
     */
    private suspend fun store(episode: EpisodeEntity, file: File, prefs: Preferences): Boolean {
        val place = prefs.manualDownloadPlace
        val settings = FeedSettings(db.feedDao().getFeedById(episode.feedId), prefs)
        val myEpisodes = db.smartPlaylistDao().getMyEpisodesPlaylist()?.id
        val playing = myEpisodes?.let { db.queueSnapshotDao().currentEpisodeFrom(it) }
            ?.takeIf { it == PlaybackStateHolder.currentlyPlayingEpisodeId }
        val wasListed = episodeDao.getEpisodeById(episode.id)?.isInMyEpisodes == true
        val changed = episodeDao.markDownloadComplete(
            episode.id, file.absolutePath, file.length(), System.currentTimeMillis(),
            settings.addsDownloadsToMyEpisodes, place, topIsAfter = playing
        )
        if (changed == 0) return false

        val stored = episodeDao.getEpisodeById(episode.id) ?: return true
        if (playing != null && place == MyEpisodesPlace.TOP && stored.isManualDownload && stored.isInMyEpisodes && !wasListed) {
            db.queueSnapshotDao().playNextFrom(myEpisodes, QueueSnapshotItemEntity(
                snapshotId = 0L, position = 0,   // both set when it is added
                episodeId = stored.id,
                episodeTitleSnapshot = stored.title,
                feedTitleSnapshot = db.feedDao().getFeedById(stored.feedId)?.title.orEmpty(),
                localFilePathSnapshot = stored.localFilePath,
                episodeUrlSnapshot = stored.url
            ))
        }
        return true
    }

    /**
     * Marks [episode] FAILED, which shows the retry button and stops auto-download from trying again. The reason shows in
     * the details of the episode. When the user asked for the download, a message in the app says it as well. The
     * notification is left out when that message is on screen. Both are left out when the app tried again by itself and it
     * failed for the same reason.
     *
     * @param isRunning the episode was claimed and its download started, see [EpisodeDao.markRunningDownloadFailed]
     */
    suspend fun fail(episode: EpisodeEntity, reason: String, isManual: Boolean = episode.isManualDownload, isRunning: Boolean = false) {
        val isRepeat = episodeDao.getEpisodeById(episode.id)?.downloadError == reason
        // A download that runs may have been cancelled or released in this moment. Then nothing failed.
        if (isRunning) { if (episodeDao.markRunningDownloadFailed(episode.id, reason) == 0) return } else episodeDao.markDownloadFailed(episode.id, reason)
        AppLog.w("WP.Download", "episode=${episode.id} FAILED: $reason")
        if (isRepeat) return
        if (isManual) DownloadErrors.message.value = FailureReasons.sentence("Cannot download \"${episode.title}\"", reason)
        val isOnScreen = isManual && DownloadErrors.message.subscriptionCount.value > 0
        if (!isOnScreen) notifications.downloadFailed(episode.title, reason)
    }
}
