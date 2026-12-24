package com.wittrplayer.app.data.repository

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import com.wittrplayer.app.data.local.dao.EpisodeDao
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.service.AppLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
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

    /** Exists once everything was taken over. Another file in tests. */
    internal var marker = File(context.noBackupFilesDir, "own_downloads")

    suspend fun takeOver() = withContext(Dispatchers.IO + NonCancellable) {
        lock.withLock {
            if (marker.exists()) return@withLock
            val manager = context.getSystemService(DownloadManager::class.java) ?: return@withLock
            val all = episodeDao.getSystemDownloads()
            // The Download Manager of the phone can be switched off or restricted. Then nothing of it can be asked or removed,
            // and everything it had starts again.
            val unfinished = try {
                all.filterNot { episode ->
                    episode.downloadId?.let { manager.completeFile(it) }?.let { finishedDownloads.record(episode, it) } == true
                }.also { unfinished ->
                    deleteLeftOver(manager.removeAll(unfinished.mapNotNull { it.downloadId }) + manager.removeUnfinished() + unfinished.map(::fileOf))
                }
            } catch (e: RuntimeException) {
                AppLog.w("WP.Download", "Android's download manager cannot be asked", e)
                all.filter { episodeDao.getEpisodeById(it.id)?.downloadState != DownloadStateEnum.DOWNLOADED }.also { deleteLeftOver(it.map(::fileOf)) }
            }
            for (episode in unfinished) {
                episodeDao.takeOverDownload(episode.id)   // last: from here on DownloadRunner may start it
                AppLog.i("WP.Download", "episode=${episode.id} was unfinished in DownloadManager and starts again")
            }
            marker.createNewFile()
        }
    }

    private fun DownloadManager.completeFile(dmId: Long): File? = query(DownloadManager.Query().setFilterById(dmId))?.use { c ->
        if (!c.moveToFirst() || c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) != DownloadManager.STATUS_SUCCESSFUL) return null
        c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))?.let { Uri.parse(it).path }?.let(::File)?.takeIf { it.exists() }
    }

    /** Downloads that the database does not know. The entries of finished ones stay: removing those deletes their files. */
    private fun DownloadManager.removeUnfinished(): List<File> {
        val unfinished = DownloadManager.STATUS_PENDING or DownloadManager.STATUS_RUNNING or DownloadManager.STATUS_PAUSED or DownloadManager.STATUS_FAILED
        return removeAll(query(DownloadManager.Query().setFilterByStatus(unfinished))?.use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID))) }
        }.orEmpty())
    }

    /** Returns where the removed downloads were being stored. Removing them deletes those files, but see [deleteLeftOver]. */
    private fun DownloadManager.removeAll(ids: List<Long>): List<File> {
        if (ids.isEmpty()) return emptyList()
        val files = ids.mapNotNull { id ->
            query(DownloadManager.Query().setFilterById(id))?.use { c ->
                if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)) else null
            }?.let { Uri.parse(it).path }?.let(::File)
        }
        remove(*ids.toLongArray())
        return files
    }

    /** Where the earlier version had Android store this episode. */
    private fun fileOf(episode: EpisodeEntity) = File(
        context.getExternalFilesDir(null),
        "podcasts/${episode.feedId}/${PodcastFolders.fileName(episode.title, episode.id, PodcastFolders.earlierExtensionOf(episode.url))}"
    )

    /**
     * Android can start a download once more while it is being removed, and then creates its file again just after deleting
     * it (seen on Android 11). So this looks again until nothing comes back. Only files in the app's own podcast folders, and
     * never one that belongs to an episode.
     */
    private suspend fun deleteLeftOver(files: List<File>) {
        val podcasts = File(context.getExternalFilesDir(null), "podcasts")
        val inUse = episodeDao.getDownloadedPaths().map { File(it).inFolder }.toSet()
        val ours = files.filter { it.parentFile?.parentFile?.name == podcasts.name && it.inFolder !in inUse }
            .map { File(podcasts, it.inFolder) }.distinct()
        if (ours.isEmpty()) return
        repeat(MAX_LOOKS) {
            delay(SETTLE_MS)
            if (ours.count { it.delete() } == 0 && it > 0) return
        }
    }

    /** The same file can have more than one path. */
    private val File.inFolder: String get() = "${parentFile?.name}/$name"

    private companion object {
        /** How long Android gets each time to stop the downloads that were removed. It took less than 0.1 second on CI. */
        const val SETTLE_MS = 500L
        const val MAX_LOOKS = 10
    }
}
