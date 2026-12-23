package com.wittrplayer.app.ui.navigation

import com.wittrplayer.app.ui.screens.about.Licence

/** All top-level navigation destinations in the WittrPlayer nav graph. */
sealed class Screen(val route: String) {
    data object MyEpisodes          : Screen("my_episodes")
    data object AllPublished        : Screen("all_published")
    data object Settings            : Screen("settings")
    data object AddFeed             : Screen("add_feed")
    data object CategoryManagement  : Screen("category_management")
    data object SmartPlaylists      : Screen("smart_playlists")
    data object Queue               : Screen("queue")
    data object Downloads           : Screen("downloads")

    data object FeedEpisodes : Screen("feed_episodes/{feedId}") {
        fun createRoute(feedId: Long) = "feed_episodes/$feedId"
        const val ARG_FEED_ID = "feedId"
    }

    data object Playlist : Screen("playlist/{playlistId}") {
        fun createRoute(playlistId: Long) = "playlist/$playlistId"
        const val ARG_PLAYLIST_ID = "playlistId"
    }

    data object FullPlayer        : Screen("full_player")
    data object PodcastSearch    : Screen("podcast_search")

    data object EpisodeNotes : Screen("episode_notes/{episodeId}") {
        fun createRoute(episodeId: Long) = "episode_notes/$episodeId"
        const val ARG_EPISODE_ID = "episodeId"
    }

    data object BackupRestore  : Screen("backup_restore")
    data object AddFolderFeed  : Screen("add_folder_feed")
    data object About          : Screen("about")
    data object Licences       : Screen("licences")

    data object LicenceText : Screen("licence/{licence}") {
        fun createRoute(licence: Licence) = "licence/${licence.name}"
        const val ARG_LICENCE = "licence"
    }
}
