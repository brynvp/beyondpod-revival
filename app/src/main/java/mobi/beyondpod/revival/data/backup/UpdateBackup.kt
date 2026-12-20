package mobi.beyondpod.revival.data.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import mobi.beyondpod.revival.BuildConfig
import mobi.beyondpod.revival.data.settings.isAutoBackupOn
import mobi.beyondpod.revival.service.AppLog
import mobi.beyondpod.revival.service.logErrors
import java.io.File
import java.nio.ByteBuffer

private const val TAG = "BP.Backup"

/**
 * The backup from before an update changes the database. It holds the database itself, as the old version left it, because
 * only the migrations know how to read that. [run] makes it just before Room opens the database.
 *
 * A failure is logged and does not stop the update: the app cannot work with the old database.
 */
class UpdateBackup(
    private val context: Context,
    private val settings: DataStore<Preferences>,
    private val storage: BackupStorage,
    private val database: File,
    private val version: Int
) {
    fun run() = synchronized(LOCK) {
        logErrors(TAG, "The backup before an update") {
            if (!isOld()) return@logErrors
            val prefs = runBlocking { settings.data.first() }   // never on the main thread: Room opens no database there
            if (!prefs.isAutoBackupOn) return@logErrors
            make(SettingsBackup.toJson(prefs))
            // Right now, in case the update itself fails. But a slow cloud folder must not keep the app waiting.
            val delivery = CoroutineScope(Dispatchers.IO).async {
                logErrors(TAG, "Storing the backup from before an update") { deliver(context, storage.files(prefs)) }
            }
            runBlocking { withTimeoutOrNull(MAX_WAIT_MS) { delivery.await() } }
        }
    }

    /** Looks in the header first, which saves opening the database. With a write-ahead log it can be behind, never ahead. */
    private fun isOld(): Boolean {
        if (!database.isFile || database.length() < 100) return false
        val header = database.inputStream().use { input -> ByteArray(100).also { input.read(it) } }
        if (ByteBuffer.wrap(header).getInt(60) == version) return false
        return openSafely(database).use { it.version } in 1 until version
    }

    private fun make(settings: String) {
        val folder = File(context.cacheDir, "before_update").apply { deleteRecursively(); mkdirs() }
        try {
            // With the write-ahead log, which can hold the latest changes. Nothing has opened the database yet.
            val copy = File(folder, "copy.db")
            for (end in listOf("", "-wal", "-journal")) {
                File(database.path + end).takeIf { it.isFile }?.copyTo(File(copy.path + end))
            }
            val archive = File(folder, "backup.tmp")
            archive.outputStream().use {
                BackupArchive.writeDatabase(copy, settings, BuildConfig.VERSION_NAME, System.currentTimeMillis(), it)
            }
            BackupArchive.check(archive)
            synchronized(DELIVERY) { archive.copyTo(waitingFile(context), overwrite = true) }
            AppLog.i(TAG, "Made a backup before the update to ${BuildConfig.VERSION_NAME}")
        } finally {
            folder.deleteRecursively()
        }
    }

    companion object {
        private const val MAX_WAIT_MS = 15_000L
        private val LOCK = Any()
        private val DELIVERY = Any()

        /** Made, but not in the backup folder yet. The next backup tries that again. */
        fun waitingFile(context: Context) = File(context.noBackupFilesDir, "before_update.${BackupFile.EXTENSION}")

        /** Puts a backup that is still waiting in the backup folder. */
        fun deliver(context: Context, files: SafeBackupFiles): Unit = synchronized(DELIVERY) {
            val file = waitingFile(context)
            if (file.isFile) {
                files.replace(BackupSlot.BEFORE_UPDATE, file)
                file.delete()
            }
        }

        /** Opens a database without Android's default of deleting it when it is damaged. */
        fun openSafely(file: File): SQLiteDatabase =
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE) {
                throw SQLiteDatabaseCorruptException("The database is damaged")
            }
    }
}

/** Runs [beforeOpen] before the database is opened for the first time, and so before any migration. */
class OpenHelperWithBackup(
    private val helper: SupportSQLiteOpenHelper,
    beforeOpen: () -> Unit
) : SupportSQLiteOpenHelper by helper {

    private val once by lazy { beforeOpen() }

    override val writableDatabase: SupportSQLiteDatabase get() { once; return helper.writableDatabase }
    override val readableDatabase: SupportSQLiteDatabase get() { once; return helper.readableDatabase }
}
