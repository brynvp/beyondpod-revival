package com.wittrplayer.app.ui

import android.app.NotificationManager
import android.content.ComponentName
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.ui.components.CLOSE_PLAYER
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.player.PlaybackViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Closing the player: a swipe to the left on the mini player, "Close player" for a screen reader, and "Stop playback" in the menu of the
 * full player. It pauses, saves the position, takes the notification away and keeps Up next. "Undo" brings it back as it was, and so
 * does anything that plays. Every other drag on the mini player keeps its meaning.
 */
class ClosePlayerTest : PlayingApp() {

    private fun hasPlayerNotification(): Boolean =
        compose.activity.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID }

    /** From [from] to [to], both as parts of the width and height of the mini player. */
    private fun dragPlayer(from: Offset, to: Offset, millis: Long = 200) {
        compose.onNodeWithTag("mini_player").performTouchInput {
            swipe(Offset(width * from.x, height * from.y), Offset(width * to.x, height * to.y), millis)
        }
        compose.waitForIdle()
    }

    private fun swipePlayerLeft() = dragPlayer(Offset(0.8f, 0.5f), Offset(0.1f, 0.5f))

    private fun undo() {
        compose.waitUntil("the offer is there", 5_000) { isShown(PlaybackViewModel.PLAYER_CLOSED) }
        tap("Undo")
    }

    @Test
    fun aSwipeToTheLeft_closesThePlayer_inBothLooks_andUndoBringsItBackPlaying() {
        for (floating in listOf(false, true)) {
            setLook(floating)
            play()
            Thread.sleep(2_500)
            assertTrue("playing shows a notification", hasPlayerNotification())
            swipePlayerLeft()

            waitUntilClosed()
            val saved = savedPosition()
            assertTrue("the position is saved, not $saved", saved >= 1_500)
            assertEquals("Up next stays", ids, upNext())
            compose.waitUntil("the notification is gone", 5_000) { !hasPlayerNotification() }

            undo()
            compose.waitUntil("it plays again", 15_000) { isPlaying() }
            waitForPlayer()
            assertEquals("Up next stays", ids, upNext())
            assertFalse("the offer is gone", isShown(PlaybackViewModel.PLAYER_CLOSED))
            // And once more: the player that came back can be closed like the first
            swipePlayerLeft()
            waitUntilClosed()
            assertTrue("it went on from where it was", savedPosition() >= saved)
        }
    }

    @Test
    fun aPausedPlayer_comesBackPaused_whereItWas() {
        play()
        Thread.sleep(2_500)
        pause()
        swipePlayerLeft()
        waitUntilClosed()
        val saved = savedPosition()
        assertTrue("the position is saved, not $saved", saved >= 1_500)

        undo()
        compose.waitUntil("it is loaded again", 15_000) { isLoaded() }
        waitForPlayer()
        Thread.sleep(2_000)
        assertFalse("it was paused, so it stays paused", com.wittrplayer.app.service.PlaybackStateHolder.isPlaying)
        // The file is on the phone, so the player shows how far the episode is, as it did before
        compose.waitUntil("the player says what is left", 10_000) { isShown("2 min left") }
        swipePlayerLeft()
        waitUntilClosed()
        assertEquals("nothing played meanwhile", saved, savedPosition())
    }

    @Test
    fun aShortOrSlowSwipe_goesBack_andEveryOtherDragKeepsItsMeaning() {
        for (floating in listOf(false, true)) {
            setLook(floating)
            play()
            val place = player()

            // Short and slow: back to its place
            dragPlayer(Offset(0.8f, 0.5f), Offset(0.6f, 0.5f), millis = 900)
            compose.waitUntil("it is back", 5_000) { player() == place }
            assertTrue("still playing", isPlaying())

            // To the right, also on the player: the Podcasts panel
            dragPlayer(Offset(0.2f, 0.5f), Offset(0.9f, 0.5f))
            compose.waitUntil("the Podcasts panel is open", 5_000) { shownCount("Close panel") == 1 && isShown("Manage podcasts") }
            back()
            compose.waitUntil(5_000) { shownCount("Close panel") == 0 }

            // Up: the full player
            dragPlayer(Offset(0.5f, 0.5f), Offset(0.5f, -6f))
            compose.waitUntil("the full player is open", 5_000) { isShown("Now playing") }
            back()
            compose.waitUntil(5_000) { !isShown("Now playing") }

            // Slanting, more up than left: the full player, and the player is not closed
            dragPlayer(Offset(0.8f, 0.5f), Offset(0.4f, -6f))
            compose.waitUntil("the full player is open", 5_000) { isShown("Now playing") }
            assertTrue("still playing", isPlaying())
            back()
            compose.waitUntil(5_000) { !isShown("Now playing") }
            assertEquals("it did not move sideways", place, player())

            // A swipe to the left that starts above the player: Up next, as before
            root()
            compose.onRoot().performTouchInput { swipe(Offset(width * 0.8f, height * 0.4f), Offset(width * 0.2f, height * 0.4f), 200) }
            compose.waitUntil("Up next is open", 5_000) { shownCount("Close panel") == 1 }
            assertTrue("still playing", isPlaying())
            back()
            compose.waitUntil(5_000) { shownCount("Close panel") == 0 }

            // Slanting, more left than up: closes, and the full player stays away
            dragPlayer(Offset(0.9f, 0.6f), Offset(0.1f, 0.1f))
            waitUntilClosed()
            assertFalse(isShown("Now playing"))
        }
    }

    @Test
    fun stopPlayback_inTheMenuOfTheFullPlayer_doesWhatTheSwipeDoes() {
        play()
        Thread.sleep(2_500)
        compose.runOnIdle { screen.value = Screen.FullPlayer }
        compose.waitUntil("the full player is open", 10_000) { isShown("Now playing") }
        tapDescription("More options")
        tap("Stop playback")

        waitUntilClosed()
        assertFalse("the full player is closed too", isShown("Now playing"))
        assertTrue("the position is saved", savedPosition() >= 1_500)
        assertEquals("Up next stays", ids, upNext())
        compose.waitUntil("the notification is gone", 5_000) { !hasPlayerNotification() }
        undo()
        compose.waitUntil("it plays again", 15_000) { isPlaying() }
        waitForPlayer()
    }

    @Test
    fun aScreenReader_closesThePlayer_withAnActionOnIt() {
        for (floating in listOf(false, true)) {
            setLook(floating)
            play()
            val closes = SemanticsMatcher("has the action $CLOSE_PLAYER") { node ->
                node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == CLOSE_PLAYER }
            }
            val node = compose.onNode(closes).fetchSemanticsNode()
            compose.runOnUiThread { node.config[SemanticsActions.CustomActions].first { it.label == CLOSE_PLAYER }.action() }
            waitUntilClosed()
            compose.waitUntil("the offer is there", 5_000) { isShown(PlaybackViewModel.PLAYER_CLOSED) }
        }
    }

    @Test
    fun whateverPlays_bringsThePlayerBack_andTakesTheOfferAway() {
        play()
        swipePlayerLeft()
        waitUntilClosed()
        compose.waitUntil("the offer is there", 5_000) { isShown(PlaybackViewModel.PLAYER_CLOSED) }

        // The play button of the widget
        compose.activity.startService(PlaybackService.intent(compose.activity, PlaybackService.ACTION_TOGGLE_PLAYBACK))
        compose.waitUntil("it plays again", 15_000) { isPlaying() }
        waitForPlayer()
        compose.waitUntil("the offer is gone", 5_000) { !isShown(PlaybackViewModel.PLAYER_CLOSED) }

        // A play button elsewhere, as a headset or a watch sends it: through the session of the player
        swipePlayerLeft()
        waitUntilClosed()
        lateinit var connecting: ListenableFuture<MediaController>
        compose.runOnUiThread {
            val token = SessionToken(compose.activity, ComponentName(compose.activity, PlaybackService::class.java))
            connecting = MediaController.Builder(compose.activity, token).buildAsync()
        }
        val controller = connecting.get(10, TimeUnit.SECONDS)
        try {
            compose.runOnUiThread { controller.play() }
            compose.waitUntil("it plays again", 15_000) { isPlaying() }
            waitForPlayer()
        } finally {
            compose.runOnUiThread { controller.release() }
        }

        // A tap on an episode in the app
        swipePlayerLeft()
        waitUntilClosed()
        compose.activity.startService(PlaybackService.playListIntent(compose.activity, com.wittrplayer.app.service.NewQueue(ids), ids[1]))
        compose.waitUntil("the other episode plays", 15_000) { isPlaying(ids[1]) }
        waitForPlayer()
        compose.waitUntil("the offer is gone", 5_000) { !isShown(PlaybackViewModel.PLAYER_CLOSED) }
    }
}
