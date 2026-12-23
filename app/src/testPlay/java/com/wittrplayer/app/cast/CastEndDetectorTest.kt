// Copyright (C) 2026 Bryn van Peer and WittrPlayer contributors
// Licensed under the GPL-3.0-or-later, with an additional permission to combine it with Google Play services and the Google Cast SDK.
// See LICENSE.

package com.wittrplayer.app.cast

import com.google.android.gms.cast.MediaStatus
import com.wittrplayer.app.cast.CastDevice.End
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CastEndDetectorTest {

    private val detector = CastEndDetector()
    private fun playing() = detector.onStatus(MediaStatus.PLAYER_STATE_PLAYING, MediaStatus.IDLE_REASON_NONE)
    private fun idle(reason: Int) = detector.onStatus(MediaStatus.PLAYER_STATE_IDLE, reason)

    @Test
    fun anEpisodeFinishesOnce() {
        detector.onLoad()
        assertNull(playing())
        assertEquals(End.FINISHED, idle(MediaStatus.IDLE_REASON_FINISHED))
        assertNull(idle(MediaStatus.IDLE_REASON_FINISHED))
    }

    @Test
    fun theOldStatusDoesNotFinishTheNextEpisode() {
        detector.onLoad()
        playing()
        idle(MediaStatus.IDLE_REASON_FINISHED)
        detector.onLoad()
        assertNull(idle(MediaStatus.IDLE_REASON_FINISHED))
        assertNull(playing())
        assertEquals(End.FINISHED, idle(MediaStatus.IDLE_REASON_FINISHED))
    }

    @Test
    fun stoppingOrReplacingIsNotTheEnd() {
        detector.onLoad()
        playing()
        assertNull(idle(MediaStatus.IDLE_REASON_CANCELED))
        assertNull(idle(MediaStatus.IDLE_REASON_INTERRUPTED))
        detector.onStopped()
        assertNull(idle(MediaStatus.IDLE_REASON_FINISHED))
    }

    @Test
    fun anErrorCountsOnce_alsoBeforeTheEpisodeStarted() {
        detector.onLoad()
        assertEquals(End.FAILED, detector.onError())
        assertNull(detector.onError())
        detector.onLoad()
        playing()
        assertEquals(End.FAILED, idle(MediaStatus.IDLE_REASON_ERROR))
        assertNull(detector.onError())
    }
}
