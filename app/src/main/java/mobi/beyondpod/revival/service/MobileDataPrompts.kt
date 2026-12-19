package mobi.beyondpod.revival.service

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
 */
data class BlockedStream(
    val episodeId: Long,
    val title: String,
    val queueIndex: Int?,
    val newQueue: NewQueue? = null,
    val resume: Boolean = false
)

/**
 * What the Wi-Fi-only settings held back, so the app can say so instead of failing silently. Written by
 * [PlaybackService] and the download repository, shown by AppShell on whatever screen is open.
 */
object MobileDataPrompts {
    /** Waits for the user to allow mobile data or cancel. */
    val blockedStream = MutableStateFlow<BlockedStream?>(null)

    /** True when a refresh the user started found episodes that will only download on Wi-Fi. */
    val downloadsWaiting = MutableStateFlow(false)
}
