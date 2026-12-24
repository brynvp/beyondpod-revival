package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.EpisodeSortOrder
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.FeedEntity

/** "Sort by" on the screen of a podcast or folder. It decides about that list only, and for a folder also what plays next. */
object FeedSort {

    private val FOR_ALL = listOf(EpisodeSortOrder.PUB_DATE_DESC, EpisodeSortOrder.PUB_DATE_ASC, EpisodeSortOrder.TITLE_ASC)

    fun options(isFolder: Boolean): List<EpisodeSortOrder> =
        if (isFolder) listOf(EpisodeSortOrder.FILE_NAME_ASC) + FOR_ALL else FOR_ALL

    fun label(order: EpisodeSortOrder): String = when (order) {
        EpisodeSortOrder.PUB_DATE_ASC  -> "Oldest first"
        EpisodeSortOrder.TITLE_ASC     -> "Title A to Z"
        EpisodeSortOrder.FILE_NAME_ASC -> "File name"
        else                           -> "Newest first"
    }

    /** What the user chose for [feed], or else the default. */
    fun of(feed: FeedEntity?): EpisodeSortOrder {
        val isFolder = feed?.isVirtualFeed == true
        return feed?.episodeSortOrder?.takeIf { it in options(isFolder) }
            ?: if (isFolder) EpisodeSortOrder.FILE_NAME_ASC else EpisodeSortOrder.PUB_DATE_DESC
    }

    /** @param newestFirst the episodes as the database gives them. Where two are equal, they keep that order. */
    fun sort(newestFirst: List<EpisodeSummary>, order: EpisodeSortOrder): List<EpisodeSummary> = when (order) {
        EpisodeSortOrder.PUB_DATE_ASC  -> newestFirst.asReversed().sortedBy { it.pubDate }
        EpisodeSortOrder.TITLE_ASC     -> newestFirst.sortedByKey { NaturalKey(it.title) }
        EpisodeSortOrder.FILE_NAME_ASC -> newestFirst.sortedByKey { FilePathKey(it.filePath ?: it.title) }
        else                           -> newestFirst
    }

    private inline fun <K : Comparable<K>> List<EpisodeSummary>.sortedByKey(key: (EpisodeSummary) -> K): List<EpisodeSummary> =
        map { key(it) to it }.sortedBy { it.first }.map { it.second }
}
