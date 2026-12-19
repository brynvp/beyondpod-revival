package mobi.beyondpod.revival.data.local.entity

/** The episode columns that [QueueSnapshotItemEntity] keeps a copy of. */
data class EpisodeQueueFields(
    val id: Long,
    val feedId: Long,
    val title: String,
    val url: String,
    val localFilePath: String?
)
