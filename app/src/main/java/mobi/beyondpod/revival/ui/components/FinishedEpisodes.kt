package mobi.beyondpod.revival.ui.components

import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.PlayState

/** Shown when "Play All", "Shuffle" or a playlist's "Play" finds nothing left to play. */
const val ALL_FINISHED_MESSAGE = "All of these episodes are finished. Tap one to play it again."

/** What "Play All", "Shuffle" and a playlist's "Play" put in the queue, in the same order. */
fun List<EpisodeEntity>.unfinishedIds(): List<Long> = filter { it.playState != PlayState.PLAYED }.map { it.id }
