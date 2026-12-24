package com.wittrplayer.app.domain.usecase.feed

import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.data.repository.OpmlResult
import javax.inject.Inject

/** Parse an OPML document and subscribe to all feeds it contains. */
class ImportOpmlUseCase @Inject constructor(
    private val feedRepository: FeedRepository
) {
    suspend operator fun invoke(opmlContent: String): Result<OpmlResult> =
        feedRepository.importFromOpml(opmlContent)
}
