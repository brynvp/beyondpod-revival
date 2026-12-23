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
import com.wittrplayer.app.ui.screens.feedlist.FeedListScreen
import com.wittrplayer.app.ui.screens.myepisodes.MyEpisodesScreen
import com.wittrplayer.app.ui.screens.player.EpisodeNotesScreen
import com.wittrplayer.app.ui.screens.player.PlayerScreen
import com.wittrplayer.app.ui.screens.playlist.SmartPlaylistDetailScreen
import com.wittrplayer.app.ui.screens.playlist.SmartPlaylistListScreen
import com.wittrplayer.app.ui.screens.queue.QueueScreen
import com.wittrplayer.app.ui.screens.backup.BackupRestoreScreen
import com.wittrplayer.app.ui.screens.settings.SettingsScreen
import com.wittrplayer.app.ui.screens.about.AboutScreen

@Composable
fun WittrPlayerNavGraph(
    navController: NavHostController,
    playbackViewModel: PlaybackViewModel,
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

        // ── Feed list — all feeds grouped by category [phase-5] ───────────────
        composable(Screen.AllPublished.route) {
            FeedListScreen(navController = navController)
        }

        // ── Feed detail — episodes + settings for one feed [phase-5] ─────────
        composable(
            route = Screen.FeedEpisodes.route,
            arguments = listOf(navArgument(Screen.FeedEpisodes.ARG_FEED_ID) {
                type = NavType.LongType
            })
        ) {
            FeedDetailScreen(navController = navController)
        }

        // ── Add feed [phase-5] ────────────────────────────────────────────────
        composable(Screen.AddFeed.route) {
            AddFeedScreen(navController = navController)
        }

        // ── Category management [phase-5] ─────────────────────────────────────
        composable(Screen.CategoryManagement.route) {
            CategoryManagementScreen(navController = navController)
        }

        // ── Smart playlist list [phase-6] ─────────────────────────────────────
        composable(Screen.SmartPlaylists.route) {
            SmartPlaylistListScreen(navController = navController)
        }

        // ── Smart playlist detail + editor [phase-6] ──────────────────────────
        composable(
            route = Screen.Playlist.route,
            arguments = listOf(navArgument(Screen.Playlist.ARG_PLAYLIST_ID) {
                type = NavType.LongType
            })
        ) {
            SmartPlaylistDetailScreen(navController = navController)
        }

        // ── Active playback queue [phase-6] ───────────────────────────────────
        composable(Screen.Queue.route) {
            QueueScreen(navController = navController)
        }

        // ── Running and waiting downloads ─────────────────────────────────────
        composable(Screen.Downloads.route) {
            DownloadsScreen(navController = navController)
        }

        // ── Settings [phase-7] ────────────────────────────────────────────────
        composable(Screen.Settings.route) {
            SettingsScreen(navController = navController)
        }

        // ── Full player screen ────────────────────────────────────────────────
        composable(Screen.FullPlayer.route) {
            PlayerScreen(
                navController = navController,
                viewModel = playbackViewModel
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

        // ── Add Folder Feed ───────────────────────────────────────────────────
        composable(Screen.AddFolderFeed.route) {
            AddFolderFeedScreen(navController = navController)
        }
    }
}
