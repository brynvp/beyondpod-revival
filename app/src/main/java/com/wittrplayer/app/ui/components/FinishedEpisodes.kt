package com.wittrplayer.app.ui.components

import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.isFinished

/** Shown when "Play All", "Shuffle" or a playlist's "Play" finds nothing left to play. */
const val ALL_FINISHED_MESSAGE = "All of these episodes are finished. Tap one to play it again."

/** What "Play All", "Shuffle" and a playlist's "Play" put in the queue, in the same order. */
fun List<EpisodeEntity>.unfinishedIds(): List<Long> = filterNot { it.isFinished }.map { it.id }

@JvmName("unfinishedSummaryIds")
fun List<EpisodeSummary>.unfinishedIds(): List<Long> = filterNot { it.isFinished }.map { it.id }
