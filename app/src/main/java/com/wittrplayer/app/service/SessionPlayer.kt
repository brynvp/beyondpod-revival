package com.wittrplayer.app.service

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * The player as the MediaSession sees it: headset, Bluetooth, the notification and the app's own controls.
 *
 * [player] only ever holds one episode, because the queue lives in the database (rule 1). On its own it would
 * therefore not offer "next" at all, and Media3 drops a button press for a command the player does not offer
 * before any session callback sees it. "Previous" would only go back to the start of the episode.
 * This wrapper always offers both and sends them to the queue.
 *
 * "Play" goes to [onPlay], which may have to ask before it uses mobile data, and "pause" to [onPause].
 * A new speed goes to [onSpeed], which also stores it.
 * Rewind and fast-forward of a headset, a car or a watch skip by [skipBackMs] and [skipForwardMs], the amounts set in the app,
 * not by the 5 and 15 seconds of the player.
 * What a car asks to play goes to [onLoad].
 * Everything else goes to [player].
 */
@OptIn(UnstableApi::class)
class SessionPlayer(
    private val player: Player,
    private val onNext: () -> Unit,
    private val onPrevious: () -> Unit,
    private val onPlay: () -> ListenableFuture<*>,
    private val onPause: () -> Unit,
    private val onSpeed: (Float) -> Unit,
    private val skipBackMs: () -> Long = { C.DEFAULT_SEEK_BACK_INCREMENT_MS },
    private val skipForwardMs: () -> Long = { C.DEFAULT_SEEK_FORWARD_INCREMENT_MS },
    private val onLoad: (List<MediaItem>) -> Boolean = { false }
) : ForwardingSimpleBasePlayer(player) {

    /** [onLoad] has just taken what a car asked for, and plays it. The "play" that Media3 sends after it has nothing left to do. */
    private var isLoadingForCar = false

    /**
     * Only a car can ask for this, see CarAccess. What it names is no address that a player could open: [onLoad] finds the episode
     * and starts it the way a tap in the app does. Nothing ever goes to [player] from here.
     */
    override fun handleSetMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        isLoadingForCar = onLoad(mediaItems)
        return Futures.immediateVoidFuture()
    }

    override fun getState(): State {
        val state = super.getState()
        return state.buildUpon()
            .setSeekBackIncrementMs(skipBackMs())
            .setSeekForwardIncrementMs(skipForwardMs())
            .setAvailableCommands(
                state.availableCommands.buildUpon()
                    .addAll(
                        Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
                    )
                    .build()
            )
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        val wasLoadingForCar = isLoadingForCar
        isLoadingForCar = false
        if (playWhenReady && wasLoadingForCar) return Futures.immediateVoidFuture()
        if (playWhenReady) return onPlay()
        onPause()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        onSpeed(playbackParameters.speed)
        return Futures.immediateVoidFuture()
    }

    /** Media3 prepares a stopped player before it plays. [onPlay] does that itself, once it may use the network. */
    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, @Player.Command seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> onNext()
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> onPrevious()
            // By the amounts of the app. Passed on as they are, the player would use its own 5 and 15 seconds.
            Player.COMMAND_SEEK_BACK -> player.seekTo((player.currentPosition - skipBackMs()).coerceAtLeast(0))
            Player.COMMAND_SEEK_FORWARD -> {
                val end = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: Long.MAX_VALUE
                player.seekTo((player.currentPosition + skipForwardMs()).coerceAtMost(end))
            }
            // Without an item there is nothing to seek in
            else -> if (mediaItemIndex != C.INDEX_UNSET) return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
        return Futures.immediateVoidFuture()
    }
}
