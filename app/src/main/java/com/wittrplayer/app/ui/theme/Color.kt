package com.wittrplayer.app.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * The colours of the frame that Material has no role for (§12). The bar and the player are dark in both themes, with white on them.
 *
 * @param bar the title bar, and the strip behind the status bar
 * @param panel the two side panels
 * @param line between the parts of a panel
 * @param dock the mini player
 * @param dockProgress how far the episode is, on [dock]
 * @param onDarkMuted a second line on [dock]
 * @param isDark the frame of the dark theme
 */
class FrameColors(
    val bar: Color, val panel: Color, val line: Color, val dock: Color, val dockProgress: Color = Color(0xFF7FD3D9),
    val onDarkMuted: Color = Color(0xFFC5D0D1), val isDark: Boolean = false
) {
    val onDark: Color = Color.White
}

// As drawn, for the default colour. Brand makes those of the other choices from them: take the colours of the frame from LocalFrameColors
internal val LightFrame = FrameColors(bar = Color(0xFF0F5C63), panel = Color(0xFFF5F7F6), line = Color(0xFFD3DAD9), dock = Color(0xFF17292B))
internal val DarkFrame = FrameColors(bar = Color(0xFF123B40), panel = Color(0xFF172021), line = Color(0xFF2F3C3D), dock = Color(0xFF0A1213), isDark = true)

val LocalFrameColors = staticCompositionLocalOf { LightFrame }

// ── Episode state indicators, never used for text. Visible on light and dark ──
val EpisodeNew         = Color(0xFF16858E)
val EpisodeInProgress  = Color(0xFFB86E1C)
