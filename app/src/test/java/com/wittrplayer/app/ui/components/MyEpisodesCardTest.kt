package com.wittrplayer.app.ui.components

import androidx.compose.ui.text.font.FontWeight
import androidx.datastore.preferences.core.preferencesOf
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.QueueSnapshotItemEntity
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.ListArtwork
import com.wittrplayer.app.data.settings.myEpisodesArtwork
import com.wittrplayer.app.ui.screens.myepisodes.movedBy
import com.wittrplayer.app.ui.screens.player.QueueItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What a card of My Episodes says about a download, which picture it shows, and where "Move to top" puts it. */
class MyEpisodesCardTest {

    @Test
    fun theTitle_isOfRegularWeightInMyEpisodesOnly_andOtherwiseTheSame() {
        val list = titleStyle(CardStyle.LIST)
        val mine = titleStyle(CardStyle.MY_EPISODES)
        assertEquals(FontWeight.SemiBold, list.fontWeight)
        assertEquals(FontWeight.Normal, mine.fontWeight)
        assertEquals(list.fontSize, mine.fontSize)
        assertEquals(list.lineHeight, mine.lineHeight)
        assertEquals(list, mine.copy(fontWeight = FontWeight.SemiBold))
    }

    @Test
    fun aDownloadedEpisode_saysNothing_andEveryOtherStateIsNamed() {
        assertNull(exceptionText(ShownDownload.DOWNLOADED, null))
        for (state in ShownDownload.entries - ShownDownload.DOWNLOADED) assertEquals(false, exceptionText(state, null).isNullOrBlank())
        assertEquals("Not downloaded", exceptionText(ShownDownload.AVAILABLE, null))
        assertEquals("Not downloaded", exceptionText(ShownDownload.DELETED, null))
        assertEquals("Waiting to download", exceptionText(ShownDownload.WAITING, null))
        assertEquals("Download failed", exceptionText(ShownDownload.FAILED, null))
    }

    @Test
    fun aRunningDownload_saysHowFarItIs_whenTheSizeIsKnown() {
        assertEquals("Downloading 40%", exceptionText(ShownDownload.RUNNING, 40))
        assertEquals("Downloading 0%", exceptionText(ShownDownload.RUNNING, 0))
        assertEquals("Downloading", exceptionText(ShownDownload.RUNNING, null))
    }

    @Test
    fun theArtwork_isThePodcasts_unlessTheUserChoseTheEpisodes() {
        assertEquals(ListArtwork.PODCAST, preferencesOf().myEpisodesArtwork)
        assertEquals(ListArtwork.EPISODE, preferencesOf(AppSettings.MY_EPISODES_ARTWORK to "EPISODE").myEpisodesArtwork)
        assertEquals(ListArtwork.PODCAST, preferencesOf(AppSettings.MY_EPISODES_ARTWORK to "something else").myEpisodesArtwork)
    }

    @Test
    fun aRowOfUpNext_showsTheChosenPicture_orElseTheOther() {
        val snapshotItem = QueueSnapshotItemEntity(snapshotId = 1, position = 0, episodeId = 1, episodeTitleSnapshot = "", feedTitleSnapshot = "", localFilePathSnapshot = null, episodeUrlSnapshot = "")
        val episode = EpisodeEntity(id = 1, feedId = 1, guid = "g", title = "t", url = "https://example.com/1.mp3", imageUrl = "episode")
        val both = QueueItem(snapshotItem, episode, "episode", "podcast")
        assertEquals("podcast", both.picture(ListArtwork.PODCAST))
        assertEquals("episode", both.picture(ListArtwork.EPISODE))
        assertEquals("episode", QueueItem(snapshotItem, episode, "episode", null).picture(ListArtwork.PODCAST))
        assertEquals("podcast", QueueItem(snapshotItem, episode.copy(imageUrl = null), "podcast", "podcast").picture(ListArtwork.EPISODE))
    }

    @Test
    fun moveToTop_putsACardFirst_andKeepsTheOrderOfTheOthers() {
        val ids = listOf(1L, 2L, 3L, 4L)
        assertEquals(listOf(3L, 1L, 2L, 4L), movedBy(ids, 3L, -ids.indexOf(3L)))
        assertEquals(listOf(4L, 1L, 2L, 3L), movedBy(ids, 4L, -ids.indexOf(4L)))
        assertNull(movedBy(ids, 1L, 0))
    }
}
