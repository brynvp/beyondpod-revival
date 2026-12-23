package com.wittrplayer.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import com.wittrplayer.app.data.local.entity.DOWNLOAD_CANCELLED
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.repository.DownloadTestBed
import com.wittrplayer.app.ui.screens.myepisodes.WhatToPlayRow
import org.junit.After
import org.junit.Rule
import org.junit.Test

/** Each row shows one download state, in one place. Two places once gave one download two spinners. */
class DownloadIndicatorTest {

    @get:Rule val compose = createComposeRule()

    private val bed = DownloadTestBed()

    @After
    fun close() = bed.close()

    private val base = EpisodeEntity(id = 1, feedId = 1, guid = "g", title = "Title", description = "Notes", url = "https://example.com/1.mp3",
        duration = 60_000, isStarred = true, isProtected = true)

    /** Every state, with whether the system waits with the download. */
    private val states = DownloadStateEnum.entries.flatMap { state ->
        listOf(base.copy(downloadState = state), base.copy(downloadState = state, downloadId = 5))
    }.flatMap { listOf(it to false, it to true) } +
        (base.copy(downloadState = DownloadStateEnum.FAILED, downloadError = DOWNLOAD_CANCELLED) to false)

    private fun check(isOwnFile: Boolean, row: @androidx.compose.runtime.Composable (EpisodeEntity, EpisodeActions) -> Unit) {
        val viewModel = EpisodeActionsViewModel(bed.episodeRepository, bed.downloads, bed.feeds)
        var shown by mutableStateOf(states.first())
        fun actions(isWaiting: Boolean) = EpisodeActions(
            viewModel, bed.context, if (isOwnFile) setOf(1L) else emptySet(), if (isWaiting) setOf(1L) else emptySet()
        ) {}
        compose.setContent { Column { row(shown.first, actions(shown.second)) } }

        val isIndicator = hasTestTag(DOWNLOAD_INDICATOR_TAG)
        val mentionsDownload = SemanticsMatcher("mentions the download") { node ->
            val words = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            words.any { word -> listOf("download", "retry", "stream", "waiting", "removed").any { word.contains(it, ignoreCase = true) } }
        }
        for (state in states) {
            compose.runOnIdle { shown = state }
            val spins = ShownDownload.of(state.first, isOwnFile, state.second) == ShownDownload.RUNNING
            compose.onAllNodes(isIndicator, useUnmergedTree = true).assertCountEquals(1)
            compose.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate), useUnmergedTree = true)
                .assertCountEquals(if (spins) 1 else 0)
            compose.onAllNodes(mentionsDownload.and(isIndicator.not()).and(hasAnyAncestor(isIndicator).not()), useUnmergedTree = true)
                .assertCountEquals(0)
        }
    }

    @Test
    fun aRowInAList_showsOneState() = check(isOwnFile = false) { episode, actions -> EpisodeListItem(episode, {}, actions) }

    @Test
    fun aRowOfAFolderFeed_showsOneState() = check(isOwnFile = true) { episode, actions -> EpisodeListItem(episode, {}, actions) }

    @Test
    fun aRowInMyEpisodes_showsOneState() =
        check(isOwnFile = false) { episode, actions -> WhatToPlayRow(episode, "Feed", null, {}, actions, {}, Modifier) }
}
