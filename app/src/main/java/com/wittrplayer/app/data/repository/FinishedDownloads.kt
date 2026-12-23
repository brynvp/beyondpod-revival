package com.wittrplayer.app.data.repository

import android.app.DownloadManager
import android.net.Uri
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

/**
 * Records downloads that Android's [DownloadManager] has finished. Both the completion broadcast and the checks for a
 * missed broadcast go through here, so a complete file is always marked downloaded.
 *
 * `DownloadManager.remove()` also deletes the file. Call [record] first wherever a download is about to be removed.
 */
class FinishedDownloads @Inject constructor(
    private val db: WittrPlayerDatabase,
    private val downloadManager: DownloadManager,
    private val dataStore: DataStore<Preferences>,
    private val notifications: UserNotifications
) {
    private val episodeDao = db.episodeDao()

    /** Marks [episode] downloaded when its file is complete. Returns true when it is. */
    suspend fun record(episode: EpisodeEntity): Boolean {
        val dmId = episode.downloadId ?: return false
        val file = completeFile(dmId) ?: return false
        val prefs = dataStore.data.first()
        val changed = db.withTransaction { store(episode, dmId, file, prefs) }
        if (changed) {
            AppLog.i("WP.Download", "episode=${episode.id} dmId=$dmId is complete, marked DOWNLOADED")
            notifications.downloadComplete(episode.title)
        }
        return true
    }

    /**
     * A manual download that goes to the top of My Episodes also plays next when My Episodes is playing. This is the
     * one addition by the app that changes the queue, and only because the user asked for the episode.
     */
    private suspend fun store(episode: EpisodeEntity, dmId: Long, file: File, prefs: Preferences): Boolean {
        val place = prefs.manualDownloadPlace
        val settings = FeedSettings(db.feedDao().getFeedById(episode.feedId), prefs)
        val myEpisodes = db.smartPlaylistDao().getMyEpisodesPlaylist()?.id
        val playing = myEpisodes?.let { db.queueSnapshotDao().currentEpisodeFrom(it) }
            ?.takeIf { it == PlaybackStateHolder.currentlyPlayingEpisodeId }
        val wasListed = episodeDao.getEpisodeById(episode.id)?.isInMyEpisodes == true
        val changed = episodeDao.markDownloadComplete(
            episode.id, dmId, file.absolutePath, file.length(), System.currentTimeMillis(),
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

    /** Records every finished download of [feedId], or of all feeds when it is null. */
    suspend fun recordAll(feedId: Long? = null) {
        val waiting = if (feedId == null) episodeDao.getAllDownloadingEpisodes()
                      else episodeDao.getDownloadingEpisodesForFeed(feedId)
        waiting.forEach { record(it) }
    }

    /**
     * Marks [episode] FAILED, which shows the retry button and stops auto-download from trying again. The reason shows in
     * the details of the episode. When the user asked for the download, a message in the app says it as well. The
     * notification is left out when that message is on screen. Both are left out when the app tried again by itself and it
     * failed for the same reason.
     */
    suspend fun fail(episode: EpisodeEntity, reason: String, isManual: Boolean = episode.isManualDownload) {
        AppLog.w("WP.Download", "episode=${episode.id} '${episode.title}' FAILED: $reason")
        val isRepeat = episodeDao.getEpisodeById(episode.id)?.downloadError == reason
        episodeDao.markDownloadFailed(episode.id, reason)
        if (isRepeat) return
        if (isManual) DownloadErrors.message.value = FailureReasons.sentence("Cannot download \"${episode.title}\"", reason)
        val isOnScreen = isManual && DownloadErrors.message.subscriptionCount.value > 0
        if (!isOnScreen) notifications.downloadFailed(episode.title, reason)
    }

    /** True when system download [dmId] has finished and its file is on the device. */
    fun hasFile(dmId: Long): Boolean = completeFile(dmId) != null

    private fun completeFile(dmId: Long): File? =
        downloadManager.query(DownloadManager.Query().setFilterById(dmId))?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            if (status != DownloadManager.STATUS_SUCCESSFUL) return null
            cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
                ?.let { Uri.parse(it).path }
                ?.let { File(it) }
                ?.takeIf { it.exists() }
        }
}
