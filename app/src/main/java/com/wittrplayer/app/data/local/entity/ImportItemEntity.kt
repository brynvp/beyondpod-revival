package com.wittrplayer.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** What became of a podcast in the imported file. How its feed is doing now comes from [FeedEntity]. */
enum class ImportOutcome {
    NEW,
    /** It was in the list before the import. */
    KNOWN,
    /** The same, but it had no category, and now it is in the one that the file has for it. */
    PLACED,
    /** The same podcast as another one: twice in the file, or moved to the address of another one. */
    MERGED,
    /** The file has no web address for it, so there is nothing to subscribe to. */
    NO_ADDRESS
}

/**
 * One podcast in the file of the last import, so that the result can be shown after the app was closed, and again later. A new
 * import replaces all rows. Not in a backup: the IDs mean nothing on another phone.
 *
 * @param title the name in the file
 * @param feedId the podcast it is now, or 0 without one. That podcast can be gone, when the user removed it.
 * @param hasMoved the publisher gave it a new address, which was saved
 */
@Entity(tableName = "import_items", indices = [Index("feedId")])
data class ImportItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val feedId: Long,
    val outcome: ImportOutcome,
    val hasMoved: Boolean = false
)
