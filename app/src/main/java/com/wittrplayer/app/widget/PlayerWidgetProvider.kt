package com.wittrplayer.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.wittrplayer.app.R
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.service.launchAsync
import com.wittrplayer.app.ui.theme.ShownColours

/**
 * AppWidget provider for the 4×1 PlayerWidget.
 *
 * Reads playback state from [PlaybackWidgetState] (SharedPreferences written by
 * [PlaybackService]). Responds to [PlaybackWidgetState.ACTION_WIDGET_UPDATE], which PlaybackService sends on a state
 * change. The buttons go straight to PlaybackService, see [PlaybackService.pendingIntent].
 */
class PlayerWidgetProvider : AppWidgetProvider() {

    companion object {
        private const val TAG = "WP.Widget"

        /** Called by PlaybackService to push a state change to all widget instances. */
        fun notifyUpdate(context: Context) {
            val mgr  = AppWidgetManager.getInstance(context)
            val ids  = mgr.getAppWidgetIds(ComponentName(context, PlayerWidgetProvider::class.java))
            if (ids.isEmpty()) return
            context.sendBroadcast(
                Intent(context, PlayerWidgetProvider::class.java).apply {
                    action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                }
            )
        }
    }

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        launchAsync(TAG, "Updating the widget") { ids.forEach { refresh(context, mgr, it) } }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == PlaybackWidgetState.ACTION_WIDGET_UPDATE) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, PlayerWidgetProvider::class.java))
            launchAsync(TAG, "Updating the widget") { ids.forEach { refresh(context, mgr, it) } }
        }
    }

    /** Reads the state and the command key from disk, so not for the main thread. */
    private fun refresh(context: Context, mgr: AppWidgetManager, widgetId: Int) {
        val state = PlaybackWidgetState.read(context)
        val artUrl = state.artUrl?.takeIf { state.hasEpisode && it.isNotEmpty() }
        val known = artUrl?.let(WidgetArtwork::cached)
        val views = buildViews(context, state)
        if (known != null) views.setImageViewBitmap(R.id.widget_artwork, known)
        mgr.updateAppWidget(widgetId, views)
        if (artUrl == null || known != null) return

        // Fetched once per picture. Only the picture is set then: a whole update that arrives late would put back the play
        // button of a moment ago.
        val picture = WidgetArtwork.load(artUrl, timeoutMs = 5_000) ?: return
        if (PlaybackWidgetState.read(context).artUrl != artUrl) return   // another episode by now
        mgr.partiallyUpdateAppWidget(widgetId, RemoteViews(context.packageName, R.layout.widget_player).apply {
            setImageViewBitmap(R.id.widget_artwork, picture)
        })
    }

    private fun buildViews(context: Context, state: PlaybackWidgetState.State): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_player)
        val colours = ShownColours.read(context)
        views.setInt(R.id.widget_background, "setColorFilter", colours.widget)
        views.setTextColor(R.id.widget_feed_title, colours.widgetMuted)

        views.setTextViewText(
            R.id.widget_episode_title,
            if (state.hasEpisode) state.episodeTitle.orEmpty()
            else context.getString(R.string.widget_no_episode)
        )
        views.setTextViewText(R.id.widget_feed_title, state.feedTitle.orEmpty())

        views.setImageViewResource(
            R.id.widget_play_pause,
            if (state.isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
        )
        // Until the picture is there. Set every time, or that of the episode before would stay
        views.setImageViewResource(R.id.widget_artwork, R.mipmap.ic_launcher)

        views.setOnClickPendingIntent(R.id.widget_play_pause,  playerPi(context, PlaybackService.ACTION_TOGGLE_PLAYBACK))
        views.setOnClickPendingIntent(R.id.widget_skip_back,    playerPi(context, PlaybackService.ACTION_SKIP_BACK))
        views.setOnClickPendingIntent(R.id.widget_skip_forward, playerPi(context, PlaybackService.ACTION_SKIP_FORWARD))

        // Tap title/artwork → open app
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
            val pi = PendingIntent.getActivity(context, 0, launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.widget_artwork, pi)
            views.setOnClickPendingIntent(R.id.widget_episode_title, pi)
        }

        return views
    }

    private fun playerPi(context: Context, action: String): PendingIntent = PlaybackService.pendingIntent(
        context, action.hashCode(), PlaybackService.intent(context, action)
    )
}
