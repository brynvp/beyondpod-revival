package com.wittrplayer.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import com.wittrplayer.app.service.DownloadErrors
import com.wittrplayer.app.service.MobileDataPrompts
import com.wittrplayer.app.service.PlaybackNotificationManager
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.service.SubscribeRequests
import com.wittrplayer.app.ui.components.MobileStreamDialog
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.service.PlaybackMessages
import javax.inject.Inject
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Queue
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import com.wittrplayer.app.ui.components.MiniPlayer
import com.wittrplayer.app.ui.navigation.WittrPlayerNavGraph
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.player.PlaybackViewModel
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import com.wittrplayer.app.ui.startup.BackupAccessOffer
import com.wittrplayer.app.ui.startup.DownloadAccessOffer
import com.wittrplayer.app.ui.startup.UpdateBackupNotice
import androidx.hilt.navigation.compose.hiltViewModel

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_SCREEN = "screen"

        /** The screens that a notification can open. */
        private val FROM_OUTSIDE = listOf(Screen.Settings, Screen.Downloads)

        /** Opens the app from a notification, at [screen] or where the user left it. */
        fun intent(context: Context, screen: Screen? = null): Intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_SCREEN, screen?.route)
    }

    /** The link that another app opened or shared, or null. Opening the app again from the recent apps is not a new link. */
    private fun subscribeLink(intent: Intent): String? = when {
        intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0 -> null
        intent.action == Intent.ACTION_VIEW -> intent.dataString
        intent.action == Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT) ?: ""
        else -> null
    }

    @Inject lateinit var dataStore: DataStore<Preferences>
    @Inject lateinit var notificationManager: PlaybackNotificationManager

    private val requestedScreen = MutableStateFlow<Screen?>(null)

    // Android 13+ (API 33): POST_NOTIFICATIONS is a runtime permission.
    // Without it, download progress and playback notifications are silently suppressed.
    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            // Permission granted/denied — no further action needed; we proceed either way.
            // Notifications are informational, not required for core functionality.
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this, Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            // Read theme preference reactively — "system" | "light" | "dark" (default "system")
            val themePref by dataStore.data
                .map { prefs -> prefs[AppSettings.THEME] ?: "system" }
                .collectAsState(initial = "system")

            val darkTheme = when (themePref) {
                "light"  -> false
                "dark"   -> true
                else     -> isSystemInDarkTheme()   // "system" follows device setting
            }

            WittrPlayerTheme(darkTheme = darkTheme) {
                AppShell(requestedScreen)
            }
        }
    }

    // The dialog in AppShell asks about a blocked stream while the app is visible, a notification otherwise
    override fun onStart() {
        super.onStart()
        notificationManager.cancelStreamBlocked()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            MobileDataPrompts.blockedStream.value?.let(notificationManager::showStreamBlocked)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        subscribeLink(intent)?.let {
            SubscribeRequests.link.value = it
            return
        }
        val screen = FROM_OUTSIDE.firstOrNull { it.route == intent.getStringExtra(EXTRA_SCREEN) } ?: return
        requestedScreen.value = screen
        if (screen == Screen.Settings) MobileDataPrompts.blockedStream.value = null   // went to the setting instead of answering
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppShell(requestedScreen: MutableStateFlow<Screen?>) {
    val navController     = rememberNavController()
    val drawerState       = rememberDrawerState(DrawerValue.Closed)
    val coroutineScope    = rememberCoroutineScope()
    // Activity-scoped: shared between MiniPlayer and PlayerScreen so they see the same state.
    val playbackViewModel = hiltViewModel<PlaybackViewModel>()

    val context           = LocalContext.current
    val lifecycleOwner    = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    fun goToSettings() = navController.navigate(Screen.Settings.route) { launchSingleTop = true }

    val screenToOpen by requestedScreen.collectAsState()
    LaunchedEffect(screenToOpen) {
        val screen = screenToOpen ?: return@LaunchedEffect
        requestedScreen.value = null
        navController.navigate(screen.route) { launchSingleTop = true }
    }

    val subscribeLink by SubscribeRequests.link.collectAsState()
    LaunchedEffect(subscribeLink) {
        if (subscribeLink != null) navController.navigate(Screen.AddFeed.route) { launchSingleTop = true }
    }

    // "Stream on Wi-Fi only" blocked an episode. PlaybackService posts a notification instead while nothing
    // collects this, which is why it must stop collecting in the background.
    val blockedStream by MobileDataPrompts.blockedStream.collectAsStateWithLifecycle()
    blockedStream?.let { blocked ->
        MobileStreamDialog(
            title = blocked.title,
            onConfirm = {
                MobileDataPrompts.blockedStream.value = null
                context.startService(PlaybackService.streamAnywayIntent(context, blocked))
            },
            onOpenSettings = ::goToSettings,
            onDismiss = { MobileDataPrompts.blockedStream.value = null }
        )
    }

    BackupAccessOffer()
    DownloadAccessOffer()
    UpdateBackupNotice(onOpenBackups = { navController.navigate(Screen.BackupRestore.route) { launchSingleTop = true } })

    // "Download on Wi-Fi only" held back the new episodes of a refresh the user started
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            MobileDataPrompts.downloadsWaiting.collect { waiting ->
                if (!waiting) return@collect
                MobileDataPrompts.downloadsWaiting.value = false
                val result = snackbarHostState.showSnackbar(
                    message = "New episodes will download on Wi-Fi",
                    actionLabel = "Settings",
                    duration = SnackbarDuration.Long
                )
                if (result == SnackbarResult.ActionPerformed) goToSettings()
            }
        }
    }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            DownloadErrors.message.collect { message ->
                if (message == null) return@collect
                DownloadErrors.message.value = null
                snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Long)
            }
        }
    }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            PlaybackMessages.message.collect { message ->
                if (message == null) return@collect
                PlaybackMessages.message.value = null
                snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Long)
            }
        }
    }

    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentBackStackEntry?.destination?.route
    val isFullPlayer = currentRoute == Screen.FullPlayer.route

    val screenTitle = when {
        currentRoute == Screen.MyEpisodes.route         -> "My Episodes"
        currentRoute == Screen.AllPublished.route       -> "Feeds"
        currentRoute == Screen.PodcastSearch.route      -> "Search Podcasts"
        currentRoute == Screen.AddFeed.route            -> "Add Podcast"
        currentRoute == Screen.CategoryManagement.route -> "Manage Categories"
        currentRoute == Screen.SmartPlaylists.route     -> "Playlists"
        currentRoute == Screen.Queue.route              -> "Queue"
        currentRoute == Screen.Downloads.route          -> "Downloads"
        currentRoute == Screen.Settings.route           -> "Settings"
        currentRoute == Screen.FullPlayer.route         -> "Now Playing"
        currentRoute?.startsWith("feed_episodes/") == true  -> "Episodes"
        currentRoute?.startsWith("playlist/") == true       -> "Playlist"
        currentRoute?.startsWith("episode_notes/") == true  -> "Episode Details"
        else                                            -> "WittrPlayer"
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                WittrPlayerDrawerContent(
                    navController = navController,
                    onDestinationSelected = {
                        coroutineScope.launch { drawerState.close() }
                    }
                )
            }
        }
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                // Hidden on FullPlayer so PlayerScreen can own its own full-screen header
                if (!isFullPlayer) {
                    TopAppBar(
                        title = { Text(screenTitle) },
                        navigationIcon = {
                            IconButton(onClick = { coroutineScope.launch { drawerState.open() } }) {
                                Icon(Icons.Default.Menu, contentDescription = "Open menu")
                            }
                        },
                        actions = {
                            // Search icon — always reachable without opening the drawer
                            IconButton(onClick = { navController.navigate(Screen.PodcastSearch.route) }) {
                                Icon(Icons.Default.Search, contentDescription = "Search podcasts")
                            }
                        }
                    )
                }
            },
            bottomBar = {
                // Hidden on FullPlayer (no mini-player overlapping the full-screen player)
                if (!isFullPlayer) {
                    MiniPlayer(
                        onTap = { navController.navigate(Screen.FullPlayer.route) },
                        viewModel = playbackViewModel
                    )
                }
            }
        ) { innerPadding ->
            WittrPlayerNavGraph(
                navController = navController,
                playbackViewModel = playbackViewModel,
                modifier = Modifier.padding(innerPadding)
            )
        }
    }
}

