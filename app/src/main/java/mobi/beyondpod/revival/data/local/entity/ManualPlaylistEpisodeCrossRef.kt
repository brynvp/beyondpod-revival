package mobi.beyondpod.revival.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

/** The order of My Episodes (§7.5). Only [EpisodeDao][mobi.beyondpod.revival.data.local.dao.EpisodeDao] writes it. */
@Entity(
    tableName = "manual_playlist_episodes",
    primaryKeys = ["playlistId", "episodeId"]
)
data class ManualPlaylistEpisodeCrossRef(
    val playlistId: Long,
    val episodeId: Long,
    val position: Int,
    // True when a finished download put the episode here, false when the user did. The first kind leaves My Episodes
    // together with its download, so the list does not keep growing.
    @ColumnInfo(defaultValue = "0")
    val isAutoAdded: Boolean = false
)
