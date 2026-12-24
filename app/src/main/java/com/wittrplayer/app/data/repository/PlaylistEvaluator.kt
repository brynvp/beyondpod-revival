package com.wittrplayer.app.data.repository

import com.google.gson.Gson
import com.wittrplayer.app.data.local.entity.BlockEpisodeOrder
import com.wittrplayer.app.data.local.entity.BlockSource
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeSummary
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
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

/**
 * Decides which episodes are in a smart playlist, and in which order (§7.4). Not used for My Episodes, which is the
 * user's own list.
 *
 * @param feedTitles      feed ID to title
 * @param categoryFeedIds category ID to the feeds in it, whether it is their primary or their secondary category
 * @param randomSeed      the same seed gives a random block the same order
 */
class PlaylistEvaluator(
    private val feedTitles: Map<Long, String>,
    private val categoryFeedIds: Map<Long, Set<Long>>,
    private val randomSeed: Long,
    private val zone: ZoneId = ZoneId.systemDefault()
) {
    fun evaluate(playlist: SmartPlaylistEntity, episodes: List<EpisodeSummary>): List<EpisodeSummary> {
        val matching = when (playlist.ruleMode) {
            PlaylistRuleMode.SEQUENTIAL_BLOCKS -> fromBlocks(PlaylistRules.parseBlocks(playlist.rulesJson), episodes)
            PlaylistRuleMode.FILTER_RULES -> {
                val rules = PlaylistRules.parseRules(playlist.rulesJson)
                if (rules.isEmpty()) emptyList()
                else episodes.filter { matches(it, rules) }.sortedWith(order(playlist.episodeSortOrder))
            }
        }
        val result = if (matching.isEmpty() && playlist.onEmptyAction == OnEmptyAction.FALLBACK_ALL_UNPLAYED) {
            episodes.filter { it.playState == PlayState.NEW }.sortedByDescending { it.pubDate }
        } else matching
        return if (playlist.maxItems > 0) result.take(playlist.maxItems) else result
    }

    // ── Standard mode ─────────────────────────────────────────────────────────

    /** Each block adds its episodes after those of the blocks before it. No episode is used twice. */
    private fun fromBlocks(blocks: List<SmartPlaylistBlock>, episodes: List<EpisodeSummary>): List<EpisodeSummary> {
        val result = LinkedHashMap<Long, EpisodeSummary>()
        for (block in blocks) {
            val feedIds = when (block.source) {
                BlockSource.ALL_FEEDS -> null
                BlockSource.FEED -> setOfNotNull(block.sourceId)
                BlockSource.CATEGORY -> categoryFeedIds[block.sourceId].orEmpty()
            }
            val candidates = episodes.filter {
                it.id !in result && (feedIds == null || it.feedId in feedIds) &&
                    (!block.onlyDownloaded || it.downloadState == DownloadStateEnum.DOWNLOADED)
            }
            val ordered = when (block.order) {
                BlockEpisodeOrder.NEWEST -> candidates.sortedByDescending { it.pubDate }
                BlockEpisodeOrder.OLDEST -> candidates.sortedBy { it.pubDate }
                // By a number that belongs to the episode, so the others keep their place when one comes or goes
                BlockEpisodeOrder.RANDOM -> candidates.associateWith { Random(randomSeed xor it.id).nextLong() }   // once each, not per comparison
                    .entries.sortedBy { it.value }.map { it.key }
            }
            ordered.take(block.count.coerceAtLeast(0)).associateByTo(result) { it.id }
        }
        return result.values.toList()
    }

    // ── Advanced mode ─────────────────────────────────────────────────────────

    /** Left to right, without precedence: "a OR b AND c" is "(a OR b) AND c". */
    private fun matches(episode: EpisodeSummary, rules: List<SmartPlaylistRule>): Boolean =
        rules.drop(1).fold(matches(episode, rules.first())) { result, rule ->
            when (rule.logicalConnector) {
                LogicalConnector.AND -> result && matches(episode, rule)
                LogicalConnector.OR  -> result || matches(episode, rule)
            }
        }

    /** A rule that is not complete, or has an operator its field does not know, matches nothing. */
    private fun matches(episode: EpisodeSummary, rule: SmartPlaylistRule): Boolean {
        if (!rule.isValid()) return false
        val value = rule.value.trim()
        return when (rule.field) {
            RuleField.PLAY_STATE        -> rule.compare(episode.playState.name == value)
            RuleField.IS_STARRED        -> rule.compare(episode.isStarred == value.toBoolean())
            RuleField.IS_DOWNLOADED     ->
                rule.compare((episode.downloadState == DownloadStateEnum.DOWNLOADED) == value.toBoolean())
            RuleField.IS_PROTECTED      -> rule.compare(episode.isProtected == value.toBoolean())
            RuleField.IS_IN_MY_EPISODES -> rule.compare(episode.isInMyEpisodes == value.toBoolean())
            RuleField.FEED_ID           -> rule.compare(episode.feedId == value.toLong())
            RuleField.CATEGORY_ID       -> rule.compare(episode.feedId in categoryFeedIds[value.toLong()].orEmpty())
            RuleField.FILE_TYPE         ->
                rule.compare(episode.mimeType.startsWith("video", ignoreCase = true) == (value == "video"))
            RuleField.TITLE_CONTAINS    ->
                episode.title.contains(value, ignoreCase = true) == (rule.operator == RuleOperator.CONTAINS)
            RuleField.PUB_DATE          -> rule.compare(day(episode.pubDate), PlaylistRules.parseDate(value)!!)
            RuleField.DURATION          -> rule.compare(episode.duration, value.toLong() * 1000)
            RuleField.PLAYED_FRACTION   -> rule.compare(episode.playedFraction, value.toFloat())
            RuleField.LAST_PLAYED       ->   // never finished is neither before nor after a date
                episode.lastPlayed?.let { rule.compare(day(it), PlaylistRules.parseDate(value)!!) } ?: false
            RuleField.PLAY_COUNT        -> rule.compare(episode.playCount, value.toInt())
        }
    }

    private fun day(epochMs: Long): LocalDate = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()

    private fun SmartPlaylistRule.compare(isEqual: Boolean) = isEqual == (operator == RuleOperator.IS)

    private fun <T : Comparable<T>> SmartPlaylistRule.compare(actual: T, limit: T) = when (operator) {
        RuleOperator.GREATER_THAN, RuleOperator.IS_AFTER -> actual > limit
        RuleOperator.LESS_THAN, RuleOperator.IS_BEFORE   -> actual < limit
        else -> false
    }

    private fun order(sortOrder: EpisodeSortOrder): Comparator<EpisodeSummary> {
        val newestFirst = compareByDescending<EpisodeSummary> { it.pubDate }
        fun feedTitle(episode: EpisodeSummary) = feedTitles[episode.feedId].orEmpty().lowercase()
        return when (sortOrder) {
            // A rule-based playlist has no order of its own (§7.5), so MANUAL falls back to the default
            EpisodeSortOrder.PUB_DATE_DESC, EpisodeSortOrder.MANUAL -> newestFirst
            EpisodeSortOrder.PUB_DATE_ASC       -> compareBy { it.pubDate }
            EpisodeSortOrder.DURATION_DESC      -> compareByDescending<EpisodeSummary> { it.duration }.then(newestFirst)
            EpisodeSortOrder.DURATION_ASC       -> compareBy<EpisodeSummary> { it.duration }.then(newestFirst)
            // The ID keeps the episodes of two feeds with the same title apart
            EpisodeSortOrder.FEED_TITLE_ASC     ->
                compareBy<EpisodeSummary> { feedTitle(it) }.thenBy { it.feedId }.then(newestFirst)
            EpisodeSortOrder.FEED_TITLE_DESC    ->
                compareByDescending<EpisodeSummary> { feedTitle(it) }.thenBy { it.feedId }.then(newestFirst)
            EpisodeSortOrder.TITLE_ASC          -> compareBy<EpisodeSummary> { it.title.lowercase() }.then(newestFirst)
            EpisodeSortOrder.TITLE_DESC         ->
                compareByDescending<EpisodeSummary> { it.title.lowercase() }.then(newestFirst)
            EpisodeSortOrder.DOWNLOAD_DATE_DESC ->
                compareByDescending<EpisodeSummary> { it.downloadedAt ?: 0L }.then(newestFirst)
            EpisodeSortOrder.PLAYED_PORTION_ASC ->
                compareByDescending<EpisodeSummary> { it.playedFraction }.then(newestFirst)
            EpisodeSortOrder.FILE_NAME_ASC      ->
                compareBy<EpisodeSummary> { (it.localFilePath?.substringAfterLast('/') ?: it.title).lowercase() }
                    .then(newestFirst)
            EpisodeSortOrder.LAST_PLAYED_DESC   ->
                compareByDescending<EpisodeSummary> { it.lastPlayed ?: 0L }.then(newestFirst)
            EpisodeSortOrder.PLAY_COUNT_DESC    -> compareByDescending<EpisodeSummary> { it.playCount }.then(newestFirst)
        }
    }
}

