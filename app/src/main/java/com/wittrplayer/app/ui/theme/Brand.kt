package com.wittrplayer.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.wittrplayer.app.data.settings.AppColour
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Every colour of the app for one choice of colour and one theme. Screens read them from the theme, never from here. */
class Palette(val scheme: ColorScheme, val frame: FrameColors)

/**
 * The one place that says what the colours of the app are (§12).
 *
 * The colours in `Theme.kt` and `Color.kt` are drawn by hand, for the default colour, and checked for contrast. Every other choice is made
 * from them: each colour keeps how light it is and moves to another hue. How light a colour is decides its contrast, so text that can be
 * read in the default colour can be read in all of them, on every screen. `ThemeContrastTest` checks each choice all the same.
 *
 * **To change the colour of the brand**, give [hues] another hue for [AppColour.DEFAULT], or draw the colours in `Theme.kt` again. No
 * screen needs to change.
 */
object Brand {
    /**
     * The hue of each choice, in degrees of the OKLCH colour circle, and how strong it is next to the colours as drawn. None: as drawn.
     * Amber is stronger, because a dark yellow soon looks brown. It stays dark where white text stands on it.
     */
    private val hues: Map<AppColour, Pair<Float, Float>> =
        mapOf(AppColour.PLUM to (340f to 1f), AppColour.AMBER to (66f to 1.7f), AppColour.BLUE to (262f to 1f))

    /** How strong the accent colour of a phone has to be for the app to be as colourful as it is drawn. */
    private const val FULL_CHROMA = 0.11f

    private val drawnHue: Float = Oklch.of(LightColors.primary.argb()).hue

    private val made = HashMap<Triple<AppColour, Boolean, Int?>, Palette>()

    /**
     * @param phoneAccent the accent colour of the phone as 0xAARRGGBB, for [AppColour.PHONE]. Without it that choice looks like the default
     */
    @Synchronized
    fun palette(colour: AppColour, isDark: Boolean, phoneAccent: Int? = null): Palette =
        made.getOrPut(Triple(colour, isDark, phoneAccent.takeIf { colour == AppColour.PHONE })) {
            val scheme = if (isDark) DarkColors else LightColors
            val frame = if (isDark) DarkFrame else LightFrame
            val tint = tint(colour, phoneAccent) ?: return@getOrPut Palette(scheme, frame)
            Palette(scheme.withColours(tint), frame.withColours(tint))
        }

    /** The colour that stands for a choice where the user picks one. */
    fun swatch(colour: AppColour, phoneAccent: Int? = null): Color = palette(colour, isDark = false, phoneAccent).frame.bar

    /** Null for the colours as they are drawn. */
    private fun tint(colour: AppColour, phoneAccent: Int?): ((Color) -> Color)? {
        val (hue, chroma) = when {
            colour == AppColour.PHONE -> Oklch.of(phoneAccent ?: return null).let { it.hue to (it.chroma / FULL_CHROMA).coerceIn(0f, 1.2f) }
            else                      -> hues[colour] ?: return null
        }
        return { Color(tinted(it.argb(), hue - drawnHue, chroma)) }
    }

    /**
     * [argb] turned by [turn] degrees around the colour circle, exactly as light as it was: its contrast with any other colour that was
     * turned too stays what it was. Where the screen cannot show the new hue that strongly, it is less strong. Greys stay grey.
     */
    internal fun tinted(argb: Int, turn: Float, chromaScale: Float): Int {
        val from = Oklch.of(argb)
        if (from.chroma < 0.004f) return argb
        val luminance = Srgb.luminance(Srgb.linear(argb))
        var chroma = from.chroma * chromaScale
        repeat(80) {
            var low = 0f
            var high = 1f
            repeat(30) {
                val middle = (low + high) / 2
                if (Srgb.luminance(Oklch(middle, chroma, from.hue + turn).linear()) < luminance) low = middle else high = middle
            }
            val linear = Oklch((low + high) / 2, chroma, from.hue + turn).linear()
            if (linear.all { it in -0.0005f..1.0005f }) return Srgb.argb(linear, alpha = argb ushr 24)
            chroma *= 0.94f
        }
        return argb
    }

    private fun Color.argb(): Int = (alpha * 255).roundToInt() shl 24 or ((red * 255).roundToInt() shl 16) or ((green * 255).roundToInt() shl 8) or (blue * 255).roundToInt()

