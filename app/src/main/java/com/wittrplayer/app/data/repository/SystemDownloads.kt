package com.wittrplayer.app.data.repository

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import com.wittrplayer.app.data.local.dao.EpisodeDao
import com.wittrplayer.app.service.AppLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Takes over what an earlier version of the app gave to Android's DownloadManager, once, at the first start after the
 * update. A finished download is recorded where it is. An unfinished one is taken back, which deletes its partial file, and
 * the app downloads it again itself. Nothing else in the app uses DownloadManager. This class can go when nobody updates
 * from a version before 2026-12-24 any more.
 */
@Singleton
class SystemDownloads @Inject constructor(
    @ApplicationContext private val context: Context, private val episodeDao: EpisodeDao, private val finishedDownloads: FinishedDownloads
) {
    private val lock = Mutex()
    private val marker get() = File(context.noBackupFilesDir, "own_downloads")

    suspend fun takeOver() = withContext(Dispatchers.IO + NonCancellable) {
        lock.withLock {
            if (marker.exists()) return@withLock
            val manager = context.getSystemService(DownloadManager::class.java) ?: return@withLock
            for (episode in episodeDao.getSystemDownloads()) {
                val dmId = episode.downloadId ?: continue
                val file = manager.completeFile(dmId)
                if (file != null && finishedDownloads.record(episode, file)) continue
                manager.remove(dmId)   // deletes its file too
                episodeDao.takeOverDownload(episode.id)   // last: from here on DownloadRunner may start it
                AppLog.i("WP.Download", "episode=${episode.id} was unfinished in DownloadManager and starts again")
            }
            manager.removeUnfinished()
            marker.createNewFile()
        }
    }

    private fun DownloadManager.completeFile(dmId: Long): File? = query(DownloadManager.Query().setFilterById(dmId))?.use { c ->
        if (!c.moveToFirst() || c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) != DownloadManager.STATUS_SUCCESSFUL) return null
        c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))?.let { Uri.parse(it).path }?.let(::File)?.takeIf { it.exists() }
    }

    /** Downloads that the database does not know. The entries of finished ones stay: removing those deletes their files. */
    private fun DownloadManager.removeUnfinished() {
        val unfinished = DownloadManager.STATUS_PENDING or DownloadManager.STATUS_RUNNING or DownloadManager.STATUS_PAUSED or DownloadManager.STATUS_FAILED
        val ids = query(DownloadManager.Query().setFilterByStatus(unfinished))?.use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID))) }
        }.orEmpty()
        if (ids.isNotEmpty()) remove(*ids.toLongArray())
    }
}
