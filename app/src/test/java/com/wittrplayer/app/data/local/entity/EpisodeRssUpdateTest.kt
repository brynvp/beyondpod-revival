package com.wittrplayer.app.data.local.entity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class EpisodeRssUpdateTest {

    private fun columns(type: Class<*>) =
        type.declaredFields.filterNot { it.isSynthetic || java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .map { it.name }.toSet()

    @Test
    fun `a refresh writes RSS columns only, so play, download and user state cannot be overwritten`() {
        val written = setOf(
            "id", "guid", "title", "description", "descriptionLinks", "pubDate", "url", "mimeType", "duration",
            "imageUrl", "author", "chapterUrl", "transcriptUrl", "link", "isArchived"
        )
        assertEquals(written, columns(EpisodeRssUpdate::class.java))
        // Every column must exist on the episode, under the same name
        assertEquals(emptySet<String>(), written - columns(EpisodeEntity::class.java))
    }

    @Test
    fun `the update carries the RSS values under the stored ID and un-archives the episode`() {
        val incoming = EpisodeEntity(
            feedId = 1, guid = "g", title = "Title", description = "Notes", descriptionLinks = "0 1 x", pubDate = 5, url = "u",
            mimeType = "audio/mp4", fileSizeBytes = 6, duration = 7, imageUrl = "i", author = "a",
            chapterUrl = "c", transcriptUrl = "t", link = "l"
        )
        val expected = EpisodeRssUpdate(
            id = 42, guid = "g", title = "Title", description = "Notes", descriptionLinks = "0 1 x", pubDate = 5, url = "u",
            mimeType = "audio/mp4", duration = 7, imageUrl = "i", author = "a",
            chapterUrl = "c", transcriptUrl = "t", link = "l", isArchived = false
        )
        assertEquals(expected, EpisodeRssUpdate.from(42, incoming))
        assertFalse(EpisodeRssUpdate.from(42, incoming.copy(isArchived = true)).isArchived)
    }
}
