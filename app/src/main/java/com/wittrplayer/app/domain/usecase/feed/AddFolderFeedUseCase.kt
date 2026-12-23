package com.wittrplayer.app.domain.usecase.feed

import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.FeedRepository
import javax.inject.Inject

/** Create a virtual folder feed from a SAF content:// tree URI and display name. */
class AddFolderFeedUseCase @Inject constructor(
    private val feedRepository: FeedRepository
) {
    suspend operator fun invoke(folderUri: String, displayName: String): Result<FeedEntity> =
        feedRepository.addFolderFeed(folderUri, displayName)
}
