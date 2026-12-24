package com.wittrplayer.app.data.backup

import android.content.Context
import android.os.Environment
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.repository.FolderNode
import com.wittrplayer.app.data.repository.FolderReader
import com.wittrplayer.app.service.AppLog
import java.io.File
import java.io.IOException
import javax.inject.Inject

/** Knows which files of a restored database are really on this phone. */
class DownloadedFiles @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: WittrPlayerDatabase
) : BackupArchive.FileCheck {

    private val podcastFolders: List<File>
        get() = listOfNotNull(context.getExternalFilesDir(null), context.filesDir).map { File(it, "podcasts").canonicalFile }

    /** True for a path in the folder that the app downloads to. */
    fun isInPodcastFolder(path: String): Boolean = try {
        File(path).canonicalFile.let { file -> podcastFolders.any { file.startsWith(it) } }
    } catch (_: IOException) {
        false
    }

    override fun isDownload(path: String): Boolean = isInPodcastFolder(path) && File(path).isFile

    override fun filesInFolder(folder: String): Set<String> {
        val reader = FolderReader(context)
        if (!reader.hasAccess(folder)) return emptySet()
        return try {
            reader.listAll(FolderNode(folder, "")).map { it.file.uri }.toSet()
        } catch (_: IOException) {
            emptySet()   // the next scan that can read the folder marks its files as present again
        }
    }

    /**
     * Android can restore the database by itself, after a new installation or on a new phone, but never the audio. Then
     * downloads without a file are no longer marked as downloaded, and unfinished ones of the old phone are forgotten.
     *
     * Runs once in each installation, which the marker file shows. Android leaves the folder of that file out of its
     * backups. It must finish before the app goes on with its downloads.
     *
     * @return true when this was the first start of the installation
     */
    suspend fun checkAfterSystemRestore(): Boolean = withContext(Dispatchers.IO) {
        val marker = File(context.noBackupFilesDir, "files_checked")
        if (marker.exists() || Environment.getExternalStorageState() != Environment.MEDIA_MOUNTED) return@withContext false
        val missing = db.withTransaction { resetMissingDownloads() }
        if (missing > 0) AppLog.i("WP.Backup", "$missing downloads are not on this phone")
        marker.createNewFile()
        true
    }

    private fun resetMissingDownloads(): Int {
        val sql = db.openHelper.writableDatabase
        val folders = sql.query("SELECT id, virtualFeedFolderPath FROM feeds WHERE isVirtualFeed = 1").use { c ->
            buildMap { while (c.moveToNext()) put(c.getLong(0), c.getString(1)?.let(::filesInFolder).orEmpty()) }
        }
        val missing = sql.query(
            "SELECT id, feedId, downloadState, localFilePath FROM episodes " +
                "WHERE downloadState IN ('DOWNLOADED', 'DOWNLOADING') OR downloadId IS NOT NULL"
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val path = c.getString(3)
                    val isFine = c.getString(2) == "DOWNLOADED" && path != null &&
                        (folders[c.getLong(1)]?.contains(path) ?: File(path).isFile)
                    if (!isFine) add(c.getLong(0))
                }
            }
        }
        missing.forEach { id ->
            sql.execSQL(
                "UPDATE episodes SET downloadId = NULL, localFilePath = NULL, downloadState = CASE " +
                    "WHEN downloadState IN ('DOWNLOADED', 'DOWNLOADING', 'QUEUED') THEN 'NOT_DOWNLOADED' ELSE downloadState END " +
                    "WHERE id = ?", arrayOf(id)
            )
        }
        return missing.size
    }
}
