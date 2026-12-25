package com.wittrplayer.app.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.wittrplayer.app.data.settings.AppColour
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

// The colours of the default choice, drawn by hand. Brand makes the other choices from them, and is the place to change the brand colour.
// Text on every surface below has a contrast of at least 4.5 to 1. ThemeContrastTest checks each pair, so run it after any change. Do not
// make text lighter with an alpha: use onSurfaceVariant.

internal val LightColors: ColorScheme = lightColorScheme(
    primary = Color(0xFF0F6F78), onPrimary = Color.White,
    primaryContainer = Color(0xFFC3E4E6), onPrimaryContainer = Color(0xFF0B3B40),
    inversePrimary = Color(0xFF8FE0E6),
    secondary = Color(0xFF46615F), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD0E5E5), onSecondaryContainer = Color(0xFF17373A),
    tertiary = Color(0xFF2B6A3F), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF3DFC2), onTertiaryContainer = Color(0xFF4A2B06),
    background = Color(0xFFE9ECEB), onBackground = Color(0xFF1C2526),
    surface = Color(0xFFE9ECEB), onSurface = Color(0xFF1C2526),
    surfaceVariant = Color(0xFFDDE4E3), onSurfaceVariant = Color(0xFF526061),
    surfaceTint = Color(0xFF0F6F78),
    inverseSurface = Color(0xFF111111), inverseOnSurface = Color.White,
    error = Color(0xFFB3261E), onError = Color.White,
    outline = Color(0xFF6C7A7B), outlineVariant = Color(0xFFD3DAD9),
    surfaceBright = Color.White, surfaceDim = Color(0xFFDDE4E3),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF5F7F6), surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFDDE4E3)
)

internal val DarkColors: ColorScheme = darkColorScheme(
    primary = Color(0xFF5CC3CB), onPrimary = Color(0xFF0C1516),
    primaryContainer = Color(0xFF17474C), onPrimaryContainer = Color(0xFFC3E4E6),
    inversePrimary = Color(0xFF0F6F78),
    secondary = Color(0xFFA9C4C4), onSecondary = Color(0xFF0C1516),
    secondaryContainer = Color(0xFF1F3F42), onSecondaryContainer = Color(0xFFD5EBEB),
    tertiary = Color(0xFF86CF9B), onTertiary = Color(0xFF0C1516),
    tertiaryContainer = Color(0xFF53300F), onTertiaryContainer = Color(0xFFF3DFC2),
    background = Color(0xFF101718), onBackground = Color(0xFFE6ECEB),
    surface = Color(0xFF101718), onSurface = Color(0xFFE6ECEB),
    surfaceVariant = Color(0xFF263334), onSurfaceVariant = Color(0xFF9FADAD),
    surfaceTint = Color(0xFF5CC3CB),
    inverseSurface = Color(0xFFE6ECEB), inverseOnSurface = Color(0xFF1C2526),
    error = Color(0xFFF2B8B5), onError = Color(0xFF601410),
    outline = Color(0xFF7F8E8F), outlineVariant = Color(0xFF2F3C3D),
    surfaceBright = Color(0xFF2F3C3D), surfaceDim = Color(0xFF101718),
    surfaceContainerLowest = Color(0xFF0A1213), surfaceContainerLow = Color(0xFF172021), surfaceContainer = Color(0xFF1B2526),
    surfaceContainerHigh = Color(0xFF1B2526), surfaceContainerHighest = Color(0xFF263334)
)

/** Cards have 10dp corners everywhere (§12). Menus, fields and dialogs follow with theirs, so nothing looks like it came from elsewhere. */
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(14.dp), extraLarge = RoundedCornerShape(18.dp)
)

/** The accent colour that Android took from the wallpaper, or null before Android 12. */
fun phoneAccent(context: Context): Int? = if (Build.VERSION.SDK_INT >= 31) context.getColor(android.R.color.system_accent1_500) else null

/**
 * @param colour the user's choice of colour. [Brand] has what each one looks like
 */
@Composable
fun WittrPlayerTheme(darkTheme: Boolean = true, colour: AppColour = AppColour.DEFAULT, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current   // a new wallpaper arrives as a new configuration
    val palette = remember(darkTheme, colour, configuration) {
        Brand.palette(colour, darkTheme, if (colour == AppColour.PHONE) phoneAccent(context) else null)
    }
    CompositionLocalProvider(LocalFrameColors provides palette.frame) {
        MaterialTheme(colorScheme = palette.scheme, typography = Typography, shapes = AppShapes, content = content)
    }
}
