package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.FeedProblem
import com.wittrplayer.app.data.local.entity.FeedProblem.CLOSED
import com.wittrplayer.app.data.local.entity.FeedProblem.NOT_FOUND
import com.wittrplayer.app.data.local.entity.FeedProblem.NO_EPISODES
import com.wittrplayer.app.data.local.entity.FeedProblem.REFUSED
import com.wittrplayer.app.data.network.FeedHttpException
import com.wittrplayer.app.data.network.FeedUnreachableException
import com.wittrplayer.app.data.network.Lookup
import com.wittrplayer.app.data.network.NotAFeedException
import com.wittrplayer.app.data.parser.ParsedEpisode
import com.wittrplayer.app.service.FailureReasons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

class FeedHealthTest {

    private val day = 86_400_000L
    private val start = 1_000 * day
    private val new = FeedEntity(id = 1, url = "https://example.com/feed", title = "Show", createdAt = start)
    private val working = new.copy(lastUpdated = start)

    private val unknownServer = FeedUnreachableException("example.com", Lookup.NOT_FOUND, UnknownHostException())
    private val webPage = NotAFeedException(isWebPage = true)
    private val passing = listOf(408, 418, 429, 500, 502, 503, 504).map(::FeedHttpException) + listOf(
        FeedUnreachableException("example.com", Lookup.BLOCKED, ConnectException()),
        FeedUnreachableException("example.com", Lookup.FOUND, SocketTimeoutException()),
        FeedUnreachableException("example.com", Lookup.FOUND, ConnectException()),
        FeedUnreachableException("example.com", Lookup.NOT_FOUND, SocketTimeoutException()),
        NotAFeedException(isWebPage = false), IOException(), IllegalStateException()
    )

    /** The feed after another failed update. */
    private fun FeedEntity.failed(error: Throwable, day: Int = 0, isByHand: Boolean = false, hasInternet: Boolean = true): FeedEntity {
        val failure = FeedHealth.afterFailure(this, error, FailureReasons.forFeed(error, hasInternet), hasInternet, isByHand, start + day * this@FeedHealthTest.day)
        return copy(problem = failure.problem, failingSince = failure.failingSince, problemCheckedAt = failure.problemCheckedAt, lastUpdateError = failure.error)
    }

    @Test
    fun `every certain answer has its status`() {
        val expected = mapOf(
            FeedHttpException(410) to CLOSED, FeedHttpException(404) to NOT_FOUND, webPage to NOT_FOUND, unknownServer to NOT_FOUND,
            FeedHttpException(401) to REFUSED, FeedHttpException(403) to REFUSED,
            com.wittrplayer.app.data.network.FeedMovedElsewhereException() to com.wittrplayer.app.data.local.entity.FeedProblem.MOVED
        )
        expected.forEach { (error, problem) -> assertEquals("$error", problem, new.failed(error).problem) }
    }

    @Test
    fun `the texts are the agreed ones`() {
        assertEquals("This podcast's feed has been closed by its publisher.", FeedHealth.describe(new.failed(FeedHttpException(410))))
        assertEquals("Can't find this podcast at its address. It may have moved or ended.", FeedHealth.describe(new.failed(FeedHttpException(404))))
        assertEquals("Can't find this podcast at its address. It may have moved or ended.", FeedHealth.describe(new.failed(webPage)))
        assertEquals(
            "Can't find this podcast at its address. It may have moved or ended. " +
                "Can't find example.com. An ad blocker may be blocking it, or the podcast's address may be wrong.",
            FeedHealth.describe(new.failed(unknownServer))
        )
        assertEquals(
            "This podcast's server refused access. It may need a subscription or a new private link.", FeedHealth.describe(new.failed(FeedHttpException(401)))
        )
        assertEquals(
            "This feed has no episodes to play. The podcast may have ended or moved to a subscription service.",
            FeedHealth.describe(working.copy(problem = NO_EPISODES))
        )
    }

    @Test
    fun `trouble that can pass is never called closed or gone, however long it lasts`() {
        for (error in passing) for (feed in listOf(new, working)) for (isByHand in listOf(false, true)) {
            val after = feed.failed(error, day = 0).failed(error, day = 30, isByHand)
            assertNull("$error", after.problem)
            val text = FeedHealth.describe(after)!!
            FeedProblem.entries.forEach { assertFalse(text, it.text in text) }
            assertFalse(FeedRetryPolicy.canSearchForIt(after))
        }
    }

    @Test
    fun `without working internet nothing is certain`() {
        for (error in listOf(FeedHttpException(410), FeedHttpException(404), FeedHttpException(403), webPage, unknownServer))
            assertNull("$error", new.failed(error, isByHand = true, hasInternet = false).problem)
        assertEquals(FailureReasons.NO_CONNECTION, new.failed(webPage, hasInternet = false).lastUpdateError)
    }