@Composable
private fun WittrPlayerDrawerContent(
    navController: NavController,
    onDestinationSelected: () -> Unit
) {
    val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route

    Column {
        // Header
        Text(
            text = "WittrPlayer",
            style = androidx.compose.material3.MaterialTheme.typography.titleLarge.copy(
                fontWeight = FontWeight.Bold
            ),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp)
        )

        HorizontalDivider()

        // My Episodes (default landing)
        NavigationDrawerItem(
            icon  = { Icon(Icons.Default.Queue, contentDescription = null) },
            label = { Text("My Episodes") },
            selected = currentRoute == Screen.MyEpisodes.route,
            onClick = {
                navController.navigate(Screen.MyEpisodes.route) {
                    popUpTo(Screen.MyEpisodes.route) { inclusive = true }
                }
                onDestinationSelected()
            }
        )

        // Feeds
        NavigationDrawerItem(
            icon  = { Icon(Icons.Default.Podcasts, contentDescription = null) },
            label = { Text("Feeds") },
            selected = currentRoute == Screen.AllPublished.route,
            onClick = {
                navController.navigate(Screen.AllPublished.route)
                onDestinationSelected()
            }
        )

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

        // Queue
        NavigationDrawerItem(
            icon  = { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null) },
            label = { Text("Queue") },
            selected = currentRoute == Screen.Queue.route,
            onClick = {
                navController.navigate(Screen.Queue.route)
                onDestinationSelected()
            }
        )

        // Downloads
        NavigationDrawerItem(
            icon  = { Icon(Icons.Default.Download, contentDescription = null) },
            label = { Text("Downloads") },
            selected = currentRoute == Screen.Downloads.route,
            onClick = {
                navController.navigate(Screen.Downloads.route) { launchSingleTop = true }
                onDestinationSelected()
            }
        )

        // Smart Playlists
        NavigationDrawerItem(
            icon  = { Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = null) },
            label = { Text("Smart Playlists") },
            selected = currentRoute == Screen.SmartPlaylists.route,
            onClick = {
                navController.navigate(Screen.SmartPlaylists.route)
                onDestinationSelected()
            }
        )

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

        // Settings
        NavigationDrawerItem(
            icon  = { Icon(Icons.Default.Settings, contentDescription = null) },
            label = { Text("Settings") },
            selected = currentRoute == Screen.Settings.route,
            onClick = {
                navController.navigate(Screen.Settings.route)
                onDestinationSelected()
            }
        )
    }
}
