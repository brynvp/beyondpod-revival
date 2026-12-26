package com.wittrplayer.app.data.local.entity

import com.wittrplayer.app.data.parser.ParsedEpisode
import com.wittrplayer.app.data.parser.ParsedFeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class FeedRssUpdateTest {

    private val feed = FeedEntity(
        id = 7, url = "https://example.com/feed", title = "Old title", description = "Old description",
        imageUrl = "https://example.com/old.jpg", author = "Old author", website = "https://example.com",
        lastUpdateFailed = true, lastUpdateError = "HTTP 500", problem = FeedProblem.CLOSED, failingSince = 1, problemCheckedAt = 2
    )

    private fun columns(type: Class<*>) =
        type.declaredFields.filterNot { it.isSynthetic || java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .map { it.name }.toSet()

    @Test
    fun `a refresh writes RSS columns only, so category and feed settings cannot be overwritten`() {
        val written = setOf(
            "id", "title", "description", "imageUrl", "author", "website",
            "lastUpdated", "lastUpdateFailed", "lastUpdateError", "problem", "failingSince", "problemCheckedAt", "fundingUrl", "fundingText"
        )
        assertEquals(written, columns(FeedRssUpdate::class.java))
        // Every column must exist on the feed, under the same name
        assertEquals(emptySet<String>(), written - columns(FeedEntity::class.java))
    }

    @Test
    fun `new RSS values replace the old ones and clear the error`() {
        val parsed = ParsedFeed(
            title = "New title", description = "New description", imageUrl = "https://example.com/new.jpg",
            author = "New author", website = "https://example.org", episodes = listOf(ParsedEpisode(url = "https://example.org/1.mp3"))
        )
        val update = FeedRssUpdate.from(feed, parsed, now = 123L)
        assertEquals(
            FeedRssUpdate(
                id = 7, title = "New title", description = "New description",
                imageUrl = "https://example.com/new.jpg", author = "New author", website = "https://example.org",
                lastUpdated = 123L, lastUpdateFailed = false, lastUpdateError = null,
                problem = null, failingSince = null, problemCheckedAt = null, fundingUrl = null, fundingText = null
            ),
            update
        )
    }

    @Test
    fun `values missing from the RSS keep the stored ones`() {
        val update = FeedRssUpdate.from(feed, ParsedFeed(), now = 123L)
        assertEquals("Old title", update.title)
        assertEquals("Old description", update.description)
        assertEquals("https://example.com/old.jpg", update.imageUrl)
        assertEquals("Old author", update.author)
        assertEquals("https://example.com", update.website)
        assertFalse(update.lastUpdateFailed)
        assertNull(update.lastUpdateError)
    }
}
