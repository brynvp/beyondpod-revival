package com.wittrplayer.app.ui.theme

import android.content.Context
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import com.wittrplayer.app.data.settings.AppColour
import com.wittrplayer.app.widget.FeedListWidgetProvider
import com.wittrplayer.app.widget.PlayerWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The colours of what Android draws for the app outside its own screens: the widgets and the notifications. They cannot read the theme,
 * and a widget cannot wait for the settings, so the app keeps the colours of the user's choice here, in a small file of their own.
 *
 * The widgets have the colours of the mini player in the light theme, whatever the theme is.
 */
object ShownColours {
    private const val FILE = "wittrplayer_shown_colours"

    /**
     * @param widget the background of a widget, [widgetMuted] a second line on it, [widgetAccent] a heading on it
     * @param notification the colour of the app in a notification
     */
    data class Colours(val widget: Int, val widgetMuted: Int, val widgetAccent: Int, val notification: Int)

    internal fun of(colour: AppColour, phoneAccent: Int?): Colours = Brand.palette(colour, isDark = false, phoneAccent).let {
        Colours(it.frame.dock.toArgb(), it.frame.onDarkMuted.toArgb(), it.frame.dockProgress.toArgb(), it.scheme.primary.toArgb())
    }

    private val default = of(AppColour.DEFAULT, null)

    @Volatile private var known: Colours? = null

    /** Without reading the file, for the main thread. The default colours until [read] or [follow] has run, which the start of the app sees to. */
    val current: Colours get() = known ?: default

    /** Reads the file, so not for the main thread. */
    fun read(context: Context): Colours = known ?: context.getSharedPreferences(FILE, Context.MODE_PRIVATE).let { stored ->
        Colours(
            stored.getInt("widget", default.widget), stored.getInt("widget_muted", default.widgetMuted),
            stored.getInt("widget_accent", default.widgetAccent), stored.getInt("notification", default.notification)
        )
    }.also { known = it }

    /** The user chose [colour], or the app starts with it. The widgets follow at once. */
    suspend fun follow(context: Context, colour: AppColour) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val new = of(colour, phoneAccent(app))
        if (new == read(app)) return@withContext
        app.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit {
            putInt("widget", new.widget).putInt("widget_muted", new.widgetMuted).putInt("widget_accent", new.widgetAccent)
            putInt("notification", new.notification)
        }
        known = new
        PlayerWidgetProvider.notifyUpdate(app)
        FeedListWidgetProvider.redraw(app)
    }
}
