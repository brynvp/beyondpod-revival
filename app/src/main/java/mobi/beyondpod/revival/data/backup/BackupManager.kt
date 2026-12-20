package mobi.beyondpod.revival.data.backup

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import mobi.beyondpod.revival.BuildConfig
import mobi.beyondpod.revival.data.local.BeyondPodDatabase
import mobi.beyondpod.revival.data.repository.FinishedDownloads
import mobi.beyondpod.revival.data.repository.PlaylistRepository
import mobi.beyondpod.revival.data.settings.AppSettings
import mobi.beyondpod.revival.data.settings.autoBackupCopies
import mobi.beyondpod.revival.service.AppLog
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton

/** A backup that the user picked, for the question before it is restored. [file] is a copy that the app owns. */
data class BackupInfo(val file: File, val createdAt: Long?, val feeds: Int?, val episodes: Int?, val isFirstFormat: Boolean)

/** Makes and restores full backups (§7.9). [BackupArchive] knows what is in the file. */
@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: BeyondPodDatabase,
    private val dataStore: DataStore<Preferences>,
    private val downloadManager: DownloadManager,
    private val finishedDownloads: FinishedDownloads,
    private val downloadedFiles: DownloadedFiles,
    private val playlistRepository: PlaylistRepository,
    private val appState: RestoreAppState
) {
    /** One at a time: a backup made halfway through a restore would be of no use. */
    private val lock = Mutex()
    private val undo by lazy { RestoreUndo(context) }   // reads the disk, so not on the main thread

    // ── Backup ────────────────────────────────────────────────────────────────

    /** Writes a backup to the file that the user picked. */
    suspend fun exportTo(uri: Uri) = withContext(Dispatchers.IO + NonCancellable) {
        lock.withLock {
            withTempFile { file ->
                writeTo(file)
                copy(file, uri)
            }
        }
    }

    /** Adds a backup to the folder for automatic backups, and removes the oldest ones there. */
    suspend fun exportToFolder() = withContext(Dispatchers.IO + NonCancellable) {
        val prefs = dataStore.data.first()
        val uri = prefs[AppSettings.AUTO_BACKUP_FOLDER]?.let(Uri::parse)?.takeIf { hasWriteAccess(it) }
        val folder = uri?.let { DocumentFile.fromTreeUri(context, it) }?.takeIf { it.isDirectory && it.canWrite() }
            ?: throw BackupException("The folder for automatic backups cannot be used any more. Choose it again.")
        lock.withLock {
            withTempFile { file ->
                writeTo(file)
                val target = folder.createFile(BackupFile.MIME_TYPE, BackupFile.automaticName(LocalDateTime.now()))
                    ?: throw IOException("The folder does not accept a new file")
                try {
                    copy(file, target.uri)
                } catch (e: Exception) {
                    target.delete()   // half a backup is worse than none
                    throw e
                }
            }
            // Only now that there is a new one
            val files = folder.listFiles().filter { it.isFile }.mapNotNull { file -> file.name?.let { it to file } }.toMap()
            BackupFile.tooMany(files.keys.toList(), prefs.autoBackupCopies).forEach { files.getValue(it).delete() }
        }
    }

    private suspend fun writeTo(file: File) {
        val settings = SettingsBackup.toJson(dataStore.data.first())
        db.withTransaction {
            file.outputStream().use {
                BackupArchive.write(db.openHelper.writableDatabase, settings, BuildConfig.VERSION_NAME, System.currentTimeMillis(), it)
            }
        }
    }

    private fun copy(file: File, uri: Uri) {
        context.openForWriting(uri).use { out -> file.inputStream().use { it.copyTo(out) } }
    }

    private inline fun <T> withTempFile(block: (File) -> T): T {
        val file = File.createTempFile("backup", ".tmp", context.cacheDir)
        try {
            return block(file)
        } finally {
            file.delete()
        }
    }

    // ── Restore ───────────────────────────────────────────────────────────────

    /** Copies the file that the user picked and checks it. Changes nothing yet. Throws a [BackupException] with the reason. */
    suspend fun inspect(uri: Uri): BackupInfo = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException("The file cannot be opened")
        input.use { source -> inspectCopy { file -> file.outputStream().use { source.copyTo(it) } } }
    }

    /** The state before the last restore, or null when there is no restore that can be undone. */
    suspend fun inspectUndo(): BackupInfo? = withContext(Dispatchers.IO) {
        if (undo.isPossible) inspectCopy { undo.backup.copyTo(it, overwrite = true) } else null
    }

    /** When the last restore was done, while it can be undone. */
    suspend fun lastRestoreTime(): Long? = withContext(Dispatchers.IO) {
        if (undo.isPossible) undo.backup.lastModified() else null
    }

    private inline fun inspectCopy(fill: (File) -> Unit): BackupInfo {
        val file = File.createTempFile("restore", ".tmp", context.cacheDir)
        try {
            fill(file)
            return BackupArchive.open(file).use {
                BackupInfo(file, it.createdAt, it.feedCount, it.episodeCount, isFirstFormat = it.formatVersion == 1)
            }
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
    }

    /** The user decided against restoring [info]. */
    suspend fun forget(info: BackupInfo) {
        withContext(Dispatchers.IO) { info.file.delete() }
    }

    /**
     * Replaces all data of the app by [info], after making a safety backup. Either everything is restored or nothing
     * changes. It does not stop when the user leaves the screen.
     */
    suspend fun restore(info: BackupInfo) = withContext(Dispatchers.IO + NonCancellable) {
        lock.withLock {
            try {
                appState.pause()
                replaceData(info)
            } finally {
                undo.discardPrepared()
                info.file.delete()
                appState.resume()
            }
        }
    }

    private suspend fun replaceData(info: BackupInfo) {
        finishedDownloads.recordAll()
        writeTo(undo.prepare())
        val dao = db.episodeDao()
        val filesBefore = dao.getDownloadedPaths() + undo.leftBehind()
        val systemDownloads = dao.getAllDownloadingEpisodes().mapNotNull { it.downloadId }.toLongArray()

        BackupArchive.open(info.file).use { archive ->
            val settings = archive.settings()
            db.withTransaction {
                archive.restoreInto(db.openHelper.writableDatabase, downloadedFiles)
                playlistRepository.seedDefaultPlaylistsIfNeeded()   // My Episodes always has to be there
                dataStore.edit { settings(it) }                     // last: when it fails, the database goes back too
            }
        }
        if (systemDownloads.isNotEmpty()) downloadManager.remove(*systemDownloads)   // their episodes are gone
        val filesAfter = dao.getDownloadedPaths().toSet()
        undo.accept(filesBefore.distinct().filter { it !in filesAfter && downloadedFiles.isInPodcastFolder(it) })
        AppLog.i("BP.Backup", "Restored a backup with ${info.feeds} feeds and ${info.episodes} episodes")
    }

    /** Deletes the safety backup after a week. Run at every app start. */
    suspend fun expireUndo() = withContext(Dispatchers.IO) {
        lock.withLock { undo.expire(db.episodeDao().getDownloadedPaths().toSet(), downloadedFiles::isInPodcastFolder) }
    }

    // ── The folder for automatic backups ──────────────────────────────────────

    /** Starts using the folder that the user picked. */
    suspend fun useFolder(uri: Uri) = withContext(Dispatchers.IO) {
        val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, access)
        val old = dataStore.data.first()[AppSettings.AUTO_BACKUP_FOLDER]?.takeIf { it != uri.toString() }
        dataStore.edit {
            it[AppSettings.AUTO_BACKUP_FOLDER] = uri.toString()
            it.remove(AppSettings.AUTO_BACKUP_ERROR)
            if (old != null) it.remove(AppSettings.AUTO_BACKUP_LAST)   // the new folder gets a backup right away
        }
        if (old != null && hasWriteAccess(Uri.parse(old))) {
            // Android allows an app only so many folders. One that is also a podcast stays readable.
            val isFeed = db.feedDao().getFeedByUrl(old) != null
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(old), if (isFeed) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else access
            )
        }
    }

    suspend fun folderName(uri: String): String? =
        withContext(Dispatchers.IO) { DocumentFile.fromTreeUri(context, Uri.parse(uri))?.name }

    private fun hasWriteAccess(uri: Uri) =
        context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
}

/** Opens [uri] and empties it first. Without that, the end of a longer file that the user replaces would stay. */
@Throws(IOException::class)
fun Context.openForWriting(uri: Uri): OutputStream {
    val out = try {
        contentResolver.openOutputStream(uri, "wt")
    } catch (_: FileNotFoundException) {
        contentResolver.openOutputStream(uri)   // not every storage app knows "wt"
    } catch (_: IllegalArgumentException) {
        contentResolver.openOutputStream(uri)
    }
    return out ?: throw FileNotFoundException("The file cannot be opened")
}
