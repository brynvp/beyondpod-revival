package com.wittrplayer.app.service

import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.util.UUID

/**
 * Decides who may control playback through the MediaSession. [PlaybackService] has to be exported, or Bluetooth, the
 * lock screen and Wear could not reach it, but then every app on the phone can.
 *
 * Media3 calls a controller trusted when it belongs to this app or to the system, holds Android's permission to control
 * media (only system apps can have it), or has notification access, which the user grants, as for a watch app.
 */
@OptIn(UnstableApi::class)
object PlaybackAccess : MediaSession.Callback {

    /**
     * What to play is up to this app: it keeps the queue, and asks before it uses mobile data. So everyone gets the
     * buttons, but nobody can load something else. The app has no custom session commands, and other apps get none.
     */
    private val PLAYER_COMMANDS: Player.Commands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
        .removeAll(Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS)
        // The app plays one episode at a time and has no button for these. Repeat would play it for ever.
        .removeAll(Player.COMMAND_SET_REPEAT_MODE, Player.COMMAND_SET_SHUFFLE_MODE)
        .build()

    override fun onConnectAsync(
        session: MediaSession, controller: MediaSession.ControllerInfo
    ): ListenableFuture<MediaSession.ConnectionResult> = Futures.immediateFuture(
        if (!controller.isTrusted) MediaSession.ConnectionResult.reject()
        else MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
            .setAvailablePlayerCommands(PLAYER_COMMANDS)
            .build()
    )
}

/**
 * Marks a start command for [PlaybackService] as sent by this app. Android does not tell a service who started it, so
 * any app could otherwise delete the queue or allow mobile data by sending the same intent. The key is random, and
 * stays the same because widgets keep their buttons for as long as they exist. Other apps can press those buttons if
 * they get hold of them, but cannot read the key in them.
 */
object PlaybackCommandKey {
    private const val EXTRA_KEY = "command_key"
    @Volatile private var key: String? = null

    fun sign(context: Context, intent: Intent): Intent = intent.putExtra(EXTRA_KEY, get(context))

    fun isSigned(context: Context, intent: Intent): Boolean = isReadable(intent) && intent.getStringExtra(EXTRA_KEY) == get(context)

    /**
     * False for an intent of another app whose extras hold something that this app cannot read. Up to Android 12 the first
     * look at any extra then throws, which would end the service.
     */
    fun isReadable(intent: Intent): Boolean = try {
        intent.hasExtra(EXTRA_KEY)
        true
    } catch (_: RuntimeException) {
        false
    }

    /** Reads or creates the key. The app does this in the background at launch, so that a tap does not wait for it. */
    @Synchronized
    fun get(context: Context): String = key ?: run {
        val prefs = context.getSharedPreferences("playback_commands", Context.MODE_PRIVATE)
        (prefs.getString(EXTRA_KEY, null) ?: UUID.randomUUID().toString().also { prefs.edit().putString(EXTRA_KEY, it).apply() })
            .also { key = it }
    }
}
