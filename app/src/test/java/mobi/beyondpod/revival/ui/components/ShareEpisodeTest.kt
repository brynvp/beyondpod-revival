package mobi.beyondpod.revival.ui.components

import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.FeedEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class ShareEpisodeTest {

    private val feed = FeedEntity(url = "https://feeds.example/rss?auth=SECRET", title = "Feed", website = "https://example.com")
    private val episode = EpisodeEntity(
        feedId = 1, guid = "g", title = "Episode", url = "https://cdn.example/a.mp3?token=SECRET", link = "https://example.com/1"
    )

    @Test
    fun `it shares the page of the episode, or else the website of the feed`() {
        assertEquals("Episode - Feed\nhttps://example.com/1", ShareEpisode.text(episode, feed))
        assertEquals("Episode - Feed\nhttps://example.com", ShareEpisode.text(episode.copy(link = null), feed))
    }

    @Test
    fun `it never shares the address of the audio file or of the feed`() {
        val private = episode.copy(link = episode.url)
        assertEquals("Episode - Feed\nhttps://example.com", ShareEpisode.text(private, feed))
        assertEquals("Episode - Feed", ShareEpisode.text(private, feed.copy(website = feed.url)))
        assertEquals("Episode - Feed", ShareEpisode.text(episode.copy(link = "content://folder/1"), feed.copy(website = "")))
    }
}
