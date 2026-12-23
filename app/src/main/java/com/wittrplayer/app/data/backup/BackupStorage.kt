package com.wittrplayer.app.data.backup

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore.MediaColumns
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import androidx.datastore.preferences.core.Preferences
import dagger.hilt.android.qualifiers.ApplicationContext
import com.wittrplayer.app.data.settings.AppSettings
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject

/** Finds the place for automatic backups: the folder that the user picked, or else the app's folder in Download. */
open class BackupStorage @Inject constructor(@ApplicationContext private val context: Context) {

    /** Throws a [BackupException] when the folder that the user picked cannot be used any more. */
    protected open fun folder(prefs: Preferences): BackupFolder {
        val picked = prefs[AppSettings.AUTO_BACKUP_FOLDER]?.toUri()
        return when {
            picked != null -> {
                if (!hasWriteAccess(picked)) {
                    throw BackupException("The folder for automatic backups cannot be used any more. Choose it again.")
                }
                DocumentFolder(context.contentResolver, picked)
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> DownloadFolder(context)
            hasDownloadAccess -> publicFolder
            else -> appFolder
        }
    }

    /** False on Android 8 and 9 until the user allows it. Newer versions need no permission for the app's own files. */
    open val hasDownloadAccess: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** The default folder on Android 8 and 9. With the permission, the app also sees the files of an earlier installation. */
    @Suppress("DEPRECATION")
    protected open val publicFolder: BackupFolder
        get() = FileFolder(
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "${BackupFile.APP_NAME}/Backups")
        )

    /** Used on Android 8 and 9 without that permission. It goes when the app goes. */
    protected open val appFolder: BackupFolder
        get() = FileFolder(File(context.getExternalFilesDir(null) ?: context.filesDir, "Backups"))

    /** The backups from before the user gave access to Download. */
    fun filesInAppFolder() = SafeBackupFiles(appFolder, context.cacheDir, BackupArchive::check)

    fun files(prefs: Preferences) = SafeBackupFiles(folder(prefs), context.cacheDir, BackupArchive::check)

    fun hasWriteAccess(uri: Uri) =
        context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }

    /**
     * True when the default folder in Download is there but shows this installation none of its files, as after a
     * reinstall: Android lets an app see only the files that it made itself. Picking the folder gives access to all of them.
     * Before Android 11 the folder cannot be checked this way, so it says false.
     */
    fun hasHiddenBackups(prefs: Preferences): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || prefs[AppSettings.AUTO_BACKUP_FOLDER] != null) return false
        @Suppress("DEPRECATION")
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return File(downloads, "${BackupFile.APP_NAME}/Backups").isDirectory && DownloadFolder(context).list().isEmpty()
    }

    companion object {
        /** Where backups go when the user picks no folder. */
        const val DEFAULT_FOLDER = "Download/${BackupFile.APP_NAME}/Backups"

        /** The default folder, for the folder picker to open first. */
        val defaultFolderUri: Uri
            get() = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$DEFAULT_FOLDER")
    }
}

/** An ordinary folder, of the app itself or, on Android 8 and 9, in Download. */
class FileFolder(private val folder: File) : BackupFolder {

    override fun list() =
        folder.listFiles().orEmpty().filter { it.isFile }.map { BackupFolder.Item(it.path, it.name, it.lastModified()) }

