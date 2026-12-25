package com.wittrplayer.app.data.repository

import com.google.gson.Gson
import com.wittrplayer.app.data.local.entity.BlockEpisodeOrder
import com.wittrplayer.app.data.local.entity.BlockSource
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.PlaylistRuleMode
import com.wittrplayer.app.data.local.entity.RuleField
import com.wittrplayer.app.data.local.entity.RuleOperator
import com.wittrplayer.app.data.local.entity.SmartPlaylistBlock
import com.wittrplayer.app.data.local.entity.SmartPlaylistEntity
import com.wittrplayer.app.data.local.entity.SmartPlaylistRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A playlist that names a podcast keeps its rule when that podcast is removed (the owner's choice of 2026-12-25). Without the
 * rule it would become wider: "new episodes of this podcast" would turn into "new episodes" of all of them.
 */
class RemovedPodcastPlaylistTest {

    private val bed = DownloadTestBed()
    private val playlists = PlaylistRepositoryImpl(bed.db.smartPlaylistDao(), bed.episodes, bed.db.feedDao())

    @After
    fun close() = bed.close()

    @Test
    fun aRuleOrBlockForARemovedPodcast_stays_andMatchesNothing() = runBlocking {
        val gone = bed.addFeed(FeedEntity(url = "https://example.com/gone", title = "Gone"))
        val other = bed.addFeed(FeedEntity(url = "https://example.com/other", title = "Other"))
        bed.addEpisode(gone, 1)
        bed.addEpisode(other, 2)
        val byRule = playlists.createPlaylist(SmartPlaylistEntity(
            name = "Rule", ruleMode = PlaylistRuleMode.FILTER_RULES,
            rulesJson = Gson().toJson(listOf(SmartPlaylistRule(RuleField.FEED_ID, RuleOperator.IS, gone.toString()), SmartPlaylistRule(RuleField.PLAY_STATE, RuleOperator.IS, "NEW")))
        ))
        val byBlock = playlists.createPlaylist(SmartPlaylistEntity(
            name = "Block", ruleMode = PlaylistRuleMode.SEQUENTIAL_BLOCKS,
            rulesJson = Gson().toJson(listOf(SmartPlaylistBlock(count = 5, source = BlockSource.FEED, sourceId = gone, order = BlockEpisodeOrder.NEWEST)))
        ))
        suspend fun titles(id: Long) = playlists.evaluateSmartPlaylist(playlists.getPlaylistById(id)!!).first().map { it.title }
        val before = listOf(byRule, byBlock).map { playlists.getPlaylistById(it)!!.rulesJson }
        assertEquals(listOf("Test episode 1"), titles(byRule))
        assertEquals(listOf("Test episode 1"), titles(byBlock))

        bed.feeds.deleteFeed(gone, deleteDownloads = true)

        assertEquals("the rules are as they were", before, listOf(byRule, byBlock).map { playlists.getPlaylistById(it)!!.rulesJson })
        assertEquals("and nothing of another podcast comes in", emptyList<String>(), titles(byRule))
        assertEquals(emptyList<String>(), titles(byBlock))
    }
}
