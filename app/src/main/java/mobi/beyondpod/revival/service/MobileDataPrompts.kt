package mobi.beyondpod.revival.service

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * An episode that was not streamed because "Stream on Wi-Fi only" is on.
 *
 * @param queueIndex its position when it came up in the active queue, or null when the user picked it directly
 * @param newQueue   the episodes that become the queue once it can play, for "Play All" and "Shuffle"
 * @param resume     it was paused and only has to continue, so the queue stays as it is
 */
data class BlockedStream(
    val episodeId: Long,
    val title: String,
    val queueIndex: Int?,
    val newQueue: List<Long>? = null,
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
