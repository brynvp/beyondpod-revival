package com.wittrplayer.app.ui.frame

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * How much of the bottom of a screen the floating mini player stands over (§7.6). Zero for the bar, which has room of its own below the
 * screens, and zero while nothing is loaded. [com.wittrplayer.app.AppShell] provides it.
 *
 * With the floating look a screen goes on behind the player. So whatever scrolls on a screen ends with this much room
 * ([clearOfPlayer]), and its last item can be scrolled clear of the player. A button that stands at the bottom of a screen stands above it.
 */
val LocalPlayerSpace = compositionLocalOf { 0.dp }

/** For the content of a list that fills a screen: its own padding, and room below the last item for the floating mini player. */
@Composable
fun PaddingValues.clearOfPlayer(): PaddingValues {
    val space = LocalPlayerSpace.current
    if (space <= 0.dp) return this
    val direction = LocalLayoutDirection.current
    return PaddingValues(calculateStartPadding(direction), calculateTopPadding(), calculateEndPadding(direction), calculateBottomPadding() + space)
}

/** For a column that scrolls, after `verticalScroll`, and for a button at the bottom of a screen. */
@Composable
fun Modifier.clearOfPlayer(): Modifier = LocalPlayerSpace.current.let { if (it > 0.dp) padding(bottom = it) else this }

/** The room for the player in a list whose content has no padding of its own. */
@Composable
fun playerSpace(): Dp = LocalPlayerSpace.current
