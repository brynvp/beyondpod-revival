package com.wittrplayer.app.domain.usecase.feed

import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.data.repository.FolderScan
import javax.inject.Inject

/** Compares a folder feed with the files that are in its folder now. */
class ScanFolderFeedUseCase @Inject constructor(
    private val feedRepository: FeedRepository
) {
    suspend operator fun invoke(feedId: Long, readTagsAgain: Boolean = false): Result<FolderScan> =
        feedRepository.scanFolderFeed(feedId, readTagsAgain)
}
