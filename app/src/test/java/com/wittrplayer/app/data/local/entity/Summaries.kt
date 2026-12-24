package com.wittrplayer.app.data.local.entity

/** What the query for summaries returns for this episode. */
fun EpisodeEntity.toSummary() = EpisodeSummary(
    id, feedId, title, pubDate, mimeType, duration, playState, playedFraction, playCount, lastPlayed, isStarred, isProtected, isArchived,
    downloadState, downloadError, playbackError, localFilePath, filePath, downloadedAt, replayPending, isInMyEpisodes
)

fun List<EpisodeEntity>.toSummaries() = map { it.toSummary() }
