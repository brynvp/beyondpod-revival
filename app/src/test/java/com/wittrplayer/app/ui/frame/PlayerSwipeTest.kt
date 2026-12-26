package com.wittrplayer.app.ui.frame

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a drag on the mini player is for, and when a swipe to the left closes the player. */
class PlayerSwipeTest {

    private val slop = 20f

    @Test
    fun `left closes, right is for the panel, up and down for the full player`() {
        assertEquals(PlayerGesture.CLOSE, playerGesture(-21f, 0f, slop))
        assertEquals(PlayerGesture.PANEL, playerGesture(21f, 0f, slop))
        assertEquals(PlayerGesture.PLAYER, playerGesture(0f, -21f, slop))
        assertEquals(PlayerGesture.PLAYER, playerGesture(0f, 21f, slop))
    }

    @Test
    fun `nothing is decided before the finger has moved far enough`() {
        assertNull(playerGesture(0f, 0f, slop))
        assertNull(playerGesture(-20f, -20f, slop))
        assertNull(playerGesture(-19f, 12f, slop))
    }

    @Test
    fun `a slanting drag is the one it leans to, and never both`() {
        // More up than left: the full player, however far left it went too
        assertEquals(PlayerGesture.PLAYER, playerGesture(-30f, -31f, slop))
        assertEquals(PlayerGesture.PLAYER, playerGesture(-200f, -260f, slop))
        // More left than up: closing
        assertEquals(PlayerGesture.CLOSE, playerGesture(-31f, -30f, slop))
        assertEquals(PlayerGesture.CLOSE, playerGesture(-260f, -200f, slop))
        // Exactly between the two goes to the full player, as it does for the panels
        assertEquals(PlayerGesture.PLAYER, playerGesture(-40f, -40f, slop))
        // Up and to the right: the panel only when it leans to the right
        assertEquals(PlayerGesture.PANEL, playerGesture(40f, -30f, slop))
        assertEquals(PlayerGesture.PLAYER, playerGesture(30f, -40f, slop))
    }

    private fun closes(moved: Float, speed: Float = 0f) = closesPlayer(moved, width = 1000f, speed = speed, fling = 1500f)

    @Test
    fun `dragged most of the way, it closes`() {
        assertTrue(closes(-401f))
        assertTrue(closes(-900f))
        assertFalse(closes(-400f))
    }

    @Test
    fun `a short or slow swipe goes back`() {
        assertFalse("slow and not far", closes(-300f, speed = -200f))
        assertFalse("fast but only a twitch", closes(-100f, speed = -5000f))
        assertFalse("not moved at all", closes(0f, speed = -5000f))
    }

    @Test
    fun `a flick to the left closes it`() {
        assertTrue(closes(-151f, speed = -1501f))
        assertFalse("not fast enough to be a flick", closes(-151f, speed = -1500f))
    }

    @Test
    fun `a swipe that ends with a flick to the right goes back, however far it was`() {
        assertFalse(closes(-800f, speed = 1501f))
    }

    @Test
    fun `it never closes to the right or without a width`() {
        assertFalse(closes(50f, speed = -5000f))
        assertFalse(closesPlayer(-500f, width = 0f, speed = -5000f, fling = 1500f))
    }
}
