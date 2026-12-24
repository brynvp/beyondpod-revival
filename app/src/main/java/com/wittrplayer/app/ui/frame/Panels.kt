package com.wittrplayer.app.ui.frame

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.ui.theme.LocalFrameColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/** @param side where it stands when it is open, as in [PanelState.position] */
enum class Panel(val title: String, internal val side: Float) { PODCASTS("Podcasts", 1f), UP_NEXT("Up next", -1f) }

private const val MILLIS = 220
private val MAX_WIDTH = 360.dp
private val FLING = 400.dp   // per second

/** The part of the screen that a panel takes on a phone. */
private const val PART_OF_SCREEN = 0.86f

private fun Density.panelWidth(screenWidth: Int): Int = minOf(screenWidth * PART_OF_SCREEN, MAX_WIDTH.toPx()).toInt()

/** Which panel is open, and where it is while it moves. */
@Stable
class PanelState internal constructor(private val scope: CoroutineScope, initial: Panel?) {
    /** The open panel, or the one that is opening. Null while the panels are closed or closing. */
    var open: Panel? by mutableStateOf(initial)
        private set

    /** 1 with the podcasts open, 0 with both closed, -1 with Up next open. */
    internal var position: Float by mutableFloatStateOf(initial?.side ?: 0f)
        private set

    private var movement: Job? = null

    fun show(panel: Panel?) {
        open = panel
        movement?.cancel()
        movement = scope.launch { animate(position, panel?.side ?: 0f, animationSpec = tween(MILLIS)) { value, _ -> position = value } }
    }

    fun close() = show(null)

    internal fun follow(value: Float) {
        movement?.cancel()
        position = value
    }
}

/** Keeps the open panel when the phone is rotated. */
@Composable
fun rememberPanelState(): PanelState {
    val scope = rememberCoroutineScope()
    val saver = Saver<PanelState, Panel>(save = { it.open }, restore = { PanelState(scope, it) })
    return rememberSaveable(saver = saver) { PanelState(scope, null) }
}

/** Where the panel goes when the finger leaves the screen: a fling decides, otherwise a quarter of the way is enough. */
internal fun staysOpen(wasOpen: Boolean, part: Float, speed: Float, fling: Float): Boolean = when {
    speed > fling  -> true
    speed < -fling -> false
    else           -> part > if (wasOpen) 0.75f else 0.25f
}

/**
 * Moves the panels with a sideways swipe that starts anywhere, also on a row or on the mini player. What is under the finger comes first:
 * a list that scrolls, a slider or a drag handle keeps its gesture, because this waits until nothing else has taken it. Once the swipe
 * is for the panels, nothing below sees it any more, so it is no tap on a row either.
 *
 * @param isForAndroid whether a touch at this place belongs to a gesture of Android itself, such as Back at the edges
 */
private fun Modifier.panelSwipes(state: PanelState, isForAndroid: (x: Float, y: Float, width: Int, height: Int) -> Boolean): Modifier =
    pointerInput(state) {
        val tracker = VelocityTracker()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (isForAndroid(down.position.x, down.position.y, size.width, size.height)) return@awaitEachGesture
            tracker.resetTracking()
            tracker.addPointerInputChange(down)
            var origin: Float
            var side: Float
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (change.isConsumed || !change.pressed || event.changes.count { it.pressed } > 1) return@awaitEachGesture
                tracker.addPointerInputChange(change)
                val way = change.position - down.position
                if (abs(way.y) > viewConfiguration.touchSlop && abs(way.y) >= abs(way.x)) return@awaitEachGesture
                if (abs(way.x) > viewConfiguration.touchSlop) {
                    change.consume()
                    origin = change.position.x
                    side = if (state.position != 0f) sign(state.position) else sign(way.x)
                    break
                }
            }
            val wasOpen = state.open
            val start = state.position
            val width = panelWidth(size.width)
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                if (change == null || (!change.pressed && change.isConsumed)) {   // Android took the gesture
                    state.show(wasOpen)
                    return@awaitEachGesture
                }
                change.consume()
                if (!change.pressed) break
                tracker.addPointerInputChange(change)
                val part = (start + (change.position.x - origin) / width) * side
                state.follow(part.coerceIn(0f, 1f) * side)
            }
            val panel = Panel.entries.first { it.side == side }
            val speed = tracker.calculateVelocity().x * side
            state.show(panel.takeIf { staysOpen(wasOpen == panel, state.position * side, speed, FLING.toPx()) })
        }
    }

/**
 * The screens with the two panels over them.
 *
 * @param panel draws the content of one panel. Both are always there, so that a swipe finds them ready, but outside the screen when closed
 * @param messages above everything, also above an open panel
 */
@Composable
fun PanelFrame(state: PanelState, panel: @Composable (Panel) -> Unit, messages: @Composable BoxScope.() -> Unit, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val gestures = WindowInsets.systemGestures
    val isForAndroid = rememberUpdatedState { x: Float, y: Float, width: Int, height: Int ->
        x < gestures.getLeft(density, direction) || x >= width - gestures.getRight(density, direction) || y >= height - gestures.getBottom(density)
    }
    val isShown by remember(state) { derivedStateOf { state.position != 0f } }

    Box(Modifier.fillMaxSize().panelSwipes(state) { x, y, width, height -> isForAndroid.value(x, y, width, height) }) {
        // A screen reader stays inside the open panel
        Box(Modifier.fillMaxSize().then(if (state.open != null) Modifier.clearAndSetSemantics {} else Modifier)) { content() }
        if (isShown) Box(
            Modifier.fillMaxSize()
                .drawBehind { drawRect(Color.Black, alpha = abs(state.position) * 0.5f) }
                .pointerInput(state) { detectTapGestures { state.close() } }
                .semantics {
                    contentDescription = "Close panel"
                    onClick { state.close(); true }
                }
        )
        Panel.entries.forEach { one -> SidePanel(one, state) { panel(one) } }
        messages()
        // Only while it is needed: the newest one gets the Back button, before any screen
        if (state.open != null) BackHandler { state.close() }
    }
}

@Composable
private fun SidePanel(panel: Panel, state: PanelState, content: @Composable () -> Unit) {
    Surface(
        color = LocalFrameColors.current.panel,
        modifier = Modifier
            .layout { measurable, constraints ->
                val width = panelWidth(constraints.maxWidth)
                val placeable = measurable.measure(Constraints.fixed(width, constraints.maxHeight))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    val part = state.position * panel.side
                    val x = if (panel.side > 0) (part - 1) * width else constraints.maxWidth - part * width
                    if (part > 0f) placeable.place(x.toInt(), 0)   // not placed: neither a screen reader nor the keyboard finds it
                }
            }
            .semantics {
                paneTitle = panel.title
                isTraversalGroup = true
            },
        content = content
    )
}
