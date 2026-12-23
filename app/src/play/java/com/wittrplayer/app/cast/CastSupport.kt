// Copyright (C) 2026 Bryn van Peer and WittrPlayer contributors
// Licensed under the GPL-3.0-or-later, with an additional permission to combine it with Google Play services and the Google Cast SDK.
// See LICENSE.

package com.wittrplayer.app.cast

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.cast.Cast
import androidx.media3.cast.RemoteCastPlayer
import androidx.media3.cast.SessionAvailabilityListener
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.android.gms.cast.MediaError
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.wittrplayer.app.service.AppLog
import com.wittrplayer.app.service.logErrors
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

object CastSupport {
    const val IS_AVAILABLE = true

    /** Throws without Google Play services. */
    fun create(context: Context): CastDevice? = GoogleCastDevice(context)
}

@OptIn(UnstableApi::class)
private class GoogleCastDevice(private val context: Context) : CastDevice {

    private val castPlayer = RemoteCastPlayer.Builder(context).build()
    private val end = CastEndDetector()
    private var client: RemoteMediaClient? = null
    private var listener: CastDevice.Listener? = null

    override val player: Player get() = castPlayer
    override val speeds = RemoteCastPlayer.MIN_SPEED_SUPPORTED..RemoteCastPlayer.MAX_SPEED_SUPPORTED

    override fun start(listener: CastDevice.Listener) {
        this.listener = listener
        castPlayer.setSessionAvailabilityListener(sessionListener)
        if (castPlayer.isCastSessionAvailable) sessionListener.onCastSessionAvailable()
    }

    private val sessionListener = object : SessionAvailabilityListener {
        override fun onCastSessionAvailable() {
            logErrors(TAG, "Listening to the Cast device") {
                stopListening()
                client = Cast.getSingletonInstance(context).currentCastSession?.remoteMediaClient?.also { it.registerCallback(events) }
            }
            listener?.onConnected()
        }

        override fun onCastSessionUnavailable() {
            listener?.onDisconnected()
            stopListening()
        }
    }

    /** The device reports the end of an episode and errors only here, see [CastEndDetector]. */
    private val events = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() = logErrors(TAG, "Cast status") {
            val status = client?.mediaStatus ?: return@logErrors
            end.onStatus(status.playerState, status.idleReason)?.let { listener?.onEnded(it) }
        }

        override fun onMediaError(error: MediaError) = logErrors(TAG, "Cast error") {
            AppLog.w(TAG, "Cast error ${error.type} ${error.reason} ${error.detailedErrorCode}")
            end.onError()?.let { listener?.onEnded(it) }
        }
    }

    private fun stopListening() {
        client?.unregisterCallback(events)
        client = null
    }

    override fun onLoad() = end.onLoad()

    override fun onStopped() = end.onStopped()

    override suspend fun loadedEpisodeId(): Long? {
        val client = client ?: return null
        withTimeoutOrNull(3_000L) {
            suspendCancellableCoroutine { done ->
                client.requestStatus().setResultCallback { if (done.isActive) done.resume(Unit) }
            }
        }
        if (client.mediaStatus == null || client.playerState == MediaStatus.PLAYER_STATE_IDLE) return null
        return client.mediaInfo?.contentId?.toLongOrNull()
    }

    override fun release() {
        stopListening()
        castPlayer.setSessionAvailabilityListener(null)
        listener = null
        castPlayer.release()
    }

    private companion object {
        const val TAG = "WP.Cast"
    }
}
