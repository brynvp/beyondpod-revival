package com.wittrplayer.app.data.backup

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.documentfile.provider.DocumentFile
import androidx.room.Room
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.wittrplayer.app.BuildConfig
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.repository.FinishedDownloads
import com.wittrplayer.app.data.repository.PlaylistRepository
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.service.AppLog
import com.wittrplayer.app.service.logErrors
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** A backup that the user picked, for the question before it is restored. [file] is a copy that the app owns. */
data class BackupInfo(val file: File, val createdAt: Long?, val feeds: Int?, val episodes: Int?, val isFirstFormat: Boolean)

private const val TAG = "WP.Backup"

/** Makes and restores full backups (§7.9). [BackupArchive] knows what is in the file. */
@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: WittrPlayerDatabase,
    private val dataStore: DataStore<Preferences>,
    private val downloadManager: DownloadManager,
    private val finishedDownloads: FinishedDownloads,
    private val downloadedFiles: DownloadedFiles,
    private val playlistRepository: PlaylistRepository,
    private val appState: RestoreAppState,
    private val storage: BackupStorage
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

    /**
     * Replaces the automatic backups that are due. All of them get the same content.
     *
     * An empty library never replaces a backup with podcasts. That would happen after the data of the app was cleared, or
     * when the user picks a folder with older backups before restoring one.
     *
     * @param onlyMissing only makes the ones that do not exist
     */
    suspend fun backUp(onlyMissing: Boolean = false, now: Long = System.currentTimeMillis()) = automatic { prefs, files ->
        val due = BackupSlot.entries.filter { slot ->
            val key = slot.lastKey ?: return@filter false
            if (files.find(slot) == null) return@filter true
            val last = prefs[key]
            // Made by another installation, or before the data was cleared. It gets a full period, so it can be restored.
            if (last == null) {
                val madeAt = files.describe(slot)?.createdAt ?: 0L
                dataStore.edit {
                    it[key] = now
                    it[AppSettings.AUTO_BACKUP_LAST] = maxOf(madeAt, it[AppSettings.AUTO_BACKUP_LAST] ?: 0L)
                }
            }
            !onlyMissing && last != null && slot.isDue(last, now, installedAt, ZoneId.systemDefault())
        }
        store(due, files, now)
    }

    /** For when automatic backup is off. The one from before an update is always made, and may still wait for its folder. */
    suspend fun deliverUpdateBackup() = withContext(Dispatchers.IO + NonCancellable) {
        if (!UpdateBackup.waitingFile(context).isFile) return@withContext
        lock.withLock { UpdateBackup.deliver(context, storage.files(dataStore.data.first())) }
    }

    /**
     * Android 8 and 9: the user gave access to Download, so the backups move there from the folder of the app. A backup that
     * is there already, from an earlier installation, stays and gets a full period before it is replaced.
     */
    suspend fun moveToDownload() = withContext(Dispatchers.IO + NonCancellable) {
        lock.withLock {
            val old = storage.filesInAppFolder()
            val new = storage.files(dataStore.data.first())
            for (slot in BackupSlot.entries) {
                val item = old.find(slot) ?: continue
                if (new.find(slot) != null) continue
                withTempFile { file ->
                    old.read(item).use { input -> file.outputStream().use { input.copyTo(it) } }
                    new.replace(slot, file)
                }
                old.delete(item)
            }
            dataStore.edit { prefs ->
                prefs.remove(AppSettings.AUTO_BACKUP_ERROR)
                BackupSlot.entries.forEach { slot -> slot.lastKey?.let { prefs -= it } }
            }
        }
    }

    /** Replaces the daily backup, because the user asked for it. */
    suspend fun backUpNow(now: Long = System.currentTimeMillis()) = automatic { _, files ->
        if (store(listOf(BackupSlot.DAILY), files, now).isEmpty()) {
            throw BackupException("There are no podcasts to back up. The earlier backup is still there.")
        }
    }

    private suspend fun automatic(block: suspend (Preferences, SafeBackupFiles) -> Unit) = withContext(Dispatchers.IO + NonCancellable) {
        lock.withLock {
            try {
                val prefs = dataStore.data.first()
                val files = storage.files(prefs)
                // Neither may stop a new backup. When the folder itself does not work, that fails as well and says why.
                logErrors(TAG, "Finishing an earlier backup") { BackupSlot.entries.forEach(files::settle) }
                logErrors(TAG, "Storing the backup from before an update") { UpdateBackup.deliver(context, files) }
                block(prefs, files)
                dataStore.edit { it.remove(AppSettings.AUTO_BACKUP_ERROR) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: BackupException) {
                throw e
            } catch (e: Exception) {   // storage apps throw all kinds of them
                throw IOException("The backup could not be made. The earlier one is still there.", e)
            }
        }
    }

    /** Returns the slots that got a new backup. */
    private suspend fun store(slots: List<BackupSlot>, files: SafeBackupFiles, now: Long): List<BackupSlot> {
        val isEmpty = db.feedDao().getAllFeedsList().isEmpty()
        val wanted = if (!isEmpty) slots else slots.filter { slot ->
            val existing = files.describe(slot)
            existing == null || existing.feeds == 0   // unknown when it cannot be read: then it stays too
        }
        if (wanted.isEmpty()) return wanted
        withTempFile { file ->
            writeTo(file, now)
            for (slot in wanted) {
                files.replace(slot, file)
                dataStore.edit {
                    it[slot.lastKey!!] = now
                    it[AppSettings.AUTO_BACKUP_LAST] = now
                }
            }
        }
        AppLog.i(TAG, "Made the backups $wanted")
        return wanted
    }

    private fun SafeBackupFiles.describe(slot: BackupSlot): Description? = find(slot)?.let { item ->
        runCatching { BackupArchive.describe(read(item)) }.getOrNull() ?: Description(item.modified, null, null, null)
    }

    /** The automatic backups that exist, for the user to choose from. */
    suspend fun saved(): Map<BackupSlot, Description> = withContext(Dispatchers.IO) {
        val found = mutableMapOf<BackupSlot, Description>()
        logErrors(TAG, "Reading the backup folder") {
            val files = storage.files(dataStore.data.first())
            BackupSlot.entries.forEach { slot -> files.describe(slot)?.let { found[slot] = it } }
        }
        val waiting = UpdateBackup.waitingFile(context).takeIf { it.isFile }
            ?.let { file -> runCatching { BackupArchive.describe(file.inputStream()) }.getOrNull() }
        if (waiting != null) found[BackupSlot.BEFORE_UPDATE] = waiting
        found
    }

    private val installedAt: Long
        get() = context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime

    private suspend fun writeTo(file: File, now: Long = System.currentTimeMillis()) {
        val settings = SettingsBackup.toJson(dataStore.data.first())
        db.withTransaction {
            file.outputStream().use {
                BackupArchive.write(db.openHelper.writableDatabase, settings, BuildConfig.VERSION_NAME, now, it)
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

    /** Like the other [inspect], for an automatic backup. */
    suspend fun inspect(slot: BackupSlot): BackupInfo = withContext(Dispatchers.IO) {
        val waiting = UpdateBackup.waitingFile(context)
        if (slot == BackupSlot.BEFORE_UPDATE && waiting.isFile) {
            return@withContext inspectCopy { waiting.copyTo(it, overwrite = true) }
        }
        val files = storage.files(dataStore.data.first())
        val item = files.find(slot) ?: throw BackupException("This backup is not there any more.")
        files.read(item).use { source -> inspectCopy { file -> file.outputStream().use { source.copyTo(it) } } }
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
            if (BackupArchive.open(file).use { it.isDatabase }) migrate(file)
            return BackupArchive.open(file).use {
                BackupInfo(file, it.createdAt, it.feedCount, it.episodeCount, isFirstFormat = it.formatVersion == 1)
            }
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
    }

    /** Replaces the backup from before an update in [file] by one that can be restored, with the migrations of the app. */
    private fun migrate(file: File) {
        val folder = File(context.cacheDir, "migrate_${file.name}").apply { deleteRecursively(); mkdirs() }
        try {
            val database = File(folder, "old.db")
            val result = File(folder, "new.tmp")
            BackupArchive.open(file).use { archive ->
                archive.extractDatabase(database)
                val old = Room.databaseBuilder(context, WittrPlayerDatabase::class.java, database.path)
                    .addMigrations(*WittrPlayerDatabase.ALL_MIGRATIONS).build()
                try {
                    result.outputStream().use {
                        BackupArchive.write(
                            old.openHelper.writableDatabase, archive.settingsText(), archive.appVersion.orEmpty(),
                            archive.createdAt ?: 0L, it
                        )
                    }
                } finally {
                    old.close()
                }
            }
            result.copyTo(file, overwrite = true)
        } finally {
            folder.deleteRecursively()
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
        AppLog.i(TAG, "Restored a backup with ${info.feeds} feeds and ${info.episodes} episodes")
    }

    /** Deletes the safety backup after a week. Run at every app start. */
    suspend fun expireUndo() = withContext(Dispatchers.IO) {
        lock.withLock { undo.expire(db.episodeDao().getDownloadedPaths().toSet(), downloadedFiles::isInPodcastFolder) }
    }

    // ── The folder for automatic backups ──────────────────────────────────────

    /** Starts using the folder that the user picked, or the one in Download when [uri] is null. */
    suspend fun useFolder(uri: Uri?) = withContext(Dispatchers.IO) {
        val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (uri != null) context.contentResolver.takePersistableUriPermission(uri, access)
        lock.withLock {
            val before = dataStore.data.first()
            val old = before[AppSettings.AUTO_BACKUP_FOLDER]
            dataStore.edit {
                it.remove(AppSettings.AUTO_BACKUP_ERROR)
                if (old != uri?.toString()) {
                    if (uri == null) it.remove(AppSettings.AUTO_BACKUP_FOLDER) else it[AppSettings.AUTO_BACKUP_FOLDER] = uri.toString()
                    BackupSlot.entries.forEach { slot -> slot.lastKey?.let { key -> it -= key } }
                }
            }
            if (old == uri?.toString()) return@withLock
            logErrors(TAG, "Copying the backup from before an update") { copyUpdateBackup(from = before) }
            if (old != null && storage.hasWriteAccess(old.toUri())) {
                // Android allows an app only so many folders. One that is also a podcast stays readable.
                val isFeed = db.feedDao().getFeedByUrl(old) != null
                context.contentResolver.releasePersistableUriPermission(
                    old.toUri(), if (isFeed) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else access
                )
            }
        }
    }

    /** The other backups are made again in the new folder. This one cannot be, so it comes along. */
    private suspend fun copyUpdateBackup(from: Preferences) {
        val new = storage.files(dataStore.data.first())
        if (new.find(BackupSlot.BEFORE_UPDATE) != null) return
        val old = storage.files(from)
        val item = old.find(BackupSlot.BEFORE_UPDATE) ?: return
        withTempFile { file ->
            old.read(item).use { input -> file.outputStream().use { input.copyTo(it) } }
            new.replace(BackupSlot.BEFORE_UPDATE, file)
        }
    }

    /**
     * For the first start of an installation. Android may have restored the settings of another phone, with a folder that
     * this one has no access to. Then the one in Download is used.
     */
    suspend fun forgetFolderOfOtherPhone() {
        val folder = dataStore.data.first()[AppSettings.AUTO_BACKUP_FOLDER]
        if (folder == null || !storage.hasWriteAccess(folder.toUri())) dataStore.edit { prefs ->
            SettingsBackup.FORGOTTEN_ON_ANOTHER_PHONE.forEach { prefs.remove(it) }
        }
    }

    suspend fun folderName(uri: String): String? =
        withContext(Dispatchers.IO) { DocumentFile.fromTreeUri(context, uri.toUri())?.name }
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