/** Reads the rules and blocks stored with a playlist. Anything that cannot be read is left out. */
object PlaylistRules {
    private val gson = Gson()

    // Gson ignores Kotlin's types: a missing or unknown value becomes null, also where that is not allowed.
    @Suppress("SENSELESS_COMPARISON")
    fun parseRules(json: String): List<SmartPlaylistRule> =
        runCatching { gson.fromJson(json, Array<SmartPlaylistRule?>::class.java).toList() }.getOrDefault(emptyList())
            .filterNotNull()
            .filter { it.field != null && it.operator != null && it.value != null }
            .map { if (it.logicalConnector == null) it.copy(logicalConnector = LogicalConnector.AND) else it }

    @Suppress("SENSELESS_COMPARISON")
    fun parseBlocks(json: String): List<SmartPlaylistBlock> =
        runCatching { gson.fromJson(json, Array<SmartPlaylistBlock?>::class.java).toList() }.getOrDefault(emptyList())
            .filterNotNull()
            .filter { it.source != null && it.order != null }

    /** "2026-12-31", or null. */
    fun parseDate(text: String): LocalDate? = runCatching {
        val (year, month, day) = text.trim().split("-").also { require(it.size == 3) }.map { it.toInt() }
        LocalDate.of(year, month, day)
    }.getOrNull()
}

