package com.wittrplayer.app.data.local.entity

/**
 * The columns of [EpisodeEntity] that a feed refresh may write to an episode that is already stored. Room
 * updates only these, so play state, position, flags and download state always keep their current value, even
 * when playback or a download changes them during the refresh.
 *
 * Never add a column that holds play, download or user state. The file size is one of those: a downloaded file has its
 * real size there, see [com.wittrplayer.app.data.local.dao.EpisodeDao.updateFileSizesFromRss].
 */
data class EpisodeRssUpdate(
    val id: Long,
    val guid: String,
    val title: String,
    val description: String,
    val descriptionLinks: String?,
    val pubDate: Long,
    val url: String,
    val mimeType: String,
    val duration: Long,
    val imageUrl: String?,
    val author: String,
    val chapterUrl: String?,
    val transcriptUrl: String?,
    val link: String?,
    val isArchived: Boolean
) {
    companion object {
        /** [incoming] is the episode as parsed from the RSS, [id] the stored row it matches. */
        fun from(id: Long, incoming: EpisodeEntity) = EpisodeRssUpdate(
            id            = id,
            guid          = incoming.guid,
            title         = incoming.title,
            description   = incoming.description,
            descriptionLinks = incoming.descriptionLinks,
            pubDate       = incoming.pubDate,
            url           = incoming.url,
            mimeType      = incoming.mimeType,
            duration      = incoming.duration,
            imageUrl      = incoming.imageUrl,
            author        = incoming.author,
            chapterUrl    = incoming.chapterUrl,
            transcriptUrl = incoming.transcriptUrl,
            link          = incoming.link,
            isArchived    = false   // it is in the RSS, so it is not (or no longer) archived
        )
    }
}

/** The fields that identify an episode (§5.1), without the show notes, so a whole feed can be loaded at once. */
data class EpisodeIdentity(
    val id: Long,
    val guid: String,
    val url: String,
    val title: String,
    val duration: Long,
    val pubDate: Long
)
