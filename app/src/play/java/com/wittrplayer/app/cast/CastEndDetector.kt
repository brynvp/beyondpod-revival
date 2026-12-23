// Copyright (C) 2026 Bryn van Peer and WittrPlayer contributors
// Licensed under the GPL-3.0-or-later, with an additional permission to combine it with Google Play services and the Google Cast SDK.
// See LICENSE.

package com.wittrplayer.app.cast

import com.google.android.gms.cast.MediaStatus
import com.wittrplayer.app.cast.CastDevice.End

/**
 * Finds out when an episode on a Cast device has ended. The Cast player of Media3 never reports "ended", only that
 * nothing is playing. The device repeats its last status, so each episode that was loaded counts once.
 */
class CastEndDetector {
    private var isLoaded = false
    private var hasStarted = false

    /** Call when an episode is sent to the device, or when the device turns out to be playing one already. */
    fun onLoad() {
        isLoaded = true
        hasStarted = false
    }

    /** Call when the app stops or replaces the episode. */
    fun onStopped() {
        isLoaded = false
    }

    /** @return how the episode ended, the first time that the status says so */
    fun onStatus(playerState: Int, idleReason: Int): End? {
        if (!isLoaded) return null
        if (playerState != MediaStatus.PLAYER_STATE_IDLE && playerState != MediaStatus.PLAYER_STATE_UNKNOWN) {
            hasStarted = true
            return null
        }
        // Before the new episode starts, the status is still that of the one before it
        if (!hasStarted) return null
        return when (idleReason) {
            MediaStatus.IDLE_REASON_FINISHED -> End.FINISHED
            MediaStatus.IDLE_REASON_ERROR    -> End.FAILED
            else -> null
        }?.also { isLoaded = false }
    }

    /** The device reports an error by itself. @return the failure, unless nothing is loaded or it was reported before */
    fun onError(): End? = if (isLoaded) End.FAILED.also { isLoaded = false } else null
}
