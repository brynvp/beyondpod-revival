package com.wittrplayer.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Test

/** WCAG AA: 4.5 to 1 for text, 3 to 1 for what is not text. */
class ThemeContrastTest {

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    private fun tooLow(minimum: Float, vararg pairs: Triple<String, Color, Color>) =
        pairs.filter { (_, front, back) -> contrast(front, back) < minimum }.map { (name, front, back) -> "$name: ${contrast(front, back)}" }

    private fun check(c: ColorScheme, frame: FrameColors) {
        val surfaces = listOf(
            "background" to c.background, "surface" to c.surface, "surfaceVariant" to c.surfaceVariant, "low" to c.surfaceContainerLow,
            "container" to c.surfaceContainer, "high" to c.surfaceContainerHigh, "highest" to c.surfaceContainerHighest, "panel" to frame.panel
        )
        val texts = listOf(
            "onSurface" to c.onSurface, "onSurfaceVariant" to c.onSurfaceVariant, "primary" to c.primary, "secondary" to c.secondary, "error" to c.error
        )
        val onSurfaces = surfaces.flatMap { (back, b) -> texts.map { (front, f) -> Triple("$front on $back", f, b) } }
        assertEquals(
            emptyList<String>(),
            tooLow(
                4.5f, *onSurfaces.toTypedArray(),
                Triple("onPrimary", c.onPrimary, c.primary), Triple("onPrimaryContainer", c.onPrimaryContainer, c.primaryContainer),
                Triple("onSecondary", c.onSecondary, c.secondary), Triple("onSecondaryContainer", c.onSecondaryContainer, c.secondaryContainer),
                Triple("onSurface on secondaryContainer", c.onSurface, c.secondaryContainer),
                Triple("onSurfaceVariant on secondaryContainer", c.onSurfaceVariant, c.secondaryContainer),
                Triple("onTertiary", c.onTertiary, c.tertiary), Triple("onTertiaryContainer", c.onTertiaryContainer, c.tertiaryContainer),
                Triple("onError", c.onError, c.error), Triple("message", c.inverseOnSurface, c.inverseSurface),
                Triple("button in message", c.inversePrimary, c.inverseSurface), Triple("title bar", frame.onDark, frame.bar),
                Triple("player", frame.onDark, frame.dock), Triple("player, second line", frame.onDarkMuted, frame.dock)
            )
        )
        assertEquals(
            emptyList<String>(),
            tooLow(
                3f, Triple("new", EpisodeNew, c.surface), Triple("in progress", EpisodeInProgress, c.surface),
                Triple("downloaded", c.tertiary, c.surface), Triple("outline", c.outline, c.surface),
                Triple("progress in player", frame.dockProgress, frame.dock)
            )
        )
    }

    @Test fun `text can be read in light`() = check(LightColors, LightFrame)

    @Test fun `text can be read in dark`() = check(DarkColors, DarkFrame)
}
