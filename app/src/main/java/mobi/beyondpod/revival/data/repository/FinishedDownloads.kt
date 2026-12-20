package mobi.beyondpod.revival.data.repository

import android.app.DownloadManager
import android.net.Uri
import android.util.Log
import mobi.beyondpod.revival.data.local.dao.EpisodeDao
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.service.DownloadErrors
import java.io.File
import javax.inject.Inject

/**
 * Records downloads that Android's [DownloadManager] has finished. Both the completion broadcast and the checks for a
 * missed broadcast go through here, so a complete file is always marked downloaded.
 *
 * `DownloadManager.remove()` also deletes the file. Call [record] first wherever a download is about to be removed.
 */
class FinishedDownloads @Inject constructor(
    private val episodeDao: EpisodeDao,
    private val downloadManager: DownloadManager
) {
    /** Marks [episode] downloaded when its file is complete. Returns true when it is. */
    suspend fun record(episode: EpisodeEntity): Boolean {
        val dmId = episode.downloadId ?: return false
        val file = completeFile(dmId) ?: return false
        val changed = episodeDao.markDownloadComplete(
            episode.id, dmId, file.absolutePath, file.length(), System.currentTimeMillis()
        )
        if (changed > 0) Log.i("BP.Download", "episode=${episode.id} dmId=$dmId is complete, marked DOWNLOADED")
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
     * the details of the episode. When the user asked for the download, a message says it at once.
     */
    suspend fun fail(episode: EpisodeEntity, reason: String, isManual: Boolean = episode.isManualDownload) {
        Log.w("BP.Download", "episode=${episode.id} '${episode.title}' FAILED: $reason")
        episodeDao.markDownloadFailed(episode.id, reason)
        if (isManual) DownloadErrors.message.value = "Cannot download \"${episode.title}\": $reason"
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
