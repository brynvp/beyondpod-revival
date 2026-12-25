package com.wittrplayer.app.service

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The list an episode was played from, which becomes the queue.
 *
 * @param episodeIds the rows in the order they were on screen
 * @param playlistId the playlist they came from, My Episodes included, or null for any other list
 */
data class NewQueue(val episodeIds: List<Long>, val playlistId: Long? = null)

/**
 * An episode that was not streamed because "Stream on Wi-Fi only" is on.
 *
 * @param queueIndex its position when it came up in the active queue, or null when the user picked it from a list
 * @param newQueue   the list that becomes the queue once it can play
 * @param resume     it was paused and only has to continue, so the queue stays as it is
 * @param startAtMs  the time in it that the user tapped in the notes, where it has to start once it can play
 */
data class BlockedStream(
    val episodeId: Long,
    val title: String,
    val queueIndex: Int?,
    val newQueue: NewQueue? = null,
    val resume: Boolean = false,
    val startAtMs: Long? = null
)

/**
 * What the Wi-Fi-only settings held back, so the app can say so instead of failing silently. Written by
 * [PlaybackService] and the download repository, shown by AppShell on whatever screen is open.
 */
object MobileDataPrompts {
    /** Waits for the user to allow mobile data or cancel. */
    val blockedStream = MutableStateFlow<BlockedStream?>(null)

    private val streamAnyway = mutableSetOf<Long>()

    /** The user chose "Stream anyway" for [episodeId], which holds until playback stops or the process ends. */
    @Synchronized fun allowStream(episodeId: Long) { streamAnyway += episodeId }

    @Synchronized fun isStreamAllowed(episodeId: Long): Boolean = episodeId in streamAnyway

    /** Playback stopped, so the next stream asks again. A pause does not count. */
    @Synchronized fun forgetAllowedStreams() = streamAnyway.clear()

    /** True when a refresh the user started found episodes that will only download on Wi-Fi. */
    val downloadsWaiting = MutableStateFlow(false)
}