    /** Errors stay red in every colour. */
    private fun ColorScheme.withColours(tint: (Color) -> Color): ColorScheme = copy(
        primary = tint(primary), onPrimary = tint(onPrimary), primaryContainer = tint(primaryContainer), onPrimaryContainer = tint(onPrimaryContainer),
        inversePrimary = tint(inversePrimary), secondary = tint(secondary), onSecondary = tint(onSecondary),
        secondaryContainer = tint(secondaryContainer), onSecondaryContainer = tint(onSecondaryContainer),
        tertiary = tint(tertiary), onTertiary = tint(onTertiary), tertiaryContainer = tint(tertiaryContainer), onTertiaryContainer = tint(onTertiaryContainer),
        background = tint(background), onBackground = tint(onBackground), surface = tint(surface), onSurface = tint(onSurface),
        surfaceVariant = tint(surfaceVariant), onSurfaceVariant = tint(onSurfaceVariant), surfaceTint = tint(surfaceTint),
        inverseSurface = tint(inverseSurface), inverseOnSurface = tint(inverseOnSurface), outline = tint(outline), outlineVariant = tint(outlineVariant),
        surfaceBright = tint(surfaceBright), surfaceDim = tint(surfaceDim), surfaceContainerLowest = tint(surfaceContainerLowest),
        surfaceContainerLow = tint(surfaceContainerLow), surfaceContainer = tint(surfaceContainer), surfaceContainerHigh = tint(surfaceContainerHigh),
        surfaceContainerHighest = tint(surfaceContainerHighest)
    )

    private fun FrameColors.withColours(tint: (Color) -> Color) = FrameColors(
        bar = tint(bar), panel = tint(panel), line = tint(line), dock = tint(dock), dockProgress = tint(dockProgress), onDarkMuted = tint(onDarkMuted),
        isDark = isDark
    )
}

/** sRGB as the screen has it, and as light: `linear` is red, green and blue from 0 to 1. */
private object Srgb {
    fun linear(argb: Int): FloatArray = floatArrayOf(toLinear(argb shr 16 and 0xFF), toLinear(argb shr 8 and 0xFF), toLinear(argb and 0xFF))

    private fun toLinear(channel: Int): Float {
        val c = channel / 255f
        return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }

    private fun fromLinear(value: Float): Int {
        val c = value.coerceIn(0f, 1f)
        return ((if (c <= 0.0031308f) c * 12.92f else 1.055f * c.pow(1 / 2.4f) - 0.055f) * 255).roundToInt()
    }

    /** As WCAG defines it for contrast. */
    fun luminance(linear: FloatArray): Float = 0.2126f * linear[0] + 0.7152f * linear[1] + 0.0722f * linear[2]

    fun argb(linear: FloatArray, alpha: Int): Int = alpha shl 24 or (fromLinear(linear[0]) shl 16) or (fromLinear(linear[1]) shl 8) or fromLinear(linear[2])
}

/** A colour by how light it is, how strong and its hue in degrees (OKLCH, by Björn Ottosson). */
private class Oklch(val lightness: Float, val chroma: Float, val hue: Float) {

    fun linear(): FloatArray {
        val radians = Math.toRadians(hue.toDouble())
        val a = chroma * cos(radians).toFloat()
        val b = chroma * sin(radians).toFloat()
        val l = (lightness + 0.3963377774f * a + 0.2158037573f * b).pow(3)
        val m = (lightness - 0.1055613458f * a - 0.0638541728f * b).pow(3)
        val s = (lightness - 0.0894841775f * a - 1.2914855480f * b).pow(3)
        return floatArrayOf(
            4.0767416621f * l - 3.3077115913f * m + 0.2309699292f * s,
            -1.2684380046f * l + 2.6097574011f * m - 0.3413193965f * s,
            -0.0041960863f * l - 0.7034186147f * m + 1.7076147010f * s
        )
    }

    companion object {
        fun of(argb: Int): Oklch {
            val (r, g, b) = Srgb.linear(argb)
            val l = cbrt(0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b)
            val m = cbrt(0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b)
            val s = cbrt(0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b)
            val a = 1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s
            val bb = 0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s
            return Oklch(
                0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s, hypot(a, bb), Math.toDegrees(atan2(bb, a).toDouble()).toFloat()
            )
        }
    }
}
