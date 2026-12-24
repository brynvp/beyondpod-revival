package com.wittrplayer.app.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput

/** One way in which a thumb goes sideways over a row, from [start] and through [moves], in parts of the width of the screen. */
class Swipe(val start: Float, val stepMillis: Long, vararg val moves: Pair<Float, Float>)

/** Meant or not, none of these may change anything. */
val SWIPES: Map<String, Swipe> = mapOf(
    "fast left" to Swipe(0.7f, 12, -0.2f to 0f, -0.4f to 0f, -0.6f to 0f),
    "fast right" to Swipe(0.2f, 12, 0.2f to 0f, 0.4f to 0f, 0.6f to 0f),
    "slow left" to Swipe(0.7f, 100, -0.1f to 0f, -0.2f to 0f, -0.3f to 0f, -0.4f to 0f, -0.5f to 0f, -0.6f to 0f),
    "slow right" to Swipe(0.2f, 100, 0.1f to 0f, 0.2f to 0f, 0.3f to 0f, 0.4f to 0f, 0.5f to 0f, 0.6f to 0f),
    "short left" to Swipe(0.5f, 20, -0.05f to 0f, -0.1f to 0f, -0.15f to 0f),
    "short right" to Swipe(0.5f, 20, 0.05f to 0f, 0.1f to 0f, 0.15f to 0f),
    "diagonal left" to Swipe(0.7f, 30, -0.15f to -0.05f, -0.3f to -0.1f, -0.5f to -0.17f),
    "diagonal right" to Swipe(0.2f, 30, 0.15f to 0.05f, 0.3f to 0.1f, 0.5f to 0.17f),
    "sloppy left" to Swipe(0.6f, 50, 0.05f to 0.02f, -0.1f to 0.05f, -0.3f to -0.02f, -0.25f to 0.04f, -0.45f to 0.07f),
    "sloppy right" to Swipe(0.3f, 50, -0.05f to 0.02f, 0.1f to -0.05f, 0.3f to 0.02f, 0.2f to 0.03f, 0.45f to 0.08f),
    "there and back" to Swipe(0.6f, 50, -0.2f to 0f, -0.45f to 0.01f, -0.2f to 0.02f, 0.02f to 0.01f)
)

/** Swipes over the row that [node] is in. On the whole screen, because a title can be shorter than the way of the finger. */
fun ComposeTestRule.swipeOver(node: SemanticsNodeInteraction, swipe: Swipe) {
    val row = node.fetchSemanticsNode().boundsInRoot.center.y
    onRoot().performTouchInput { run(swipe, row) }
}

private fun TouchInjectionScope.run(swipe: Swipe, y: Float) {
    val start = Offset(width * swipe.start, y)
    down(start)
    swipe.moves.forEach { (dx, dy) -> moveTo(start + Offset(width * dx, width * dy), swipe.stepMillis) }
    up()
}
