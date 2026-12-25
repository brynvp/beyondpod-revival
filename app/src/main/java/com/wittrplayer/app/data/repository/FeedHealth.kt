package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.FeedProblem
import com.wittrplayer.app.data.network.FeedHttpException
import com.wittrplayer.app.data.network.FeedMovedElsewhereException
import com.wittrplayer.app.data.network.FeedUnreachableException
import com.wittrplayer.app.data.network.Lookup
import com.wittrplayer.app.data.network.NotAFeedException
import com.wittrplayer.app.data.parser.ParsedEpisode
import com.wittrplayer.app.service.FailureReasons
import java.io.InterruptedIOException
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/**
 * What to store about a feed after an update that failed.
 *
 * @param error the reason of this attempt. Next to a [problem] only when it adds something
 */
data class FeedFailure(val problem: FeedProblem?, val failingSince: Long?, val problemCheckedAt: Long?, val error: String?)

/**
 * Decides what the app may say about a podcast that gives trouble, and how often it still looks. Pure Kotlin, so the rules can
 * be unit tested. Nothing here ever leads to unsubscribing, deleting or another address: that is up to the user.
 */
object FeedHealth {

    private const val DAY_MS = 86_400_000L

    /** A podcast that used to work can be back in a few days, so "not found" and "refused" wait this long. */
    private const val CONFIRM_AFTER_MS = 7 * DAY_MS
    private const val CHECK_EVERY_MS = 7 * DAY_MS

    /** Problems that an update every few hours does not solve. */
    private val CHECKED_WEEKLY = setOf(FeedProblem.CLOSED, FeedProblem.NOT_FOUND, FeedProblem.MOVED, FeedProblem.REFUSED)

    /** The problem that [error] points to, or null when it can pass or says too little. */
    fun problemOf(error: Throwable, hasInternet: Boolean): FeedProblem? = when {
        // The sign-in page of a hotel's Wi-Fi answers for every server
        !hasInternet -> null
        error is FeedHttpException -> when (error.code) {
            410      -> FeedProblem.CLOSED
            404      -> FeedProblem.NOT_FOUND
            401, 403 -> FeedProblem.REFUSED
            else     -> null
        }
        error is FeedMovedElsewhereException -> FeedProblem.MOVED
        error is NotAFeedException && error.isWebPage -> FeedProblem.NOT_FOUND
        error is FeedUnreachableException && error.lookup == Lookup.NOT_FOUND && error.cause !is InterruptedIOException -> FeedProblem.NOT_FOUND
        else -> null
    }

    /**
     * @param reason the usual text for [error]
     * @param isByHand the user refreshed this one podcast, and wants to know now
     */
    fun afterFailure(feed: FeedEntity, error: Throwable, reason: String, hasInternet: Boolean, isByHand: Boolean, now: Long): FeedFailure {
        val found = problemOf(error, hasInternet)
            ?: return FeedFailure(feed.problem, feed.failingSince, feed.problemCheckedAt, reason)
        val since = feed.failingSince ?: now
        val isCertain = found == FeedProblem.CLOSED || feed.lastUpdated == 0L || isByHand || now - since >= CONFIRM_AFTER_MS ||
            feed.problem in CHECKED_WEEKLY
        return if (isCertain) FeedFailure(found, since, now, reason.takeIf { FailureReasons.hostIn(it) != null })
        else FeedFailure(feed.problem, since, feed.problemCheckedAt, reason)
    }

    /** What an update that worked says about the podcast. */
    fun afterSuccess(episodes: List<ParsedEpisode>): FeedProblem? = FeedProblem.NO_EPISODES.takeIf { episodes.none(::isPlayable) }

    /** Some feeds attach pictures or documents. A missing or odd type gets the benefit of the doubt. */
    private fun isPlayable(episode: ParsedEpisode): Boolean =
        listOf("image/", "text/", "application/pdf", "application/epub").none { episode.mimeType.startsWith(it, ignoreCase = true) }

    /** False for a podcast with a certain problem that was looked at in the last week. A refresh by the user does not ask this. */
    fun isDue(feed: FeedEntity, now: Long): Boolean {
        val checkedAt = feed.problemCheckedAt
        return feed.problem !in CHECKED_WEEKLY || checkedAt == null || now - checkedAt !in 0 until CHECK_EVERY_MS
    }

    /** Everything there is to say about the trouble with [feed], or null. Every screen shows this text. */
    fun describe(feed: FeedEntity): String? {
        val problem = feed.problem
        val error = feed.lastUpdateError
        return when {
            feed.isVirtualFeed -> error   // a sentence of its own, see FolderUnavailableException
            problem == null && error == null -> null
            problem == null -> FailureReasons.sentence("This podcast could not be ${if (feed.lastUpdated == 0L) "loaded" else "updated"}", error!!)
            error == null   -> problem.text
            problem == FeedProblem.NOT_FOUND && FailureReasons.hostIn(error) != null && !FailureReasons.isBlocked(error) -> "${problem.text} $error"
            else            -> "${problem.text} " + FailureReasons.sentence("The last check did not work", error)
        }
    }

    /** The same in a few words, for the list. A podcast that the user stopped says that instead: they have dealt with it. */
    fun label(feed: FeedEntity): String? = "Updates stopped".takeIf { feed.isUpdateStopped } ?: feed.problem?.label
        ?: "Folder not available".takeIf { feed.isVirtualFeed && feed.lastUpdateError != null }
        ?: (if (feed.lastUpdated == 0L) "Not loaded" else "Not updated")
            .takeIf { feed.lastUpdateError != null && (feed.lastUpdateFailed || feed.lastUpdated == 0L) }

    /** "Last episode: March 2021" for a podcast that works and has been silent for more than a year. That is no problem. */
    fun lastEpisodeNote(feed: FeedEntity, newestEpisode: Long?, now: Long, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String? {
        if (feed.isVirtualFeed || feed.lastUpdated == 0L || describe(feed) != null || newestEpisode == null || newestEpisode <= 0L) return null
        val yearAgo = Instant.ofEpochMilli(now).atZone(zone).minusYears(1).toInstant().toEpochMilli()
        if (newestEpisode >= yearAgo) return null
        val month = SimpleDateFormat("MMMM yyyy", locale).apply { timeZone = java.util.TimeZone.getTimeZone(zone) }
        return "Last episode: ${month.format(Date(newestEpisode))}"
    }
}
