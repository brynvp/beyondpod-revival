package com.wittrplayer.app.domain.usecase.playlist

import kotlinx.coroutines.flow.Flow
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.SmartPlaylistEntity
import com.wittrplayer.app.data.repository.PlaylistRepository
import javax.inject.Inject

/**
 * Evaluate a SmartPlaylist and return a live Flow of matching episodes.
 *
 * Supports both SEQUENTIAL_BLOCKS ("Standard") and FILTER_RULES ("Advanced") modes.
 * The Flow re-emits automatically when the underlying episode data changes.
 */
class EvaluateSmartPlaylistUseCase @Inject constructor(
    private val playlistRepository: PlaylistRepository
) {
    operator fun invoke(playlist: SmartPlaylistEntity): Flow<List<EpisodeSummary>> =
        playlistRepository.evaluateSmartPlaylist(playlist)
}
