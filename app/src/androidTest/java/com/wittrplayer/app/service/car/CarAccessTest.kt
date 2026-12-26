package com.wittrplayer.app.service.car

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

/** Who may look through the library and say what to play: a car that Android trusts, and nothing else. */
class CarAccessTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun connect(packageName: String, isTrusted: Boolean): MediaSession.ConnectionResult {
        lateinit var result: MediaSession.ConnectionResult
        instrumentation.runOnMainSync {
            val player = ExoPlayer.Builder(context).build()
            val session = MediaSession.Builder(context, player).setId("car-test").build()
            val controller = ControllerInfo.createTestOnlyControllerInfo(packageName, 1, 12345, 1, 1, isTrusted, Bundle.EMPTY, true)
            result = CarAccess.connect(session, controller, CarAccess.buttons(10, 30)).get()
            session.release()
            player.release()
        }
        return result
    }

    private val library = SessionCommand(SessionCommand.COMMAND_CODE_LIBRARY_GET_CHILDREN)

    @Test
    fun androidAuto_getsTheLibrary_mayAskForAnEpisode_andHasTheTwoSkipButtons() {
        for (car in CarAccess.CAR_PACKAGES) {
            val result = connect(car, isTrusted = true)
            assertTrue(car, result.isAccepted)
            assertTrue(car, result.availableSessionCommands.contains(library))
            assertTrue(car, result.availableSessionCommands.contains(SessionCommand(SessionCommand.COMMAND_CODE_LIBRARY_SEARCH)))
            assertTrue(car, result.availablePlayerCommands.containsAny(Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS))
            assertTrue(car, result.availableSessionCommands.contains(CarAccess.SKIP_BACK) && result.availableSessionCommands.contains(CarAccess.SKIP_FORWARD))
            assertEquals(listOf("Skip back 10 seconds", "Skip forward 30 seconds"), result.mediaButtonPreferences?.map { it.displayName.toString() })
            // As for everyone: repeat would play one episode for ever
            assertFalse(result.availablePlayerCommands.containsAny(Player.COMMAND_SET_REPEAT_MODE, Player.COMMAND_SET_SHUFFLE_MODE))
        }
    }

    @Test
    fun aNameProvesNothing_anAppThatAndroidDoesNotTrustIsRefused() {
        for (car in CarAccess.CAR_PACKAGES) assertFalse(car, connect(car, isTrusted = false).isAccepted)
        assertFalse(connect("com.example.other", isTrusted = false).isAccepted)
    }

    @Test
    fun whatIsNoCar_keepsTheButtons_butGetsNoLibrary_andCannotLoadSomethingElse() {
        val result = connect("com.android.bluetooth", isTrusted = true)
        assertTrue(result.isAccepted)
        assertTrue(result.availablePlayerCommands.contains(Player.COMMAND_PLAY_PAUSE))
        assertFalse(result.availablePlayerCommands.containsAny(Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS))
        assertFalse(result.availableSessionCommands.contains(library))
        assertFalse(result.availableSessionCommands.contains(SessionCommand(SessionCommand.COMMAND_CODE_LIBRARY_GET_LIBRARY_ROOT)))
        assertFalse(result.availableSessionCommands.contains(CarAccess.SKIP_BACK))
        assertTrue(result.mediaButtonPreferences.isNullOrEmpty())
    }

    @Test
    fun theButtons_nameTheAmountsOfTheApp() {
        assertEquals(listOf("Skip back 15 seconds", "Skip forward 45 seconds"), CarAccess.buttons(15, 45).map { it.displayName.toString() })
        assertEquals(listOf(CarAccess.SKIP_BACK, CarAccess.SKIP_FORWARD), CarAccess.buttons(5, 5).map { it.sessionCommand })
    }
}
