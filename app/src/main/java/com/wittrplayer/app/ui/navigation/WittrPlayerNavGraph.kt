package com.wittrplayer.app.ui.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.wittrplayer.app.ui.player.PlaybackViewModel
import com.wittrplayer.app.ui.screens.addfeed.AddFeedScreen
import com.wittrplayer.app.ui.screens.addfeed.AddFolderFeedScreen
import com.wittrplayer.app.ui.screens.search.PodcastSearchScreen
import com.wittrplayer.app.ui.screens.category.CategoryManagementScreen
import com.wittrplayer.app.ui.screens.downloads.DownloadsScreen
import com.wittrplayer.app.ui.screens.feeddetail.FeedDetailScreen
import com.wittrplayer.app.ui.screens.feeddetail.FolderScreen
import com.wittrplayer.app.ui.screens.feedlist.FeedListScreen
import com.wittrplayer.app.ui.screens.myepisodes.MyEpisodesScreen
import com.wittrplayer.app.ui.screens.player.EpisodeNotesScreen
import com.wittrplayer.app.ui.screens.player.PlayerScreen
import com.wittrplayer.app.ui.screens.playlist.SmartPlaylistDetailScreen
import com.wittrplayer.app.ui.screens.playlist.SmartPlaylistListScreen
import com.wittrplayer.app.ui.screens.backup.BackupRestoreScreen
import com.wittrplayer.app.ui.screens.settings.SettingsScreen
import com.wittrplayer.app.ui.screens.about.AboutScreen
import com.wittrplayer.app.ui.screens.about.HelpScreen
import com.wittrplayer.app.ui.screens.about.Licence
import com.wittrplayer.app.ui.screens.about.LicenceTextScreen
import com.wittrplayer.app.ui.screens.about.LicencesScreen

@Composable
fun WittrPlayerNavGraph(
    navController: NavHostController,
    playbackViewModel: PlaybackViewModel,
    onOpenUpNext: () -> Unit,
    modifier: Modifier = Modifier
) {
    NavHost(
        navController = navController,
        startDestination = Screen.MyEpisodes.route,
        modifier = modifier,
        enterTransition    = { fadeIn(tween(180)) },
        exitTransition     = { fadeOut(tween(120)) },
        popEnterTransition = { fadeIn(tween(180)) },
        popExitTransition  = { fadeOut(tween(120)) }
    ) {
        // ── My Episodes (default landing screen) ─────────────────────────────
        composable(Screen.MyEpisodes.route) {
            MyEpisodesScreen(navController = navController)
        }

        // ── Feed list — all feeds grouped by category ───────────────
        composable(Screen.AllPublished.route) {
            FeedListScreen(navController = navController)
        }

        // ── Feed detail — episodes + settings for one feed ─────────
        composable(
            route = Screen.FeedEpisodes.route,
            arguments = listOf(navArgument(Screen.FeedEpisodes.ARG_FEED_ID) {
                type = NavType.LongType
            })
        ) {
            FeedDetailScreen(navController = navController)
        }
        composable(
            route = Screen.FeedSettings.route,
            arguments = listOf(navArgument(Screen.FeedEpisodes.ARG_FEED_ID) { type = NavType.LongType })
        ) {
            FeedDetailScreen(navController = navController, startAtSettings = true)
        }
        composable(
            route = Screen.Folder.route,
            arguments = listOf(
                navArgument(Screen.Folder.ARG_FEED_ID) { type = NavType.LongType }, navArgument(Screen.Folder.ARG_PATH) { type = NavType.StringType }
            )
        ) {
            FolderScreen(navController = navController)
        }

        // ── Add feed ────────────────────────────────────────────────
        composable(Screen.AddFeed.route) {
            AddFeedScreen(navController = navController)
        }

        // ── Category management ─────────────────────────────────────
        composable(Screen.CategoryManagement.route) {
            CategoryManagementScreen(navController = navController)
        }

        // ── Smart playlist list ─────────────────────────────────────
        composable(Screen.SmartPlaylists.route) {
            SmartPlaylistListScreen(navController = navController)
        }

        // ── Smart playlist detail + editor ──────────────────────────
        composable(
            route = Screen.Playlist.route,
            arguments = listOf(navArgument(Screen.Playlist.ARG_PLAYLIST_ID) {
                type = NavType.LongType
            })
        ) {
            SmartPlaylistDetailScreen(navController = navController)
        }

        // ── Running and waiting downloads ─────────────────────────────────────
        composable(Screen.Downloads.route) {
            DownloadsScreen(navController = navController)
        }

        // ── Settings ────────────────────────────────────────────────
        composable(Screen.Settings.route) {
            SettingsScreen(navController = navController)
        }

        // ── Full player screen ────────────────────────────────────────────────
        composable(Screen.FullPlayer.route) {
            PlayerScreen(
                navController = navController,
                viewModel = playbackViewModel,
                onOpenUpNext = onOpenUpNext
            )
        }

        // ── Episode show notes ────────────────────────────────────────────────
        composable(
            route = Screen.EpisodeNotes.route,
            arguments = listOf(navArgument(Screen.EpisodeNotes.ARG_EPISODE_ID) {
                type = NavType.LongType
            })
        ) {
            EpisodeNotesScreen(navController = navController)
        }

        // ── Podcast search / discovery ────────────────────────────────────────
        composable(Screen.PodcastSearch.route) {
            PodcastSearchScreen(navController = navController)
        }

        // ── Backup & Restore ──────────────────────────────────────────────────
        composable(Screen.BackupRestore.route) {
            BackupRestoreScreen(navController = navController)
        }

        composable(Screen.About.route) {
            AboutScreen(navController = navController)
        }

        composable(Screen.Help.route) {
            HelpScreen(navController = navController)
        }

        composable(Screen.Licences.route) {
            LicencesScreen(navController = navController)
        }

        composable(Screen.LicenceText.route) { entry ->
            val licence = Licence.valueOf(entry.arguments?.getString(Screen.LicenceText.ARG_LICENCE).orEmpty())
            LicenceTextScreen(navController = navController, licence = licence)
        }

        // ── Add Folder Feed ───────────────────────────────────────────────────
        composable(Screen.AddFolderFeed.route) {
            AddFolderFeedScreen(navController = navController)
        }
    }
}