/** The operators that mean something for this field. The first one is the default. */
val RuleField.operators: List<RuleOperator>
    get() = when (this) {
        RuleField.TITLE_CONTAINS -> listOf(RuleOperator.CONTAINS, RuleOperator.DOES_NOT_CONTAIN)
        RuleField.PUB_DATE, RuleField.LAST_PLAYED -> listOf(RuleOperator.IS_AFTER, RuleOperator.IS_BEFORE)
        RuleField.DURATION, RuleField.PLAYED_FRACTION, RuleField.PLAY_COUNT ->
            listOf(RuleOperator.GREATER_THAN, RuleOperator.LESS_THAN)
        else -> listOf(RuleOperator.IS, RuleOperator.IS_NOT)
    }

/** True when the rule can match something: its operator fits the field and its value can be read. */
fun SmartPlaylistRule.isValid(): Boolean = operator in field.operators && when (field) {
    RuleField.PLAY_STATE -> PlayState.entries.any { it.name == value.trim() }
    RuleField.IS_STARRED, RuleField.IS_DOWNLOADED, RuleField.IS_PROTECTED, RuleField.IS_IN_MY_EPISODES ->
        value.trim().lowercase() in listOf("true", "false")
    RuleField.FEED_ID, RuleField.CATEGORY_ID -> value.trim().toLongOrNull() != null
    RuleField.FILE_TYPE -> value.trim() in listOf("audio", "video")
    RuleField.TITLE_CONTAINS -> value.isNotBlank()
    RuleField.PUB_DATE, RuleField.LAST_PLAYED -> PlaylistRules.parseDate(value) != null
    RuleField.PLAY_COUNT -> value.trim().toIntOrNull() != null
    RuleField.DURATION -> value.trim().toLongOrNull()?.let { it in 0..Long.MAX_VALUE / 1000 } == true
    RuleField.PLAYED_FRACTION -> value.trim().toFloatOrNull()?.isFinite() == true
}
