package com.wittrplayer.app.ui.frame

import androidx.compose.ui.text.TextStyle
import com.wittrplayer.app.ui.components.MiddleText
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Badge
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wittrplayer.app.ui.components.CastButton
import com.wittrplayer.app.ui.theme.LocalFrameColors

/** What the bar of a screen needs from the frame around it. AppShell provides it. */
class FrameActions(val open: (Panel) -> Unit = {}, val upNextCount: () -> Int = { 0 })

val LocalFrameActions = staticCompositionLocalOf { FrameActions() }

internal fun episodes(count: Int): String = if (count == 1) "1 episode" else "$count episodes"

/**
 * The title bar of every screen: the podcasts or Back, the title, Cast, Up next and the menu of the screen. It grows with large text.
 *
 * @param onBack null only on My Episodes, which has the button of the left panel instead
 * @param actions buttons that only this screen has, before Cast
 * @param menuButton the menu of this screen, a [MoreMenu], at the end
 */
@Composable
fun AppBar(
    title: String,
    onBack: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit = {},
    menuButton: @Composable () -> Unit = {}
) {
    val colors = LocalFrameColors.current
    val frame = LocalFrameActions.current
    CompositionLocalProvider(LocalContentColor provides colors.onDark) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.bar)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                .heightIn(min = 60.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onBack == null) IconButton(onClick = { frame.open(Panel.PODCASTS) }) { Icon(Icons.Default.Menu, contentDescription = "Podcasts") }
            else IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Box(Modifier.weight(1f)) {
                BarText {
                    MiddleText(
                        title, Modifier.padding(horizontal = 6.dp).semantics { heading() },
                        style = TextStyle(fontSize = 19.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold), color = colors.onDark, maxLines = 2
                    )
                }
            }
            actions()
            CastButton()
            UpNextButton(frame)
            menuButton()
        }
    }
}

/** How far the text in the title bar and in the mini player grows with the text size of the phone. */
internal const val MAX_BAR_TEXT_SCALE = 1.3f

/**
 * Text in a bar, between its buttons. It grows with the text size of the phone up to [MAX_BAR_TEXT_SCALE]: beyond that a title such as
 * "My Episodes" no longer fits beside the buttons of a narrow phone, and lost its middle.
 */
@Composable
internal fun BarText(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    if (density.fontScale <= MAX_BAR_TEXT_SCALE) content()
    else CompositionLocalProvider(LocalDensity provides Density(density.density, MAX_BAR_TEXT_SCALE), content = content)
}

@Composable
private fun UpNextButton(frame: FrameActions) {
    val count = frame.upNextCount()
    Box {
        IconButton(
            onClick = { frame.open(Panel.UP_NEXT) },
            modifier = Modifier.semantics { contentDescription = if (count == 0) "Up next, empty" else "Up next, ${episodes(count)}" }
        ) { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null) }
        // Outside the button, which would cut it off
        if (count > 0) Badge(
            containerColor = Color.White, contentColor = Color(0xFF1C2526),
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 2.dp).clearAndSetSemantics {}   // the button says it
        ) { Text("$count") }
    }
}

/** The button with three dots and its menu. Call `close` when an item is chosen. */
@Composable
fun MoreMenu(description: String = "Menu", items: @Composable (close: () -> Unit) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { isOpen = true }) { Icon(Icons.Default.MoreVert, contentDescription = description) }
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) { items { isOpen = false } }
    }
}
