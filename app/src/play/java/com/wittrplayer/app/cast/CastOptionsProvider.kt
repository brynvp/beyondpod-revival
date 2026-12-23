// Copyright (C) 2026 Bryn van Peer and WittrPlayer contributors
// Licensed under the GPL-3.0-or-later, with an additional permission to combine it with Google Play services and the Google Cast SDK.
// See LICENSE.

package com.wittrplayer.app.cast

import android.content.Context
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions

/**
 * Provides Cast SDK options at initialisation time (declared in AndroidManifest.xml).
 *
 * Uses Google's Default Media Receiver, so no custom receiver app has to be registered in the Cast Developer Console.
 * The Cast SDK's own notification and media session are off: the session of PlaybackService controls the Cast device
 * too, and knows the queue, which the device does not.
 */
class CastOptionsProvider : OptionsProvider {

    override fun getCastOptions(context: Context): CastOptions = CastOptions.Builder()
        .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
        .setCastMediaOptions(
            CastMediaOptions.Builder()
                .setNotificationOptions(null)
                .setMediaSessionEnabled(false)
                .build()
        )
        // "Stop casting" ends playback on the device, because the phone continues from there
        .setStopReceiverApplicationWhenEndingSession(true)
        .build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}
