package com.wittrplayer.app.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * An address that a podcast no longer has: the publisher has moved it for good, or the user replaced an address that did not work. A
 * podcast list with the old address then means the podcast that is in the list already.
 *
 * @param urlKey as in [FeedEntity.urlKey]
 */
@Entity(
    tableName = "former_addresses",
    foreignKeys = [ForeignKey(entity = FeedEntity::class, parentColumns = ["id"], childColumns = ["feedId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("feedId")]
)
data class FormerAddressEntity(@PrimaryKey val urlKey: String, val feedId: Long)
