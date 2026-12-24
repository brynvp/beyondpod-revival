package com.wittrplayer.app.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.local.dao.ImportDao
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.FeedProblem
import com.wittrplayer.app.data.local.entity.ImportItemEntity
import com.wittrplayer.app.data.local.entity.ImportOutcome
import com.wittrplayer.app.data.settings.AppSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** Whether the user has dealt with the result of the last import. */
enum class ImportNotice { NEW, SEEN, CLOSED }

/**
 * The last import, from the database. So it follows every podcast as it loads, also after the app was closed, and it can be
 * opened again after the user closed it.
 */
@Singleton
class ImportStatus @Inject constructor(importDao: ImportDao, feedDao: FeedDao, private val dataStore: DataStore<Preferences>) {

    /** Null when there never was an import. */
    val progress: Flow<ImportProgress?> = combine(importDao.getItems(), feedDao.getAllFeeds()) { items, feeds ->
        if (items.isEmpty()) null else ImportProgress.of(items, feeds)
    }.distinctUntilChanged()

    val notice: Flow<ImportNotice> = dataStore.data
        .map { prefs -> ImportNotice.entries.firstOrNull { it.name == prefs[AppSettings.IMPORT_NOTICE] } ?: ImportNotice.NEW }
        .distinctUntilChanged()

    suspend fun set(notice: ImportNotice) { dataStore.edit { it[AppSettings.IMPORT_NOTICE] = notice.name } }

    /** The user has the finished summary on screen. */
    suspend fun markSeen() {
        dataStore.edit { if (it[AppSettings.IMPORT_NOTICE] != ImportNotice.CLOSED.name) it[AppSettings.IMPORT_NOTICE] = ImportNotice.SEEN.name }
    }
}

/**
 * How the podcasts of an import are doing. Each one in the file counts exactly once.
 *
 * @param pending not fetched yet
 * @param merged a sentence for each podcast that was there twice
 * @param known in the list before the import
 * @param placed how many of those had no category, and got the one of the file
 * @param noAddress the names of those that the file gives no web address for
 * @param removed the user has unsubscribed since
 * @param moved how many have a new address. Those are counted under one of the others too
 */
data class ImportProgress(
    val total: Int, val pending: Int, val ready: Int, val empty: List<Problem>, val attention: List<Problem>,
    val merged: List<String>, val known: Int, val noAddress: List<String>, val removed: Int, val moved: Int, val placed: Int = 0
) {
    /** @param feed the podcast as it is now */
    data class Problem(val feed: FeedEntity, val reason: String)

    val isFinished: Boolean get() = pending == 0
    val problems: List<Problem> get() = attention + empty

    /** The total, and what the counts do not say by themselves. */
    val notes: List<String>
        get() = buildList {
            add(
                when {
                    known == total -> "All podcasts in this file are already in your list."
                    total == 1     -> "There was 1 podcast in the file."
                    else           -> "There were $total podcasts in the file."
                }
            )
            if (placed == 1) add("1 podcast was moved into a category.")
            if (placed > 1) add("$placed podcasts were moved into a category.")
            if (moved == 1) add("1 podcast has moved. Its new address was saved.")
            if (moved > 1) add("$moved podcasts have moved. Their new addresses were saved.")
            addAll(merged)
            if (noAddress.isNotEmpty()) add("The file has no web address for ${noAddress.joinToString { "“$it”" }}.")
        }

    /** For example "34 ready, 2 with no episodes, 4 need attention". The numbers add up to [total]. */
    val counts: String
        get() = listOf(
            pending to "still loading", ready to "ready", empty.size to "with no episodes",
            attention.size to if (attention.size == 1) "needs attention" else "need attention",
            merged.size to if (merged.size == 1) "duplicate" else "duplicates",
            known to "already in your list", noAddress.size to "without a web address in the file", removed to "removed"
        ).filter { it.first > 0 }.joinToString { "${it.first} ${it.second}" }

    companion object {
        private const val NOT_LOADED = "This podcast has not been loaded yet."

        fun of(items: List<ImportItemEntity>, feeds: List<FeedEntity>): ImportProgress {
            val byId = feeds.associateBy { it.id }
            val new = items.filter { it.outcome == ImportOutcome.NEW }
            val present = new.mapNotNull { byId[it.feedId] }
            val problems = present.mapNotNull { feed ->
                // Trouble with an update of a podcast that has loaded is for its own screen
                if (feed.problem == null && feed.lastUpdated > 0L) null else (FeedHealth.describe(feed) ?: NOT_LOADED.takeIf { feed.isUpdateStopped })?.let { Problem(feed, if (feed.isUpdateStopped) "$it Its updates are stopped." else it) }
            }.sortedBy { it.feed.title.lowercase() }
            val (empty, attention) = problems.partition { it.feed.problem == FeedProblem.NO_EPISODES }
            val pending = present.count { it.lastUpdated == 0L && !it.isUpdateStopped && FeedHealth.describe(it) == null }
            return ImportProgress(
                total     = items.size,
                pending   = pending,
                ready     = present.size - pending - problems.size,
                empty     = empty,
                attention = attention,
                merged    = items.filter { it.outcome == ImportOutcome.MERGED }.map { sameAs(it, items, byId[it.feedId]) },
                known     = items.count { it.outcome == ImportOutcome.KNOWN || it.outcome == ImportOutcome.PLACED },
                noAddress = items.filter { it.outcome == ImportOutcome.NO_ADDRESS }.map { it.title },
                removed   = new.size - present.size,
                moved     = items.count { it.hasMoved && it.outcome != ImportOutcome.MERGED && it.feedId in byId },
                placed    = items.count { it.outcome == ImportOutcome.PLACED }
            )
        }

        private fun sameAs(item: ImportItemEntity, items: List<ImportItemEntity>, feed: FeedEntity?): String {
            val names = listOf(item.title) + items.filter { it.feedId == item.feedId && it !== item }.map { it.title }
            val now = feed?.title
            return when {
                names.distinct().size > 1 -> "${names.distinct().joinToString(" and ") { "“$it”" }} are the same podcast" +
                    if (now == null) "." else ", so it is in your list once, as “$now”."
                now == null || now == item.title -> "“${item.title}” was there twice, and is in your list once."
                else -> "“${item.title}” is in your list as “$now”."
            }
        }
    }
}
