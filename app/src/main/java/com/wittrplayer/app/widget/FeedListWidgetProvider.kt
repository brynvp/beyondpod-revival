package com.wittrplayer.app.widget

import com.wittrplayer.app.MainActivity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.wittrplayer.app.ui.theme.ShownColours
import com.wittrplayer.app.service.launchAsync
import com.wittrplayer.app.R

/**
 * AppWidget provider for the scrollable FeedListWidget (4×3 default size).
 *
 * The list is populated by [FeedListWidgetFactory] via [FeedListWidgetService].
 * Updates every hour or on explicit [ACTION_FEED_LIST_UPDATE] broadcast.
 */
class FeedListWidgetProvider : AppWidgetProvider() {

    companion object {
        /** What a tap on a row starts, before the row adds its episode ([MainActivity.episodeFillIn]). */
        fun rowIntent(context: Context): Intent = MainActivity.intent(context)

        const val ACTION_FEED_LIST_UPDATE = "com.wittrplayer.app.ACTION_FEED_LIST_UPDATE"
        private const val TAG = "WP.Widget"

        /** Draws every list widget again, rows included: its colours changed. */
        fun redraw(context: Context) {
            val ids = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, FeedListWidgetProvider::class.java))
            if (ids.isEmpty()) return
            context.sendBroadcast(
                Intent(context, FeedListWidgetProvider::class.java).setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            )
        }

        /** Triggers an update of all FeedListWidget instances (e.g., after a feed refresh). */
        fun notifyUpdate(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, FeedListWidgetProvider::class.java))
            if (ids.isEmpty()) return
            mgr.notifyAppWidgetViewDataChanged(ids, R.id.widget_episode_list)
        }
    }

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        // The colours are in a file
        launchAsync(TAG, "Updating the list widget") {
            ids.forEach { update(context, mgr, it) }
            // Setting the same list again loads nothing new
            mgr.notifyAppWidgetViewDataChanged(ids, R.id.widget_episode_list)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_FEED_LIST_UPDATE) {
            val mgr = AppWidgetManager.getInstance(context)
            mgr.notifyAppWidgetViewDataChanged(
                mgr.getAppWidgetIds(ComponentName(context, FeedListWidgetProvider::class.java)),
                R.id.widget_episode_list
            )
        }
    }

    private fun update(context: Context, mgr: AppWidgetManager, widgetId: Int) {
        val views = RemoteViews(context.packageName, R.layout.widget_feed_list)
        val colours = ShownColours.read(context)
        views.setInt(R.id.widget_background, "setColorFilter", colours.widget)
        views.setTextColor(R.id.widget_heading, colours.widgetAccent)
        views.setTextColor(R.id.widget_empty, colours.widgetMuted)

        // Wire ListView to RemoteViewsService
        val serviceIntent = Intent(context, FeedListWidgetService::class.java)
        views.setRemoteAdapter(R.id.widget_episode_list, serviceIntent)
        views.setEmptyView(R.id.widget_episode_list, R.id.widget_empty)

        // A tap on a row opens that episode. Each row adds its number to this intent, which Android only allows when the
        // intent can still change. It names this app's own activity, so nothing else can be put in its place.
        val template = PendingIntent.getActivity(context, 0, rowIntent(context), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        views.setPendingIntentTemplate(R.id.widget_episode_list, template)

        mgr.updateAppWidget(widgetId, views)
    }
}
