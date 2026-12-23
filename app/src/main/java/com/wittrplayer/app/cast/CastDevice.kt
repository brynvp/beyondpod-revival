package com.wittrplayer.app.cast

import androidx.media3.common.Player

/**
 * The connection to a Cast device, as PlaybackService sees it. The "play" build makes one with the Google Cast SDK, in
 * CastSupport. The "foss" build has none, so nothing in this source set may use the SDK.
 */
interface CastDevice {
    enum class End { FINISHED, FAILED }

    interface Listener {
        fun onConnected()
        fun onDisconnected()
        /** An episode ended on the device. The player does not report this. */
        fun onEnded(end: End)
    }

    /** Controls the device while one is connected. */
    val player: Player

    /** The playback speeds that a device accepts. */
    val speeds: ClosedFloatingPointRange<Float>

    /** Reports from now on, also at once when a device is connected already. */
    fun start(listener: Listener)

    /** Call when an episode is sent to the device, or when it turns out to be playing one already. */
    fun onLoad()

    /** Call when the app stops or replaces the episode. */
    fun onStopped()

    /** The episode that the device has loaded, or null. Asks the device, because the status may not be here yet. */
    suspend fun loadedEpisodeId(): Long?

    fun release()
}
