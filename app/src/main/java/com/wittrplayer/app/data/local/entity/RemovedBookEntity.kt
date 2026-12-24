package com.wittrplayer.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A book that the user removed from the list, while other books of the same folder stayed. It does not come back when the app looks
 * for new books there. Both are as FolderReader.documentKey gives them.
 */
@Entity(tableName = "removed_books")
data class RemovedBookEntity(@PrimaryKey val folder: String, val root: String)
