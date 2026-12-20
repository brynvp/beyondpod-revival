package mobi.beyondpod.revival.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import mobi.beyondpod.revival.R
import mobi.beyondpod.revival.service.PlaybackService
import mobi.beyondpod.revival.service.launchAsync
import mobi.beyondpod.revival.service.logErrors

/**
 * AppWidget provider for the 4×1 PlayerWidget.
 *
 * Reads playback state from [PlaybackWidgetState] (SharedPreferences written by
 * [PlaybackService]). Responds to [PlaybackWidgetState.ACTION_WIDGET_UPDATE], which PlaybackService sends on a state
 * change. The buttons go straight to PlaybackService, see [PlaybackService.pendingIntent].
 */
class PlayerWidgetProvider : AppWidgetProvider() {

    companion object {
        private const val TAG = "BP.Widget"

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
        val views = buildViews(context, state)
        mgr.updateAppWidget(widgetId, views)

        // Async artwork load — update again once bitmap is ready
        if (state.hasEpisode && !state.artUrl.isNullOrEmpty()) {
            CoroutineScope(Dispatchers.IO).launch {
                logErrors(TAG, "Showing the widget artwork") {
                    val bmp = WidgetArtwork.load(state.artUrl, timeoutMs = 5_000)
                    if (bmp != null) {
                        views.setImageViewBitmap(R.id.widget_artwork, bmp)
                        mgr.updateAppWidget(widgetId, views)
                    }
                }
            }
        }
    }

    private fun buildViews(context: Context, state: PlaybackWidgetState.State): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_player)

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
        if (!state.hasEpisode || state.artUrl.isNullOrEmpty()) {
            views.setImageViewResource(R.id.widget_artwork, R.mipmap.ic_launcher)
        }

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
