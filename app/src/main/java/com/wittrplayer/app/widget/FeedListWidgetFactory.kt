package com.wittrplayer.app.widget

import android.content.Context
import androidx.compose.ui.graphics.toArgb
import android.graphics.Bitmap
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import kotlinx.coroutines.runBlocking
import com.wittrplayer.app.R
import com.wittrplayer.app.data.local.dao.EpisodeDao
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.service.canUseHilt
import com.wittrplayer.app.service.logErrors
import com.wittrplayer.app.ui.theme.EpisodeInProgress
import com.wittrplayer.app.ui.theme.EpisodeNew
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/**
 * Supplies rows for the [FeedListWidgetService] ListView, from the app's one database (see [canUseHilt] for why not
 * by injection).
 *
 * The system calls everything except `onCreate()` on a background thread, so `runBlocking` is fine there.
 */
class FeedListWidgetFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        val episodeDao: EpisodeDao
    }

    private var episodes: List<EpisodeEntity> = emptyList()
    private var isLoaded = false
    private val artCache = mutableMapOf<String, Bitmap?>()

    // ── Factory lifecycle ─────────────────────────────────────────────────────

    /** Runs on the main thread, so the list is loaded by the calls that follow. */
    override fun onCreate() = Unit

    override fun onDataSetChanged() { loadEpisodes() }

    override fun onDestroy() {
        episodes = emptyList()
        artCache.clear()
    }

    // ── List data ─────────────────────────────────────────────────────────────

    override fun getCount(): Int {
        if (!isLoaded) loadEpisodes()
        return episodes.size
    }

    override fun getItemId(position: Int): Long = episodes.getOrNull(position)?.id ?: position.toLong()

    override fun hasStableIds(): Boolean = true

    override fun getViewAt(position: Int): RemoteViews {
        val ep = episodes.getOrNull(position)
            ?: return RemoteViews(context.packageName, R.layout.widget_feed_list_item)

        val views = RemoteViews(context.packageName, R.layout.widget_feed_list_item)

        views.setTextViewText(R.id.widget_item_title, ep.title)
        views.setTextViewText(
            R.id.widget_item_meta,
            formatDate(ep.pubDate) + if (ep.duration > 0) " · ${formatDuration(ep.duration)}" else ""
        )

        // State bar colour
        val barColor = when (ep.playState) {
            PlayState.NEW         -> EpisodeNew.toArgb()
            PlayState.IN_PROGRESS -> EpisodeInProgress.toArgb()
            else                  -> android.graphics.Color.TRANSPARENT
        }
        views.setInt(R.id.widget_item_state_bar, "setBackgroundColor", barColor)

        // Artwork (cached)
        // containsKey: a picture that could not be loaded is not asked for again at every row
        val art = ep.imageUrl?.let { url ->
            if (!artCache.containsKey(url)) artCache[url] = WidgetArtwork.load(url, timeoutMs = 3_000)
            artCache[url]
        }
        if (art != null) {
            views.setImageViewBitmap(R.id.widget_item_artwork, art)
        } else {
            views.setImageViewResource(R.id.widget_item_artwork, R.mipmap.ic_launcher)
        }

        // Fill-in intent carries episode ID so the provider can open the right screen
        // (actual click handling done in FeedListWidgetProvider via setOnClickFillInIntent)
        val fillIn = android.content.Intent().apply {
            putExtra("episode_id", ep.id)
        }
        views.setOnClickFillInIntent(R.id.widget_item_row, fillIn)   // the whole row, not only its picture

        return views
    }

    override fun getLoadingView(): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_feed_list_item)

    override fun getViewTypeCount(): Int = 1

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun loadEpisodes() {
        if (!context.canUseHilt) return
        isLoaded = true
        logErrors("WP.Widget", "Loading the episode list") {
            // Load up to 20 recent NEW or IN_PROGRESS episodes across all feeds
            val episodeDao = EntryPointAccessors.fromApplication(context, Dependencies::class.java).episodeDao
            episodes = runBlocking { episodeDao.getRecentUnplayedForWidget(limit = 20) }
        }
    }

    private fun formatDate(epochMs: Long): String {
        if (epochMs == 0L) return ""
        return SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(epochMs))
    }

    private fun formatDuration(ms: Long): String {
        val h = ms / 3_600_000L
        val m = (ms % 3_600_000L) / 60_000L
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }
}
