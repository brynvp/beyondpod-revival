package com.wittrplayer.app.data.repository

import com.google.gson.Gson
import com.wittrplayer.app.data.local.entity.BlockEpisodeOrder
import com.wittrplayer.app.data.local.entity.BlockSource
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.toSummaries
import com.wittrplayer.app.data.local.entity.EpisodeSortOrder
import com.wittrplayer.app.data.local.entity.LogicalConnector
import com.wittrplayer.app.data.local.entity.OnEmptyAction
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.PlaylistRuleMode
import com.wittrplayer.app.data.local.entity.RuleField
import com.wittrplayer.app.data.local.entity.RuleOperator
import com.wittrplayer.app.data.local.entity.SmartPlaylistBlock
import com.wittrplayer.app.data.local.entity.SmartPlaylistEntity
import com.wittrplayer.app.data.local.entity.SmartPlaylistRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class PlaylistEvaluatorTest {

    private val zone = ZoneId.of("Europe/Amsterdam")

    // Feed 1 "Zulu" is in category 10, feed 2 "alpha" in 10 and 20, feed 3 "Mike" in none
    private val evaluator = evaluator()
    private fun evaluator(seed: Long = 1) = PlaylistEvaluator(
        feedTitles = mapOf(1L to "Zulu", 2L to "alpha", 3L to "Mike"),
        categoryFeedIds = mapOf(10L to setOf(1L, 2L), 20L to setOf(2L)),
        randomSeed = seed, zone = zone
    )

    private fun millis(day: Int, hour: Int = 12) =
        LocalDateTime.of(2026, 12, day, hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun episode(id: Long, feedId: Long, day: Int) = EpisodeEntity(
        id = id, feedId = feedId, guid = "g$id", title = "Episode $id", url = "u$id", pubDate = millis(day)
    )

    /** Published in the order of their IDs, on 1 to 6 December, two in each feed. */
    private val episodes = listOf(
        episode(1, feedId = 1, day = 1), episode(2, feedId = 2, day = 2), episode(3, feedId = 3, day = 3),
        episode(4, feedId = 1, day = 4), episode(5, feedId = 2, day = 5), episode(6, feedId = 3, day = 6)
    )

    private fun rule(field: RuleField, operator: RuleOperator, value: String, connector: LogicalConnector = LogicalConnector.AND) =
        SmartPlaylistRule(field, operator, value, connector)

    private fun advanced(vararg rules: SmartPlaylistRule) = SmartPlaylistEntity(
        name = "P", ruleMode = PlaylistRuleMode.FILTER_RULES, rulesJson = Gson().toJson(rules),
        episodeSortOrder = EpisodeSortOrder.PUB_DATE_ASC
    )

    private fun standard(vararg blocks: SmartPlaylistBlock) =
        SmartPlaylistEntity(name = "P", rulesJson = Gson().toJson(blocks))

    private val everything = advanced(rule(RuleField.DURATION, RuleOperator.LESS_THAN, "999999"))

    private fun ids(playlist: SmartPlaylistEntity, of: List<EpisodeEntity> = episodes, by: PlaylistEvaluator = evaluator) =
        by.evaluate(playlist, of.toSummaries()).map { it.id }

    private fun ids(field: RuleField, operator: RuleOperator, value: String, of: List<EpisodeEntity> = episodes) =
        ids(advanced(rule(field, operator, value)), of)

    // ── Advanced mode ─────────────────────────────────────────────────────────

    @Test
    fun `category rules use primary and secondary categories`() {
        assertEquals(listOf(1L, 2L, 4L, 5L), ids(RuleField.CATEGORY_ID, RuleOperator.IS, "10"))
        assertEquals(listOf(2L, 5L), ids(RuleField.CATEGORY_ID, RuleOperator.IS, "20"))
        assertEquals(listOf(3L, 6L), ids(RuleField.CATEGORY_ID, RuleOperator.IS_NOT, "10"))
        assertEquals("deleted category", emptyList<Long>(), ids(RuleField.CATEGORY_ID, RuleOperator.IS, "99"))
    }

    @Test
    fun `feed rules`() {
        assertEquals(listOf(1L, 4L), ids(RuleField.FEED_ID, RuleOperator.IS, "1"))
        assertEquals(listOf(2L, 3L, 5L, 6L), ids(RuleField.FEED_ID, RuleOperator.IS_NOT, "1"))
    }

    @Test
    fun `state rules`() {
        val (a, b) = episodes
        fun check(field: RuleField, value: String, changed: EpisodeEntity) {
            assertEquals("$field is", listOf(a.id), ids(field, RuleOperator.IS, value, listOf(changed, b)))
            assertEquals("$field is not", listOf(b.id), ids(field, RuleOperator.IS_NOT, value, listOf(changed, b)))
        }
        check(RuleField.PLAY_STATE, "IN_PROGRESS", a.copy(playState = PlayState.IN_PROGRESS))
        check(RuleField.IS_STARRED, "true", a.copy(isStarred = true))
        check(RuleField.IS_DOWNLOADED, "true", a.copy(downloadState = DownloadStateEnum.DOWNLOADED))
        check(RuleField.IS_PROTECTED, "true", a.copy(isProtected = true))
        check(RuleField.IS_IN_MY_EPISODES, "true", a.copy(isInMyEpisodes = true))
        check(RuleField.FILE_TYPE, "video", a.copy(mimeType = "video/mp4"))
    }

    @Test
    fun `title rules ignore case`() {
        assertEquals(listOf(3L), ids(RuleField.TITLE_CONTAINS, RuleOperator.CONTAINS, "EPISODE 3"))
        assertEquals(listOf(1L, 2L, 4L, 5L, 6L), ids(RuleField.TITLE_CONTAINS, RuleOperator.DOES_NOT_CONTAIN, "3"))
    }

    @Test
    fun `duration and played fraction rules`() {
        val list = listOf(
            episodes[0].copy(duration = 600_000, playedFraction = 0.2f), episodes[1].copy(duration = 601_000, playedFraction = 0.8f)
        )
        assertEquals(listOf(2L), ids(RuleField.DURATION, RuleOperator.GREATER_THAN, "600", list))
        assertEquals(listOf(1L), ids(RuleField.DURATION, RuleOperator.LESS_THAN, "601", list))
        assertEquals(listOf(2L), ids(RuleField.PLAYED_FRACTION, RuleOperator.GREATER_THAN, "0.5", list))
        assertEquals(listOf(1L), ids(RuleField.PLAYED_FRACTION, RuleOperator.LESS_THAN, "0.5", list))
    }

    @Test
    fun `last played and play count, in rules and sort orders`() {
        val list = listOf(
            episodes[0].copy(lastPlayed = millis(10), playCount = 1), episodes[1].copy(lastPlayed = millis(12), playCount = 3),
            episodes[2], episodes[3].copy(lastPlayed = millis(11), playCount = 2)
        )
        assertEquals(listOf(2L), ids(RuleField.LAST_PLAYED, RuleOperator.IS_AFTER, "2026-12-11", list))
        assertEquals(listOf(1L), ids(RuleField.LAST_PLAYED, RuleOperator.IS_BEFORE, "2026-12-11", list))
        assertEquals(listOf(2L, 4L), ids(RuleField.PLAY_COUNT, RuleOperator.GREATER_THAN, "1", list))
        assertEquals(listOf(3L), ids(RuleField.PLAY_COUNT, RuleOperator.LESS_THAN, "1", list))
        for (sortOrder in listOf(EpisodeSortOrder.LAST_PLAYED_DESC, EpisodeSortOrder.PLAY_COUNT_DESC)) {
            assertEquals("$sortOrder", listOf(2L, 4L, 1L, 3L), ids(everything.copy(episodeSortOrder = sortOrder), list))
        }
    }

    @Test
    fun `date rules leave out the day itself, in the user's time zone`() {
        val list = listOf(
            episodes[0].copy(pubDate = millis(2, hour = 23)), episodes[1].copy(pubDate = millis(3, hour = 0)),
            episodes[2].copy(pubDate = millis(3, hour = 23)), episodes[3].copy(pubDate = millis(4, hour = 0))
        )
        assertEquals(listOf(1L), ids(RuleField.PUB_DATE, RuleOperator.IS_BEFORE, "2026-12-03", list))
        assertEquals(listOf(4L), ids(RuleField.PUB_DATE, RuleOperator.IS_AFTER, "2026-12-03", list))
    }

    @Test
    fun `rules combine from left to right`() {
        val feed1 = rule(RuleField.FEED_ID, RuleOperator.IS, "1")
        val orFeed2 = rule(RuleField.FEED_ID, RuleOperator.IS, "2", LogicalConnector.OR)
        val from4 = rule(RuleField.PUB_DATE, RuleOperator.IS_AFTER, "2026-12-03")
        assertEquals(listOf(1L, 2L, 4L, 5L), ids(advanced(feed1, orFeed2)))
        assertEquals(listOf(4L, 5L), ids(advanced(feed1, orFeed2, from4)))
        assertEquals(listOf(2L, 4L, 5L), ids(advanced(feed1, from4, orFeed2)))
    }

    @Test
    fun `an incomplete rule or one with a wrong operator matches nothing`() {
        assertEquals(emptyList<Long>(), ids(advanced()))
        for ((field, operator, value) in listOf(
            Triple(RuleField.FEED_ID, RuleOperator.IS_NOT, ""), Triple(RuleField.CATEGORY_ID, RuleOperator.IS_NOT, "x"),
            Triple(RuleField.PUB_DATE, RuleOperator.IS_AFTER, "2026-13-01"), Triple(RuleField.DURATION, RuleOperator.LESS_THAN, "ten"),
            Triple(RuleField.TITLE_CONTAINS, RuleOperator.CONTAINS, " "), Triple(RuleField.IS_STARRED, RuleOperator.GREATER_THAN, "false")
        )) assertEquals("$field $operator '$value'", emptyList<Long>(), ids(field, operator, value))
    }

    @Test
    fun `sort by feed title, then newest first`() {
        assertEquals(listOf(5L, 2L, 6L, 3L, 4L, 1L), ids(everything.copy(episodeSortOrder = EpisodeSortOrder.FEED_TITLE_ASC)))
        assertEquals(listOf(4L, 1L, 6L, 3L, 5L, 2L), ids(everything.copy(episodeSortOrder = EpisodeSortOrder.FEED_TITLE_DESC)))
    }

    @Test
    fun `the other sort orders`() {
        val list = listOf(
            episodes[0].copy(title = "b", duration = 3, downloadedAt = 5, playedFraction = 0.1f, localFilePath = "/1/z.mp3"),
            episodes[1].copy(title = "C", duration = 1, downloadedAt = 9, playedFraction = 0.9f, localFilePath = "/9/A.mp3"),
            episodes[2].copy(title = "a", duration = 2, downloadedAt = null, playedFraction = 0.5f, localFilePath = "/5/k.mp3")
        )
        val expected = mapOf(
            EpisodeSortOrder.PUB_DATE_DESC to listOf(3L, 2L, 1L), EpisodeSortOrder.PUB_DATE_ASC to listOf(1L, 2L, 3L),
            EpisodeSortOrder.DURATION_DESC to listOf(1L, 3L, 2L), EpisodeSortOrder.DURATION_ASC to listOf(2L, 3L, 1L),
            EpisodeSortOrder.TITLE_ASC to listOf(3L, 1L, 2L), EpisodeSortOrder.TITLE_DESC to listOf(2L, 1L, 3L),
            EpisodeSortOrder.DOWNLOAD_DATE_DESC to listOf(2L, 1L, 3L),
            EpisodeSortOrder.PLAYED_PORTION_ASC to listOf(2L, 3L, 1L),
            EpisodeSortOrder.FILE_NAME_ASC to listOf(2L, 3L, 1L), EpisodeSortOrder.MANUAL to listOf(3L, 2L, 1L)
        )
        for ((sortOrder, order) in expected) {
            assertEquals("$sortOrder", order, ids(everything.copy(episodeSortOrder = sortOrder), list))
        }
    }

    // ── Standard mode ─────────────────────────────────────────────────────────

    private val twoOfCategory20 = SmartPlaylistBlock(2, BlockSource.CATEGORY, 20, BlockEpisodeOrder.NEWEST)
    private val twoOldest = SmartPlaylistBlock(2, BlockSource.ALL_FEEDS, null, BlockEpisodeOrder.OLDEST)

    @Test
    fun `blocks follow each other and never repeat an episode`() {
        assertEquals(listOf(5L, 2L, 1L, 3L), ids(standard(twoOfCategory20, twoOldest)))
        assertEquals(listOf(1L, 2L, 5L), ids(standard(twoOldest, twoOfCategory20)))
    }

    @Test
    fun `a block without a chosen feed, or with nothing to add, is skipped`() {
        val noFeed = SmartPlaylistBlock(5, BlockSource.FEED, null, BlockEpisodeOrder.NEWEST)
        val negative = SmartPlaylistBlock(-1, BlockSource.ALL_FEEDS, null, BlockEpisodeOrder.NEWEST)
        val downloads = SmartPlaylistBlock(5, BlockSource.ALL_FEEDS, null, BlockEpisodeOrder.NEWEST, onlyDownloaded = true)
        assertEquals(listOf(1L, 2L), ids(standard(noFeed, negative, downloads, twoOldest)))
    }

    @Test
    fun `a random block keeps its order while the episodes change`() {
        val random = standard(SmartPlaylistBlock(50, BlockSource.ALL_FEEDS, null, BlockEpisodeOrder.RANDOM))
        val many = (1L..50L).map { episode(it, feedId = 1, day = 1) }
        val order = ids(random, many)
        assertNotEquals(many.map { it.id }, order)
        assertEquals(many.map { it.id }.toSet(), order.toSet())
        assertEquals(order - 7L, ids(random, many.filter { it.id != 7L }.map { it.copy(playPosition = 1) }))
        assertNotEquals(order, ids(random, many, evaluator(seed = 2)))
    }

    // ── Both modes ────────────────────────────────────────────────────────────

    @Test
    fun `max items applies in both modes, after sorting`() {
        assertEquals(listOf(5L, 2L, 1L), ids(standard(twoOfCategory20, twoOldest).copy(maxItems = 3)))
        assertEquals(listOf(1L, 2L), ids(everything.copy(maxItems = 2)))
        assertEquals(6, ids(everything.copy(maxItems = 0)).size)
    }

    @Test
    fun `the fallback plays everything unplayed, up to max items`() {
        val list = episodes.map { if (it.id == 6L) it.copy(playState = PlayState.PLAYED) else it }
        for (empty in listOf(standard(), advanced())) {
            assertEquals(emptyList<Long>(), ids(empty, list))
            val fallback = empty.copy(onEmptyAction = OnEmptyAction.FALLBACK_ALL_UNPLAYED)
            assertEquals(listOf(5L, 4L, 3L, 2L, 1L), ids(fallback, list))
            assertEquals(listOf(5L, 4L), ids(fallback.copy(maxItems = 2), list))
        }
    }

    @Test
    fun `stored rules that cannot be read are left out`() {
        val rules = PlaylistRules.parseRules(
            """[{"field":"FEED_ID","operator":"IS","value":"1"},{"field":"NEW_FIELD","operator":"IS","value":"1"},null]"""
        )
        assertEquals(listOf(rule(RuleField.FEED_ID, RuleOperator.IS, "1")), rules)
        assertTrue(PlaylistRules.parseRules("not json").isEmpty() && PlaylistRules.parseBlocks("").isEmpty())
    }
}
