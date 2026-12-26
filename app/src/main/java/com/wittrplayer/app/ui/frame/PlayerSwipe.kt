package com.wittrplayer.app.ui.frame

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MILLIS = 220
private val CLOSE_FLING = 600.dp   // per second

/** As far as this part of its width, the mini player goes back to its place when the finger lets go, unless it was flicked. */
private const val CLOSE_PART = 0.4f

/** A flick closes only after this part of the width: a twitch of the thumb is no swipe. */
private const val FLICK_PART = 0.15f

/** When closing changed nothing, the mini player comes back, so it is never out of reach while an episode is loaded. */
private const val BACK_AFTER_MS = 1_500L

/** What a drag that starts on the mini player is for. */
enum class PlayerGesture {
    /** To the left: closes the player. */
    CLOSE,

    /** To the right: the Podcasts panel, as anywhere else on the screen. */
    PANEL,

    /** Up or down: the full player. */
    PLAYER
}

/**
 * Which of the three a drag is, once the finger has moved ([x], [y]) from where it came down. Null while it has not moved far enough to
 * tell. A slanting drag is the one it leans to, decided once: the same rule as for the panels, so the two never both take a gesture
 * and never both leave it.
 */
internal fun playerGesture(x: Float, y: Float, slop: Float): PlayerGesture? = when {
    abs(y) > slop && abs(y) >= abs(x) -> PlayerGesture.PLAYER
    abs(x) > slop                     -> if (x < 0f) PlayerGesture.CLOSE else PlayerGesture.PANEL
    else                              -> null
}

/**
 * Whether the mini player closes when the finger lets go: dragged most of the way, or flicked to the left. A short or slow swipe
 * goes back, and so does one that ends with a flick to the right.
 *
 * @param moved how far it is from its place, negative to the left
 * @param speed of the finger, negative to the left, per second
 */
internal fun closesPlayer(moved: Float, width: Float, speed: Float, fling: Float): Boolean = when {
    width <= 0f || moved >= 0f                    -> false
    speed > fling                                 -> false
    speed < -fling && -moved > width * FLICK_PART -> true
    else                                          -> -moved > width * CLOSE_PART
}

/** Where the mini player is while a finger takes it to the left. */
@Stable
class PlayerSwipeState internal constructor(private val scope: CoroutineScope) {
    /** In pixels, 0 at its place and negative to the left. */
    var offset: Float by mutableFloatStateOf(0f)
        private set

    private var movement: Job? = null

    internal fun follow(value: Float) {
        movement?.cancel()
        offset = value.coerceAtMost(0f)
    }

    /** Goes to [target]. With animations switched off on the phone, this arrives at once. */
    internal fun moveTo(target: Float, then: suspend () -> Unit = {}) {
        movement?.cancel()
        movement = scope.launch {
            animate(offset, target, animationSpec = tween(MILLIS)) { value, _ -> offset = value }
            then()
        }
    }

    internal fun back() = moveTo(0f)

    /** Out to the left, then [close]. */
    internal fun leave(width: Float, close: () -> Unit) = moveTo(-width * 1.25f) {
        close()
        delay(BACK_AFTER_MS)
        back()
    }
}

@Composable
fun rememberPlayerSwipeState(): PlayerSwipeState {
    val scope = rememberCoroutineScope()
    return remember { PlayerSwipeState(scope) }
}

/**
 * On the mini player: a swipe to the left that starts on it takes it along and closes the player (§7.6). A swipe to the right is left to
 * the panels and a drag up or down to the full player, see [playerGesture]. It comes after [dragsPlayer] in the chain, so it sees a
 * gesture first, and what it takes nothing else gets: no button of the mini player counts it as a tap.
 */
@Composable
fun Modifier.closesPlayerBySwipe(state: PlayerSwipeState, onClose: () -> Unit): Modifier {
    val close by rememberUpdatedState(onClose)
    return pointerInput(state) {
        val tracker = VelocityTracker()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            tracker.resetTracking()
            tracker.addPointerInputChange(down)
            var origin: Float
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (change.isConsumed || !change.pressed || event.changes.count { it.pressed } > 1) return@awaitEachGesture
                tracker.addPointerInputChange(change)
                val way = change.position - down.position
                val gesture = playerGesture(way.x, way.y, viewConfiguration.touchSlop) ?: continue
                if (gesture != PlayerGesture.CLOSE) return@awaitEachGesture
                change.consume()
                origin = change.position.x
                break
            }
            var moved = 0f
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                if (change == null || (!change.pressed && change.isConsumed)) {   // Android took the gesture
                    state.back()
                    return@awaitEachGesture
                }
                change.consume()
                if (!change.pressed) break
                tracker.addPointerInputChange(change)
                moved = (change.position.x - origin).coerceAtMost(0f)
                state.follow(moved)
            }
            val width = size.width.toFloat()
            if (closesPlayer(moved, width, tracker.calculateVelocity().x, CLOSE_FLING.toPx())) state.leave(width) { close() } else state.back()
        }
    }.offset { IntOffset(state.offset.roundToInt(), 0) }
}
