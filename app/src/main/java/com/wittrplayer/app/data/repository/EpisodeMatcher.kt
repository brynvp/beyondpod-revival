package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeIdentity
import java.util.Locale
import kotlin.math.abs

/**
 * Finds the stored episode each RSS item belongs to, so a refresh updates the old row and its play history
 * instead of adding a new one (§5.1 Episode Identity Strategy, rule #5).
 *
 * The order is GUID, then enclosure URL, then title plus duration. A GUID that the feed gives to several items with different
 * audio does not count: see [distinct]. The last step of rule #5, the file hash,
 * cannot apply here: an RSS item has no file yet. A hash must never decide on its own in any case, because ads
 * inserted at download time give the same episode different bytes on every download.
 *
 * Pure Kotlin with no Android or database access, so the rules can be unit tested.
 */
object EpisodeMatcher {

    private const val DURATION_TOLERANCE_MS = 5_000L
    private const val SAME_PUBLICATION_MS = 12 * 3_600_000L

    private val ENTITIES = mapOf(
        "&quot;" to "\"", "&apos;" to "'", "&#39;" to "'", "&#039;" to "'", "&lt;" to "<", "&gt;" to ">",
        "&nbsp;" to " ", "&amp;" to "&"
    )
    private val WHITESPACE = Regex("[\\s\\u00A0]+")
    private val EPISODE_NUMBER = Regex("^(?:#|ep(?:isode)?\\b\\.?\\s*#?|ep(?=\\d))\\s*(\\d+)\\s*[-–—:.|]*\\s*")

    /**
     * Removes items the RSS lists twice: two items with one GUID or one URL are the same episode.
     *
     * Unless the feed gives one GUID to items with different audio: a fixed text, or the address of the website, for every
     * episode. Such a GUID identifies nothing, and the podcast would show a single episode. Those items get their audio
     * address as their ID instead (the owner's choice of 2026-12-25). The stored episode is then found by its address, so it
     * keeps what the user did with it, and gets the new ID too.
     */
    fun distinct(incoming: List<EpisodeEntity>): List<EpisodeEntity> {
        val shared = incoming.groupBy { it.guid }.filterValues { items -> items.distinctBy { it.url }.size > 1 }.keys
        val withOwnIds = if (shared.isEmpty()) incoming else incoming.map {
            if (it.guid in shared && it.url.isNotBlank()) it.copy(guid = it.url) else it
        }
        return withOwnIds.distinctBy { it.guid }.distinctBy { it.url }
    }

    /**
     * Returns the ID of the matching [stored] episode for each item of [incoming], or null for a new episode.
     * Both lists belong to one feed, and [incoming] holds every item in the RSS, without duplicates.
     *
     * Each step looks at all items before the next one starts, and a stored episode is matched only once. A weak
     * match can therefore never take a row that belongs to another item still in the RSS.
     */
    fun match(incoming: List<EpisodeEntity>, stored: List<EpisodeIdentity>): List<Long?> {
        val result = arrayOfNulls<Long>(incoming.size)
        val free = stored.associateByTo(LinkedHashMap()) { it.id }

        fun matchBy(find: (EpisodeEntity) -> EpisodeIdentity?) = incoming.forEachIndexed { i, episode ->
            if (result[i] == null) find(episode)?.let { if (free.remove(it.id) != null) result[i] = it.id }
        }

        val byGuid = stored.filter { it.guid.isNotBlank() }.asReversed().associateBy { it.guid }
        matchBy { byGuid[it.guid] }

        val byUrl = free.values.filter { it.url.isNotBlank() }.asReversed().associateBy { it.url }
        matchBy { byUrl[it.url] }

        if (free.isNotEmpty() && result.any { it == null }) {
            val storedByTitle = stored.groupBy { Title.of(it.title).text }
            val incomingTitles = incoming.map { Title.of(it.title) }
            val incomingCount = incomingTitles.groupingBy { it.text }.eachCount()
            matchBy { episode ->
                val title = Title.of(episode.title)
                val sameTitle = storedByTitle[title.text].orEmpty()
                // Daily shows can use one title for every episode. Such a title identifies nothing by itself,
                // so the publish date has to agree too.
                val titleIsShared = sameTitle.size > 1 || (incomingCount[title.text] ?: 0) > 1
                sameTitle
                    .filter { it.id in free && title.text.isNotEmpty() && title.sameNumber(Title.of(it.title)) }
                    .filter { hasSameDuration(episode, it) && (!titleIsShared || hasSameDate(episode, it)) }
                    .minByOrNull { abs(it.pubDate - episode.pubDate) }
            }
        }
        return result.toList()
    }

    private fun hasSameDuration(episode: EpisodeEntity, other: EpisodeIdentity): Boolean =
        episode.duration > 0L && other.duration > 0L &&     // 0 = unknown
            abs(episode.duration - other.duration) < DURATION_TOLERANCE_MS

    private fun hasSameDate(episode: EpisodeEntity, other: EpisodeIdentity): Boolean =
        episode.pubDate > 0L && other.pubDate > 0L && abs(episode.pubDate - other.pubDate) < SAME_PUBLICATION_MS

    /** A title reduced to what publishers rarely change, plus the episode number if it starts with one. */
    private data class Title(val text: String, val number: String?) {

        /** "Ep. 12: News" and "Ep. 13: News" differ. A number added to an old title later is no difference. */
        fun sameNumber(other: Title) = number == null || other.number == null || number == other.number

        companion object {
            fun of(raw: String): Title {
                val decoded = ENTITIES.entries.fold(raw) { text, (entity, char) -> text.replace(entity, char, ignoreCase = true) }
                val plain = decoded.replace(WHITESPACE, " ").trim().lowercase(Locale.ROOT)
                val prefix = EPISODE_NUMBER.find(plain) ?: return Title(plain, null)
                val rest = plain.substring(prefix.range.last + 1)
                // "Episode 12" has nothing left without its number, so it stays whole
                return if (rest.isEmpty()) Title(plain, null)
                       else Title(rest, prefix.groupValues[1].trimStart('0'))
            }
        }
    }
}
