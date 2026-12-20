package mobi.beyondpod.revival.ui.components

import android.content.Context
import android.content.Intent
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.FeedEntity

/**
 * What "Share" sends: the titles and the web page of the episode, or else the website of the feed. Never the address of
 * the audio file or of the feed itself: those of a private feed hold a personal token, which would give others access.
 */
object ShareEpisode {

    fun text(episode: EpisodeEntity, feed: FeedEntity): String {
        val private = setOf(feed.url, episode.url)
        val link = listOf(episode.link, feed.website).firstOrNull { it != null && isWebPage(it) && it !in private }
        return listOfNotNull("${episode.title} - ${feed.title}", link).joinToString("\n")
    }

    fun start(context: Context, episode: EpisodeEntity, feed: FeedEntity) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, episode.title)
            .putExtra(Intent.EXTRA_TEXT, text(episode, feed))
        context.startActivity(Intent.createChooser(send, null))
    }

    private fun isWebPage(link: String) =
        link.startsWith("https://", ignoreCase = true) || link.startsWith("http://", ignoreCase = true)
}
