package com.wittrplayer.app.data.repository

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject

/** A file in the folder of a folder feed. */
data class FolderFile(val uri: String, val name: String, val mimeType: String, val size: Long, val modifiedAt: Long) {
    val isAudio: Boolean
        get() = mimeType.startsWith("audio/") || mimeType == "application/ogg" ||
            mimeType == "video/mp4"   // some M4A files are reported as this
}

/** Lists the folder of a folder feed. */
open class FolderReader @Inject constructor(@ApplicationContext private val context: Context) {

    /**
     * All files in the folder, without those in subfolders.
     *
     * Throws when the folder cannot be read now, or not completely: the permission is gone, the folder was moved, or the
     * memory card is out. `DocumentFile.listFiles` returns an empty list then, which would look as if every file was
     * removed.
     */
    open fun list(folderUri: String): List<FolderFile> {
        val tree = Uri.parse(folderUri)
        val folderId = DocumentsContract.getTreeDocumentId(tree)
        val cursor = context.contentResolver.query(
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId),
            arrayOf(
                Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
                Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED
            ), null, null, null
        ) ?: throw IOException("The folder cannot be read")
        return cursor.use { c ->
            val extras = c.extras
            if (extras.getBoolean(DocumentsContract.EXTRA_LOADING) || extras.getString(DocumentsContract.EXTRA_ERROR) != null) {
                throw IOException("The folder is not completely available")
            }
            buildList {
                while (c.moveToNext()) {
                    val mimeType = c.getString(2).orEmpty()
                    if (mimeType == Document.MIME_TYPE_DIR) continue
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)).toString()
                    add(FolderFile(uri, c.getString(1) ?: uri, mimeType, c.getLong(3), c.getLong(4)))
                }
            }
        }
    }
}

/** What a scan of a folder feed changed. */
data class FolderScan(val added: Int = 0, val removed: Int = 0, val updated: Int = 0) {

    /** For example "2 new files, 1 removed". */
    fun describe(): String = listOfNotNull(
        "$added new ${if (added == 1) "file" else "files"}".takeIf { added > 0 },
        "$removed removed".takeIf { removed > 0 },
        "$updated updated".takeIf { updated > 0 }
    ).joinToString().ifEmpty { "Nothing has changed in this folder" }
}
