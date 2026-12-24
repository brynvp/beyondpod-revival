package com.wittrplayer.app.data.repository

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject

/** A file or folder in the folder of a folder feed. */
data class FolderFile(val uri: String, val name: String, val mimeType: String, val size: Long, val modifiedAt: Long) {
    val isFolder: Boolean get() = mimeType == Document.MIME_TYPE_DIR
    val isAudio: Boolean
        get() = (mimeType.startsWith("audio/") || mimeType == "application/ogg" ||
            mimeType == "video/mp4") &&     // some M4A files are reported as this
            !name.startsWith("._")          // what macOS adds next to each file on a memory card
}

/** A folder cannot be read now. [message] is for the user. */
class FolderUnavailableException(override val message: String, cause: Throwable? = null) : IOException(message, cause) {
    companion object {
        const val NO_ACCESS = "The app no longer has access to this folder. Add the folder again to give access. " +
            "Your positions and what you played are kept."
        const val MISSING = "This folder cannot be found. It may have been moved or deleted, or it is on a memory card that is not in the phone. " +
            "Your positions and what you played are kept."
        const val INCOMPLETE = "This folder is not completely available at the moment. Try again later."
    }
}

/** Lists the folder of a folder feed. */
open class FolderReader @Inject constructor(@ApplicationContext private val context: Context) {

    /**
     * Everything directly in the folder, subfolders too.
     *
     * Throws [FolderUnavailableException] when the folder cannot be read now, or not completely: the permission is gone, the folder
     * was moved, or the memory card is out. `DocumentFile.listFiles` returns an empty list then, which would look as if
     * every file was removed.
     *
     * @param folderUri the folder that the user picked, or one below it
     */
    open fun list(folderUri: String): List<FolderFile> {
        val folder = Uri.parse(folderUri)
        val cursor = try {
            val id = if (DocumentsContract.isDocumentUri(context, folder)) DocumentsContract.getDocumentId(folder) else DocumentsContract.getTreeDocumentId(folder)
            context.contentResolver.query(
                DocumentsContract.buildChildDocumentsUriUsingTree(folder, id),
                arrayOf(
                    Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
                    Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED
                ), null, null, null
            )
        } catch (e: SecurityException) {
            throw FolderUnavailableException(if (hasAccess(folderUri)) FolderUnavailableException.MISSING else FolderUnavailableException.NO_ACCESS, e)
        } catch (e: IllegalArgumentException) {   // from Android 11 on, for a folder that is gone
            throw FolderUnavailableException(FolderUnavailableException.MISSING, e)
        } catch (e: RuntimeException) {   // the app that has the folder, a cloud app for example, failed in a way of its own
            throw FolderUnavailableException(FolderUnavailableException.INCOMPLETE, e)
        } ?: throw FolderUnavailableException(if (hasAccess(folderUri)) FolderUnavailableException.MISSING else FolderUnavailableException.NO_ACCESS)
        return cursor.use { c ->
            val extras = c.extras
            if (extras.getBoolean(DocumentsContract.EXTRA_LOADING) || extras.getString(DocumentsContract.EXTRA_ERROR) != null) {
                throw FolderUnavailableException(FolderUnavailableException.INCOMPLETE)
            }
            buildList {
                while (c.moveToNext()) {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(folder, c.getString(0)).toString()
                    add(FolderFile(uri, c.getString(1) ?: uri, c.getString(2).orEmpty(), c.getLong(3), c.getLong(4)))
                }
            }
        }
    }

    /** The user gave access to the folder, or to one above it that they picked, and it was kept. */
    fun hasAccess(folderUri: String): Boolean = treeOf(folderUri).let { tree ->
        context.contentResolver.persistedUriPermissions.any { it.isReadPermission && it.uri.toString() == tree }
    }

    /**
     * The audio files in the folder and in every subfolder that [opens] allows. Hidden folders are left out.
     *
     * @param seen gets the [documentKey] of every folder that was found, also those without audio
     * @param onFolder called after each folder with the numbers of folders and audio files so far. Throw there to stop.
     */
    fun listAll(
        root: FolderNode, opens: (FolderNode) -> Boolean = { true }, seen: MutableSet<String> = mutableSetOf(),
        onFolder: (folders: Int, files: Int) -> Unit = { _, _ -> }
    ): List<FoundFile> {
        val found = mutableListOf<FoundFile>()
        val waiting = ArrayDeque(listOf(root))
        seen += documentKey(root.uri)
        while (waiting.isNotEmpty()) {
            val folder = waiting.removeFirst()
            for (item in list(folder.uri)) {
                if (item.isFolder) {
                    val below = FolderNode(item.uri, item.name, folder)
                    if (!item.name.startsWith(".") && opens(below) && seen.add(documentKey(item.uri))) waiting += below
                } else if (item.isAudio) {
                    found += FoundFile(item, folder)
                }
            }
            onFolder(seen.size - waiting.size, found.size)
        }
        return found
    }

    companion object {
        /** The part of an address that Android gives access to: the folder that the user picked. */
        fun treeOf(folderUri: String): String = folderUri.substringBefore("/document/")

        /**
         * The same for every address of one file or folder. The address also names the folder that the user picked to get there, so a file has
         * another one when it is reached through the folder above.
         */
        fun documentKey(uri: String): String {
            if (!uri.startsWith("content://")) return uri
            val id = when {
                "/document/" in uri -> uri.substringAfterLast("/document/")
                "/tree/" in uri     -> uri.substringAfter("/tree/")
                else                -> return uri
            }
            return uri.removePrefix("content://").substringBefore('/') + "/" + id
        }
    }
}

/** What a scan of a folder feed changed. */
data class FolderScan(val added: Int = 0, val removed: Int = 0, val updated: Int = 0, val books: Int = 0) {

    /** For example "2 new files, 1 removed". */
    fun describe(): String = listOfNotNull(
        "$books new ${if (books == 1) "book" else "books"}".takeIf { books > 0 },
        "$added new ${if (added == 1) "file" else "files"}".takeIf { added > 0 },
        "$removed removed".takeIf { removed > 0 },
        "$updated updated".takeIf { updated > 0 }
    ).joinToString().ifEmpty { "Nothing has changed in this folder" }
}
