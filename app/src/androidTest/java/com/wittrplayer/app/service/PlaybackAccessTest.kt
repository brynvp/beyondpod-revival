package com.wittrplayer.app.service

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ControllerInfo
import androidx.media3.session.SessionCommand
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackAccessTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun connect(packageName: String, isTrusted: Boolean): MediaSession.ConnectionResult {
        lateinit var result: MediaSession.ConnectionResult
        instrumentation.runOnMainSync {
            val player = ExoPlayer.Builder(context).build()
            val session = MediaSession.Builder(context, player).setId("test").build()
            val controller = ControllerInfo.createTestOnlyControllerInfo(
                packageName, 1, 12345, 1, 1, isTrusted, Bundle.EMPTY, true
            )
            result = PlaybackAccess.onConnectAsync(session, controller).get()
            session.release()
            player.release()
        }
        return result
    }

    @Test
    fun otherAppsCannotConnect() {
        assertFalse(connect("com.example.other", isTrusted = false).isAccepted)
        assertFalse("a name proves nothing", connect("com.android.systemui", isTrusted = false).isAccepted)
    }

    @Test
    fun theSystemGetsTheButtonsButCannotLoadSomethingElse() {
        val result = connect("com.android.bluetooth", isTrusted = true)
        assertTrue(result.isAccepted)
        val commands = result.availablePlayerCommands
        for (command in listOf(
            Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA, Player.COMMAND_STOP
        )) assertTrue("command $command", commands.contains(command))
        assertFalse(commands.containsAny(Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS))
        // The app has no button for these, so nobody could switch them off again
        assertFalse(commands.containsAny(Player.COMMAND_SET_REPEAT_MODE, Player.COMMAND_SET_SHUFFLE_MODE))
        assertFalse(result.availableSessionCommands.contains(SessionCommand("anything", Bundle.EMPTY)))
    }

    @Test
    fun onlyIntentsOfThisAppAreSigned() {
        val own = PlaybackService.playQueueItemIntent(context, 1, 0)
        assertTrue(PlaybackCommandKey.isSigned(context, own))
        val forged = Intent(context, PlaybackService::class.java).setAction(own.action)
        assertFalse(PlaybackCommandKey.isSigned(context, forged))
        assertFalse(PlaybackCommandKey.isSigned(context, forged.putExtra("command_key", "guess")))
    }

    /** CLAUDE.md gives the reason for each of these. */
    @Test
    fun theAppAsksForNoOtherPermissions() {
        val requested = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions!!
            .filter { it.startsWith("android.permission.") }.map { it.removePrefix("android.permission.") }.toSet()
        assertEquals(
            // Android adds permission to read to the one to write
            (if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) setOf("WRITE_EXTERNAL_STORAGE", "READ_EXTERNAL_STORAGE") else emptySet()) + setOf(
                "INTERNET", "ACCESS_NETWORK_STATE", "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_MEDIA_PLAYBACK",
                "WAKE_LOCK", "RECEIVE_BOOT_COMPLETED", "POST_NOTIFICATIONS", "RUN_USER_INITIATED_JOBS"
            ),
            // The test library adds the first, in debug builds only. Android 17 adds the second to every app with INTERNET.
            requested - "REORDER_TASKS" - "ACCESS_LOCAL_NETWORK"
        )
    }
}
