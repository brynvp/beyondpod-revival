package com.wittrplayer.app.ui.frame

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val MILLIS = 220
private val FLING = 400.dp   // per second

/**
 * The full player, which comes up from the mini player and goes back into it (§7.6). It is no screen of the navigation: the screen
 * below stays as it was, and the player slides over it and away again without anything fading through it.
 */
@Stable
class PlayerSheetState internal constructor(private val scope: CoroutineScope, initiallyOpen: Boolean) {
    /** Open, or on its way there. */
    var isOpen: Boolean by mutableStateOf(initiallyOpen)
        private set

    /** 0 while only the mini player shows, 1 when the player covers the screen. */
    var part: Float by mutableFloatStateOf(if (initiallyOpen) 1f else 0f)
        private set

    private var movement: Job? = null

    fun show(open: Boolean) {
        isOpen = open
        movement?.cancel()
        // With animations switched off on the phone, this arrives at once
        movement = scope.launch { animate(part, if (open) 1f else 0f, animationSpec = tween(MILLIS)) { value, _ -> part = value } }
    }

    fun open() = show(true)
    fun close() = show(false)

    /** Follows the finger. */
    internal fun follow(value: Float) {
        movement?.cancel()
        part = value.coerceIn(0f, 1f)
    }

    /** The finger left: a fling decides, otherwise a quarter of the way is enough. A short or slow drag goes back to where it began. */
    internal fun settle(speedUp: Float, fling: Float) = show(staysOpen(isOpen, part, speedUp, fling))
}

/** Keeps the player open when the phone is rotated. */
@Composable
fun rememberPlayerSheetState(): PlayerSheetState {
    val scope = rememberCoroutineScope()
    val saver = Saver<PlayerSheetState, Boolean>(save = { it.isOpen }, restore = { PlayerSheetState(scope, it) })
    return rememberSaveable(saver = saver) { PlayerSheetState(scope, false) }
}

/**
 * On the mini player: dragging up brings the player along with the finger. Only up and down, so a sideways swipe stays one for the panels.
 *
 * @param travel how far the player moves from closed to open, in pixels
 */
@Composable
fun Modifier.dragsPlayer(state: PlayerSheetState, travel: () -> Float): Modifier {
    val fling = with(LocalDensity.current) { FLING.toPx() }
    return draggable(
        orientation = Orientation.Vertical,
        state = rememberDraggableState { delta -> travel().takeIf { it > 0 }?.let { state.follow(state.part - delta / it) } },
        onDragStopped = { velocity -> state.settle(-velocity, fling) }
    )
}

/**
 * The player itself, over the screen and the mini player. Dragging it down takes it away: on its title bar at once, on its content once
 * that has scrolled to its top. The progress slider and sideways swipes keep their own gestures.
 *
 * @param height of the area that the player covers when it is open
 * @param miniPlayerHeight where it starts from
 */
@Composable
fun PlayerSheet(state: PlayerSheetState, height: Int, miniPlayerHeight: Int, content: @Composable () -> Unit) {
    if (state.part <= 0f && !state.isOpen) return
    val travel = (height - miniPlayerHeight).coerceAtLeast(1).toFloat()
    val fling = with(LocalDensity.current) { FLING.toPx() }
    val whileScrolling = remember(state, travel, fling) {
        object : NestedScrollConnection {
            // On its way down, the player takes the whole gesture
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || state.part >= 1f) return Offset.Zero
                state.follow(state.part - available.y / travel)
                return Offset(0f, available.y)
            }

            // What the content did not need for scrolling up moves the player down
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                state.follow(state.part - available.y / travel)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (state.part >= 1f) return Velocity.Zero
                state.settle(-available.y, fling)
                return available
            }
        }
    }
    // As far as the player is down, it is out from under the status bar: its title bar keeps the room for it only for the rest, so the
    // bar looks as high on its way as it does at the top
    val movedDown = remember(state, travel) {
        object : WindowInsets {
            override fun getTop(density: Density): Int = ((1f - state.part) * travel).roundToInt()
            override fun getBottom(density: Density): Int = 0
            override fun getLeft(density: Density, layoutDirection: LayoutDirection): Int = 0
            override fun getRight(density: Density, layoutDirection: LayoutDirection): Int = 0
        }
    }
    BackHandler(enabled = state.isOpen) { state.close() }
    Box(
        Modifier.fillMaxSize()
            .offset { IntOffset(0, ((1f - state.part) * travel).roundToInt()) }
            .consumeWindowInsets(movedDown)
            .background(MaterialTheme.colorScheme.background)
            .nestedScroll(whileScrolling)
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { delta -> state.follow(state.part - delta / travel) },
                onDragStopped = { velocity -> state.settle(-velocity, fling) }
            )
            .testTag("player_sheet")
            .semantics { paneTitle = "Now playing" }
    ) {
        // The player stands on no Surface, which would set this: without it, text and icons are black in the dark theme too
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground, content = content)
    }
}
