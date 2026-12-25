package com.wittrplayer.app.service

import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaButtonReceiver

/**
 * A play button of a headset, a car or a watch while the player is not running. Android sends it here, because the app played
 * last. Media3 lets only a press of "play" through, never "next" or "pause", and Android never sends anything here when a
 * device merely connects. A device that sends "play" by itself when it connects looks the same as a press, though: the setting
 * "Start with a headset button" is there for that.
 *
 * The press goes to the service as a command of the app itself ([PlaybackService.ACTION_PLAY_FROM_BUTTON]), which continues
 * the last episode if the setting is on. The service shows its notification at once, as Android demands of a service that is
 * started this way, and takes it away again when nothing plays.
 */
@OptIn(UnstableApi::class)
class MediaButtonStart : MediaButtonReceiver() {

    override fun shouldStartForegroundService(context: Context, intent: Intent): Boolean {
        // The same component, with the command of the app in place of the key
        intent.replaceExtras(null as android.os.Bundle?)
        intent.setAction(PlaybackService.ACTION_PLAY_FROM_BUTTON)
        intent.putExtra(PlaybackService.EXTRA_IN_FOREGROUND, true)
        PlaybackCommandKey.sign(context, intent)
        return true
    }
}