    override fun store(name: String, content: File): BackupFolder.Item {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("The folder for backups cannot be created")
        val file = File(folder, name)
        try {
            content.copyTo(file, overwrite = true)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        return BackupFolder.Item(file.path, name, file.lastModified())
    }

    override fun read(item: BackupFolder.Item): InputStream = File(item.id).inputStream()

    override fun rename(item: BackupFolder.Item, name: String) {
        if (!File(item.id).renameTo(File(folder, name))) throw IOException("The backup cannot be renamed")
    }

    override fun delete(item: BackupFolder.Item) {
        val file = File(item.id)
        if (!file.delete() && file.exists()) throw IOException("The old backup cannot be deleted")
    }
}

/**
 * The app's folder in Download. It needs no permission and stays when the app is uninstalled. The app sees only files that
 * this installation made. After reinstalling, the user has to pick an older one.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class DownloadFolder(
    private val context: Context,
    folder: String = "${Environment.DIRECTORY_DOWNLOADS}/${BackupFile.APP_NAME}/Backups"
) : BackupFolder {

    private val path = "$folder/"
    private val resolver = context.contentResolver
    private val downloads = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    override fun list(): List<BackupFolder.Item> {
        val columns = arrayOf(MediaColumns._ID, MediaColumns.DISPLAY_NAME, MediaColumns.DATE_MODIFIED)
        val where = "${MediaColumns.RELATIVE_PATH} = ? AND ${MediaColumns.OWNER_PACKAGE_NAME} = ?"
        val cursor = resolver.query(downloads, columns, where, arrayOf(path, context.packageName), null)
            ?: throw IOException("The Download folder cannot be read")
        return cursor.use { c ->
            buildList {
                while (c.moveToNext()) add(BackupFolder.Item(
                    ContentUris.withAppendedId(downloads, c.getLong(0)).toString(),
                    withoutNumber(c.getString(1).orEmpty()), c.getLong(2) * 1_000
                ))
            }
        }
    }

    /** After reinstalling, the name can still be taken by a file that this app may not touch. Android then adds " (1)". */
    private fun withoutNumber(name: String) = name.replace(Regex(" \\(\\d+\\)(?=\\.[^.]+$)"), "")

    /** Nobody sees the file before it is complete. Android removes it by itself if the app ends before that. */
    override fun store(name: String, content: File): BackupFolder.Item {
        val uri = resolver.insert(downloads, ContentValues().apply {
            put(MediaColumns.DISPLAY_NAME, name)
            put(MediaColumns.MIME_TYPE, BackupFile.MIME_TYPE)
            put(MediaColumns.RELATIVE_PATH, path)
            put(MediaColumns.IS_PENDING, 1)
        }) ?: throw IOException("Android does not accept a new file in Download")
        try {
            context.openForWriting(uri).use { out -> content.inputStream().use { it.copyTo(out) } }
            update(uri, ContentValues().apply { put(MediaColumns.IS_PENDING, 0) })
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return BackupFolder.Item(uri.toString(), name, System.currentTimeMillis())
    }

    override fun read(item: BackupFolder.Item): InputStream =
        resolver.openInputStream(item.id.toUri()) ?: throw FileNotFoundException("The backup cannot be opened")

    override fun rename(item: BackupFolder.Item, name: String) =
        update(item.id.toUri(), ContentValues().apply { put(MediaColumns.DISPLAY_NAME, name) })

    override fun delete(item: BackupFolder.Item) {
        if (resolver.delete(item.id.toUri(), null, null) == 0 && list().any { it.id == item.id }) {
            throw IOException("The old backup cannot be deleted")
        }
    }

    private fun update(uri: Uri, values: ContentValues) {
        if (resolver.update(uri, values, null, null) == 0) throw IOException("The backup cannot be changed")
    }
}

/** A folder that the user picked, perhaps one that a cloud app keeps in sync. */
class DocumentFolder(private val resolver: ContentResolver, private val tree: Uri) : BackupFolder {

    private val folderId = DocumentsContract.getTreeDocumentId(tree)

    override fun list(): List<BackupFolder.Item> {
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId)
        val cursor = resolver.query(children, columns, null, null, null) ?: throw IOException("The folder cannot be read")
        return cursor.use { c ->
            buildList {
                while (c.moveToNext()) add(BackupFolder.Item(
                    DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)).toString(), c.getString(1).orEmpty(), c.getLong(2)
                ))
            }
        }
    }

    override fun store(name: String, content: File): BackupFolder.Item {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, folderId)
        val uri = DocumentsContract.createDocument(resolver, parent, BackupFile.MIME_TYPE, name)
            ?: throw IOException("The folder does not accept a new file")
        try {
            val output = resolver.openOutputStream(uri) ?: throw FileNotFoundException("The new file cannot be opened")
            output.use { out -> content.inputStream().use { it.copyTo(out) } }
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            throw e
        }
        return BackupFolder.Item(uri.toString(), name, System.currentTimeMillis())
    }

    override fun read(item: BackupFolder.Item): InputStream =
        resolver.openInputStream(item.id.toUri()) ?: throw FileNotFoundException("The backup cannot be opened")

    override fun rename(item: BackupFolder.Item, name: String) {
        DocumentsContract.renameDocument(resolver, item.id.toUri(), name)
    }

    override fun delete(item: BackupFolder.Item) {
        if (!DocumentsContract.deleteDocument(resolver, item.id.toUri())) throw IOException("The old backup cannot be deleted")
    }
}