    @Test
    fun `a podcast that worked is closed at once, and not found or refused after seven days`() {
        assertEquals(CLOSED, working.failed(FeedHttpException(410)).problem)
        for ((error, problem) in listOf(FeedHttpException(404) to NOT_FOUND, webPage to NOT_FOUND, unknownServer to NOT_FOUND, FeedHttpException(403) to REFUSED)) {
            val first = working.failed(error, day = 1)
            assertNull(first.problem)
            assertTrue(FeedHealth.describe(first)!!.startsWith("This podcast could not be updated"))
            assertNull(first.failed(error, day = 7).problem)
            assertEquals(problem, first.failed(error, day = 8).problem)
            assertEquals("by hand", problem, first.failed(error, day = 2, isByHand = true).problem)
        }
    }

    @Test
    fun `trouble that can pass neither starts nor stops the seven days`() {
        val busy = working.failed(FeedHttpException(503), day = 1)
        assertNull(busy.failed(FeedHttpException(404), day = 9).problem)
        val counted = busy.failed(FeedHttpException(404), day = 9).failed(FeedHttpException(503), day = 12)
        assertEquals(NOT_FOUND, counted.failed(FeedHttpException(404), day = 16).problem)
    }

    @Test
    fun `a certain problem stays when the next check meets other trouble`() {
        val after = working.failed(FeedHttpException(410)).failed(FeedHttpException(503), day = 7)
        assertEquals(CLOSED, after.problem)
        assertEquals("${CLOSED.text} The last check did not work: its server answered with error 503.", FeedHealth.describe(after))
        assertEquals("not a definite answer, so it is looked at again", start, after.problemCheckedAt)
    }

    @Test
    fun `closed, not found and refused are checked once a week`() {
        val hour = 3_600_000L
        for (error in listOf(FeedHttpException(410), FeedHttpException(404), FeedHttpException(401))) {
            val feed = new.failed(error)
            assertFalse(FeedHealth.isDue(feed, start + 4 * hour))
            assertFalse(FeedHealth.isDue(feed, start + 7 * day - 1))
            assertTrue(FeedHealth.isDue(feed, start + 7 * day))
            assertTrue("the clock was set back", FeedHealth.isDue(feed, start - 1))
        }
        assertTrue(FeedHealth.isDue(working.copy(problem = NO_EPISODES), start + 1))
        assertTrue(FeedHealth.isDue(working.failed(FeedHttpException(404)), start + 1))
    }

    @Test
    fun `a feed without audio has no episodes to play`() {
        fun episode(type: String) = ParsedEpisode(url = "https://example.com/1", mimeType = type)
        assertEquals(NO_EPISODES, FeedHealth.afterSuccess(emptyList()))
        assertEquals(NO_EPISODES, FeedHealth.afterSuccess(listOf(episode("image/jpeg"), episode("application/pdf"))))
        for (type in listOf("audio/mpeg", "video/mp4", "", "application/octet-stream")) assertNull(FeedHealth.afterSuccess(listOf(episode("image/png"), episode(type))))
    }

    @Test
    fun `the list has a few words`() {
        assertEquals(listOf("Closed", "Not found", "May have moved", "Access refused", "No episodes"), FeedProblem.entries.map { FeedHealth.label(working.copy(problem = it)) })
        assertNull(FeedHealth.label(working))
        assertNull("the user was only trying", FeedHealth.label(working.copy(lastUpdateError = "x")))
        assertEquals("Not updated", FeedHealth.label(working.copy(lastUpdateError = "x", lastUpdateFailed = true)))
        assertEquals("Not loaded", FeedHealth.label(new.copy(lastUpdateError = "x")))
    }

    @Test
    fun `the last episode is mentioned after a year of silence, and only then`() {
        fun time(date: String) = LocalDate.parse(date).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        fun note(feed: FeedEntity, date: String?) = FeedHealth.lastEpisodeNote(feed, date?.let(::time), time("2026-12-24"), ZoneOffset.UTC, Locale.UK)
        assertEquals("Last episode: March 2021", note(working, "2021-03-05"))
        assertEquals("Last episode: December 2025", note(working, "2025-12-23"))
        assertNull(note(working, "2025-12-24"))
        assertNull(note(working, null))
        assertNull("that says more", note(working.copy(problem = CLOSED), "2021-03-05"))
        assertNull(note(working.copy(isVirtualFeed = true), "2021-03-05"))
    }

    @Test
    fun `the list says that the user stopped the updates, whatever else is wrong`() {
        val stopped = working.copy(autoUpdate = false)
        assertEquals("Updates stopped", FeedHealth.label(stopped))
        assertEquals("Updates stopped", FeedHealth.label(stopped.copy(problem = CLOSED)))
        assertFalse(FeedRetryPolicy.shouldRetry(stopped, SocketTimeoutException(), start))
        assertTrue(FeedRetryPolicy.shouldRetry(working, SocketTimeoutException(), start))
    }
}
