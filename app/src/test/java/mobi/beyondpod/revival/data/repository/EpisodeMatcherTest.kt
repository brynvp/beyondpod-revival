package mobi.beyondpod.revival.data.repository

import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.EpisodeIdentity
import org.junit.Assert.assertEquals
import org.junit.Test

class EpisodeMatcherTest {

    private val hour = 3_600_000L
    private val day = 24 * hour
    private val now = 1_000 * day
    private val minute = 60_000L

    private fun stored(
        id: Long, guid: String = "guid-$id", url: String = "https://old.example.com/$id.mp3",
        title: String = "Title $id", duration: Long = 30 * minute, pubDate: Long = now - id * day
    ) = EpisodeIdentity(id, guid, url, title, duration, pubDate)

    private fun item(
        guid: String, url: String = "https://new.example.com/$guid.mp3", title: String = "Title $guid",
        duration: Long = 30 * minute, pubDate: Long = now
    ) = EpisodeEntity(feedId = 1, guid = guid, url = url, title = title, duration = duration, pubDate = pubDate)

    private fun match(incoming: EpisodeEntity, vararg stored: EpisodeIdentity) =
        EpisodeMatcher.match(listOf(incoming), stored.toList()).single()

    // ── The order: GUID, URL, title plus duration ─────────────────────────────

    @Test
    fun `the GUID matches even when everything else changed`() {
        val incoming = item("guid-1", title = "Renamed", duration = 5 * minute, pubDate = now)
        assertEquals(1L, match(incoming, stored(1), stored(2)))
    }

    @Test
    fun `an episode older than 180 days still matches`() {
        assertEquals(1L, match(item("guid-1"), stored(1, pubDate = now - 900 * day)))
    }

    @Test
    fun `the GUID wins over the URL`() {
        assertEquals(1L, match(item("guid-1", url = stored(2).url), stored(2), stored(1)))
    }

    @Test
    fun `the URL matches when the GUID changed`() {
        assertEquals(1L, match(item("other", url = stored(1).url, title = "Renamed"), stored(1), stored(2)))
    }

    @Test
    fun `the URL wins over title and duration`() {
        val incoming = item("other", url = stored(2).url, title = stored(1).title)
        assertEquals(2L, match(incoming, stored(1), stored(2)))
    }

    @Test
    fun `title and duration match when GUID and URL both changed`() {
        assertEquals(1L, match(item("other", title = "Title 1"), stored(1), stored(2)))
        assertEquals(1L, match(item("other", title = "Title 1", duration = 30 * minute + 4_999), stored(1)))
    }

    @Test
    fun `title alone or duration alone is not a match`() {
        assertEquals(null, match(item("other", title = "Title 1", duration = 30 * minute + 5_000), stored(1)))
        assertEquals(null, match(item("other", title = "Something else"), stored(1)))
    }

    @Test
    fun `an unknown duration never matches`() {
        assertEquals(null, match(item("other", title = "Title 1", duration = 0), stored(1, duration = 0)))
        assertEquals(null, match(item("other", title = "Title 1", duration = 1_000), stored(1, duration = 0)))
    }

    // ── Titles ────────────────────────────────────────────────────────────────

    @Test
    fun `titles are compared without case, spacing, entities and a leading episode number`() {
        val old = stored(1, title = "Rock & Roll  History")
        for (title in listOf(
            "rock & roll history", " Rock &amp; Roll\u00A0History ", "#123 Rock & Roll History",
            "EP123 Rock & Roll History", "Ep. 123 — Rock & Roll History", "Episode 123: Rock & Roll History"
        )) assertEquals(title, 1L, match(item("other", title = title), old))
    }

    @Test
    fun `different episode numbers are different episodes`() {
        assertEquals(null, match(item("other", title = "Ep. 13: Headlines"), stored(1, title = "Ep. 12: Headlines")))
        assertEquals(1L, match(item("other", title = "#012 Headlines"), stored(1, title = "Ep. 12: Headlines")))
        assertEquals(null, match(item("other", title = "Episode 13"), stored(1, title = "Episode 12")))
    }

    @Test
    fun `a new episode of a show that reuses its title is not an old one`() {
        // The RSS lists the newest two. Episode 3 has just dropped out of it.
        val old = (1L..3L).map { stored(it, title = "Daily News") }
        val rss = listOf(
            item("new", title = "Daily News", pubDate = now),
            item("guid-1", title = "Daily News", pubDate = now - day)
        )
        assertEquals(listOf(null, 1L), EpisodeMatcher.match(rss, old))
    }

    @Test
    fun `a reused title still matches the episode published at the same time`() {
        val old = (1L..3L).map { stored(it, title = "Daily News") }
        val moved = old.map { item("moved-${it.id}", title = "Daily News", pubDate = it.pubDate + hour) }
        assertEquals(listOf(1L, 2L, 3L), EpisodeMatcher.match(moved, old))
    }

    // ── Whole feeds ───────────────────────────────────────────────────────────

    @Test
    fun `a weak match never takes an episode that is still in the RSS`() {
        val rss = listOf(item("bonus", title = "Title 1"), item("guid-1", title = "Title 1"))
        assertEquals(listOf(null, 1L), EpisodeMatcher.match(rss, listOf(stored(1))))
    }

    @Test
    fun `a stored episode is matched only once`() {
        val rss = listOf(item("a", url = stored(1).url), item("guid-1"))
        assertEquals(listOf(null, 1L), EpisodeMatcher.match(rss, listOf(stored(1))))
    }

    @Test
    fun `an item the RSS lists twice is kept once`() {
        val rss = listOf(item("a", url = "u1"), item("a", url = "u2"), item("b", url = "u1"), item("c", url = "u3"))
        assertEquals(listOf("a", "c"), EpisodeMatcher.distinct(rss).map { it.guid })
    }

    @Test
    fun `an empty feed or an empty RSS is fine`() {
        assertEquals(listOf<Long?>(null), EpisodeMatcher.match(listOf(item("a")), emptyList()))
        assertEquals(emptyList<Long?>(), EpisodeMatcher.match(emptyList(), listOf(stored(1))))
    }
}
