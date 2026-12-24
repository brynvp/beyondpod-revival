package com.wittrplayer.app.data.local

import android.net.Uri
import androidx.sqlite.db.SupportSQLiteDatabase

/** Folder feeds from before database version 20 have no file names, only the address of each file. */
object FolderFileNames {

    /** Takes the names from the addresses, so the order is right at once. The next scan of the folder corrects what is missing here. */
    fun fillIn(db: SupportSQLiteDatabase) {
        val names = db.query("SELECT id, guid FROM episodes WHERE filePath IS NULL AND feedId IN (SELECT id FROM feeds WHERE isVirtualFeed = 1)").use { c ->
            buildList { while (c.moveToNext()) nameIn(c.getString(1))?.let { add(it to c.getLong(0)) } }
        }
        names.forEach { (name, id) -> db.execSQL("UPDATE episodes SET filePath = ? WHERE id = ?", arrayOf<Any>(name, id)) }
    }

    /** Null for an address that has a number instead of a name, as those from Android's list of downloads. */
    private fun nameIn(address: String): String? =
        Uri.decode(address.substringAfterLast('/')).substringAfterLast('/').substringAfterLast(':').takeIf { '.' in it }
}
