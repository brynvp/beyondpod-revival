package com.wittrplayer.app.ui.navigation

import android.net.Uri
import com.wittrplayer.app.ui.screens.about.Licence

/** All top-level navigation destinations in the WittrPlayer nav graph. */
sealed class Screen(val route: String) {
    data object MyEpisodes          : Screen("my_episodes")
    data object AllPublished        : Screen("all_published")
    data object Settings            : Screen("settings")
    data object AddFeed             : Screen("add_feed")
    data object CategoryManagement  : Screen("category_management")
    data object SmartPlaylists      : Screen("smart_playlists")
    data object Downloads           : Screen("downloads")

    data object FeedEpisodes : Screen("feed_episodes/{feedId}") {
        fun createRoute(feedId: Long) = "feed_episodes/$feedId"
        const val ARG_FEED_ID = "feedId"
    }

    /** The same screen, open at its settings. */
    data object FeedSettings : Screen("feed_settings/{feedId}") {
        fun createRoute(feedId: Long) = "feed_settings/$feedId"
    }

    /** A folder that only holds other folders, inside a folder entry. The others have the screen of a podcast. */
    data object Folder : Screen("folder/{feedId}/{path}") {
        fun createRoute(feedId: Long, path: String) = "folder/$feedId/${Uri.encode(path)}"
        const val ARG_FEED_ID = "feedId"
        const val ARG_PATH = "path"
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
    data object Help           : Screen("help")
    data object Licences       : Screen("licences")

    data object LicenceText : Screen("licence/{licence}") {
        fun createRoute(licence: Licence) = "licence/${licence.name}"
        const val ARG_LICENCE = "licence"
    }
}
