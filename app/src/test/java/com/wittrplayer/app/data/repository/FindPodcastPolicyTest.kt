package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.FeedProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FindPodcastPolicyTest {

    private fun isOffered(problem: FeedProblem?, url: String = "https://example.com/feed.xml") =
        FeedRetryPolicy.canSearchForIt(FeedEntity(id = 1, url = url, title = "Show", problem = problem, lastUpdateError = "its server answered with error 503"))

    @Test
    fun `offered when there is certainly nothing to play, not when access was refused or it can pass`() = assertEquals(
        listOf(FeedProblem.CLOSED, FeedProblem.NOT_FOUND, FeedProblem.MOVED, FeedProblem.NO_EPISODES), (FeedProblem.entries + null).filter { isOffered(it) }
    )

    @Test
    fun `never offered for a private feed`() {
        listOf("https://a.supportingcast.fm/x", "https://access.acast.com/x", "https://user:pw@example.com/feed", "https://example.com/feed?token=1")
            .forEach { assertFalse(it, isOffered(FeedProblem.CLOSED, url = it)) }
    }
}
