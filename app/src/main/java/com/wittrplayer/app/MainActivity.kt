package com.wittrplayer.app

import android.app.SearchManager
import android.provider.MediaStore
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import android.graphics.Color
import android.os.Build
import com.wittrplayer.app.ui.components.FeedFixDialogs
import com.wittrplayer.app.ui.components.FeedFixViewModel
import com.wittrplayer.app.ui.components.FeedSelection
import com.wittrplayer.app.ui.components.rememberFeedMenu
import com.wittrplayer.app.ui.components.rememberEpisodeActions
import com.wittrplayer.app.ui.frame.FrameActions
import com.wittrplayer.app.ui.frame.LocalFrameActions
import com.wittrplayer.app.ui.frame.Panel
import com.wittrplayer.app.ui.frame.PanelFrame
import com.wittrplayer.app.ui.frame.PanelReturn
import com.wittrplayer.app.ui.frame.PodcastsPanel
import com.wittrplayer.app.ui.frame.rememberPanelState
import com.wittrplayer.app.ui.screens.feedlist.FeedListUiState
import com.wittrplayer.app.ui.screens.feedlist.FeedListViewModel
import com.wittrplayer.app.ui.screens.player.UpNextPanel
import com.wittrplayer.app.ui.screens.player.UpNextViewModel
import com.wittrplayer.app.data.settings.appColour
import com.wittrplayer.app.ui.theme.ShownColours
import com.wittrplayer.app.ui.theme.LocalFrameColors
import com.wittrplayer.app.service.DownloadErrors
import com.wittrplayer.app.service.MobileDataPrompts
import com.wittrplayer.app.service.PlaybackNotificationManager
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.service.SubscribeRequests
import com.wittrplayer.app.ui.components.UndoMessage
import com.wittrplayer.app.ui.components.MobileStreamDialog
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.service.PlaybackMessages
import javax.inject.Inject
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.wittrplayer.app.ui.frame.LocalPlayerSpace
import com.wittrplayer.app.ui.frame.PlayerSheet
import com.wittrplayer.app.ui.frame.dragsPlayer
import com.wittrplayer.app.ui.frame.rememberPlayerSheetState
import com.wittrplayer.app.ui.screens.player.PlayerScreen
import androidx.compose.runtime.derivedStateOf
import com.wittrplayer.app.ui.components.CardPlayer
import com.wittrplayer.app.ui.components.LocalCardPlayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.AndroidEntryPoint
import com.wittrplayer.app.ui.components.ImportFinishedCard
import com.wittrplayer.app.ui.components.MiniPlayer
import com.wittrplayer.app.ui.navigation.WittrPlayerNavGraph
import com.wittrplayer.app.ui.components.showFailure
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.player.PlaybackViewModel
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import com.wittrplayer.app.ui.screens.onboarding.OnboardingScreen
import com.wittrplayer.app.ui.screens.onboarding.OnboardingViewModel
import com.wittrplayer.app.ui.startup.BackupAccessOffer
import com.wittrplayer.app.ui.startup.DownloadAccessOffer
import com.wittrplayer.app.ui.startup.UpdateBackupNotice
import androidx.hilt.navigation.compose.hiltViewModel

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_SCREEN = "screen"

        private const val EXTRA_EPISODE_ID = "episode_id"

        /** What a row of the list widget adds to [intent], so a tap opens that episode. */
        fun episodeFillIn(episodeId: Long): Intent = Intent().putExtra(EXTRA_EPISODE_ID, episodeId)

        /** The episode that a row of the list widget asks for, or null. Opening the app again from the recent apps asks for nothing. */
        fun episodeToOpen(intent: Intent): Long? =
            if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) null
            else intent.getLongExtra(EXTRA_EPISODE_ID, -1L).takeIf { it > 0 }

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

    /** The episode of a row of the list widget that was tapped, until its details are open. */
    private val requestedEpisode = MutableStateFlow<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Nothing behind the buttons of Android: AppShell gives their icons the right colour
        enableEdgeToEdge(navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            // Read theme preference reactively — "system" | "light" | "dark" (default "system")
            val themePref by remember { dataStore.data.map { prefs -> prefs[AppSettings.THEME] ?: "system" } }
                .collectAsState(initial = "system")

            val darkTheme = when (themePref) {
                "light"  -> false
                "dark"   -> true
                else     -> isSystemInDarkTheme()   // "system" follows device setting
            }

            val colour by remember { dataStore.data.map { it.appColour } }.collectAsState(initial = null)

            WittrPlayerTheme(darkTheme = darkTheme, colour = colour ?: return@setContent) {
                // The widgets and the notifications cannot read the theme, so they get its colours from here
                val context = LocalContext.current
                val configuration = androidx.compose.ui.platform.LocalConfiguration.current
                LaunchedEffect(colour, configuration) { ShownColours.follow(context, colour ?: return@LaunchedEffect) }
                val onboarding = hiltViewModel<OnboardingViewModel>()
                val isOnboardingDone by onboarding.isDone.collectAsState()
                when (isOnboardingDone) {
                    null  -> Surface(Modifier.fillMaxSize()) {}   // reading the settings takes a moment
                    // A link that started the app waits in SubscribeRequests until the welcome is over
                    false -> OnboardingScreen(onboarding) { screen ->
                        if (screen != null) requestedScreen.value = screen
                        onboarding.finish()
                    }
                    true  -> AppShell(requestedScreen, requestedEpisode)
                }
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
        // "Play ... on WittrPlayer", said to the assistant of the phone. Not when the app comes back from the recent apps
        if (intent.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            startService(PlaybackService.playFromSearchIntent(this, intent.getStringExtra(SearchManager.QUERY).orEmpty()))
            return
        }
        subscribeLink(intent)?.let {
            SubscribeRequests.link.value = it
            return
        }
        episodeToOpen(intent)?.let {
            requestedEpisode.value = it
            return
        }
        val screen = FROM_OUTSIDE.firstOrNull { it.route == intent.getStringExtra(EXTRA_SCREEN) } ?: return
        requestedScreen.value = screen
        if (screen == Screen.Settings) MobileDataPrompts.blockedStream.value = null   // went to the setting instead of answering
    }
}

/** The frame around every screen: the two panels, the mini player and the messages. Each screen draws its own [com.wittrplayer.app.ui.frame.AppBar]. */
@Composable
fun AppShell(requestedScreen: MutableStateFlow<Screen?>, requestedEpisode: MutableStateFlow<Long?> = MutableStateFlow(null)) {
    val navController = rememberNavController()
    val panels = rememberPanelState()
    val player = rememberPlayerSheetState()
    // These belong to the activity: the panels and the screens see the same state, and collapsed categories stay so while the app is open
    val playbackViewModel = hiltViewModel<PlaybackViewModel>()
    val upNextViewModel = hiltViewModel<UpNextViewModel>()
    val podcastsViewModel = hiltViewModel<FeedListViewModel>()

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    fun goToSettings() = navController.navigate(Screen.Settings.route) { launchSingleTop = true }

    val screenToOpen by requestedScreen.collectAsState()
    LaunchedEffect(screenToOpen) {
        val screen = screenToOpen ?: return@LaunchedEffect
        requestedScreen.value = null
        if (screen == Screen.FullPlayer) player.open() else navController.navigate(screen.route) { launchSingleTop = true }
    }

    val episodeToOpen by requestedEpisode.collectAsState()
    LaunchedEffect(episodeToOpen) {
        val id = episodeToOpen ?: return@LaunchedEffect
        requestedEpisode.value = null
        navController.navigate(Screen.EpisodeNotes.createRoute(id)) { launchSingleTop = true }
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
                snackbarHostState.showFailure(context, message)
            }
        }
    }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            PlaybackMessages.message.collect { message ->
                if (message == null) return@collect
                PlaybackMessages.message.value = null
                snackbarHostState.showFailure(context, message)
            }
        }
    }

    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentBackStackEntry?.destination?.route
    val isFullPlayer = player.isOpen

    // Whatever leads to another screen closes the panel, such as "Episode details" in a menu. Rotating the phone does not. Closing a screen
    // that was opened from a panel shows that panel again.
    val panelReturn = rememberSaveable(saver = PanelReturn.Saver) { PanelReturn() }
    LaunchedEffect(currentBackStackEntry?.id) {
        val id = currentBackStackEntry?.id ?: return@LaunchedEffect
        val panel = panelReturn.onScreen(id, navController.previousBackStackEntry?.id, panels.open)
        if (panel != panels.open) panels.show(panel)
    }
    /** From a panel, which closes when the screen is there. Back then leads to My Episodes with that panel open, whatever was open before. */
    fun openFromPanel(route: String) = navController.navigate(route) { popUpTo(Screen.MyEpisodes.route) }

    UndoMessage(snackbarHostState)

    // The menu of the podcasts in the left panel
    val feedFix: FeedFixViewModel = hiltViewModel()
    FeedFixDialogs(feedFix, onRemoved = podcastsViewModel::stopSelecting)
    val feedMenu = rememberFeedMenu(::openFromPanel, feedFix, select = { podcastsViewModel.toggleSelected(it.id) })
    LaunchedEffect(panels.open) { if (panels.open != Panel.PODCASTS) podcastsViewModel.stopSelecting() }

    val hasEpisode by playbackViewModel.hasActiveEpisode.collectAsState()
    val hasMiniPlayer = hasEpisode && !isFullPlayer
    val isFloating by playbackViewModel.isMiniPlayerFloating.collectAsState()
    // "Stop playback" and the end of everything leave nothing to show
    LaunchedEffect(hasEpisode) { if (!hasEpisode && player.isOpen) player.close() }
    // The bar goes on behind the buttons of Android. The floating card stands above them, and they are on the screen behind it
    SystemBarIcons(isNavigationOnDark = LocalFrameColors.current.isDark || (hasMiniPlayer && !isFloating && panels.open == null))

    val upNext = upNextViewModel.upNext.collectAsState()
    val playingPosition = playbackViewModel.currentPosition.collectAsState()
    val playingId = playbackViewModel.currentEpisodeId.collectAsState()
    val frameActions = remember(panels) { FrameActions(open = panels::show, upNextCount = { upNext.value?.size ?: 0 }) }
    val actions = rememberEpisodeActions(navController)
    val isPlaying = playbackViewModel.isPlaying.collectAsState()
    val playingDuration = playbackViewModel.duration.collectAsState()
    val upNextIds = remember { derivedStateOf { upNext.value?.let { (listOfNotNull(it.current) + it.following).map { item -> item.snapshotItem.episodeId }.toSet() }.orEmpty() } }
    val listArtwork = playbackViewModel.listArtwork.collectAsState()
    val cardPlayer = remember {
        CardPlayer(
            listArtwork = { listArtwork.value },
            playingId = { playingId.value }, isPlaying = { isPlaying.value }, position = { playingPosition.value }, duration = { playingDuration.value },
            playPause = playbackViewModel::togglePlayPause, upNextIds = { upNextIds.value },
            toggleUpNext = { episode -> upNextViewModel.toggle(episode, playingId.value?.takeIf { it > 0 }) },
            addToUpNext = { episodes -> upNextViewModel.addAll(episodes, playingId.value?.takeIf { it > 0 }) }
        )
    }
    var miniPlayerHeight by remember { mutableIntStateOf(0) }
    val footerHeights = remember { mutableStateMapOf<Panel, Int>() }

    PanelFrame(
        state = panels,
        panel = { panel ->
            when (panel) {
                Panel.PODCASTS -> {
                    val podcasts by podcastsViewModel.uiState.collectAsState()
                    val selected by podcastsViewModel.selected.collectAsState()
                    val unplayedCounts by podcastsViewModel.unplayedCounts.collectAsState()
                    PodcastsPanel(
                        (podcasts as? FeedListUiState.Success)?.groups, feedMenu,
                        FeedSelection(selected, podcastsViewModel::toggleSelected, podcastsViewModel::stopSelecting, feedFix::askToRemove),
                        podcastsViewModel::toggleCategory, ::openFromPanel, onFooterHeight = { footerHeights[panel] = it }, unplayedCounts = unplayedCounts
                    )
                }
                Panel.UP_NEXT -> UpNextPanel(
                    upNext.value, actions,
                    // Read from states, so that the times in the panel follow the player
                    position = { id -> playingPosition.value.takeIf { playingId.value == id } },
                    upNextViewModel, ::openFromPanel, onFooterHeight = { footerHeights[panel] = it }, artwork = listArtwork.value
                )
            }
        },
        messages = {
            // Above the mini player, or above the buttons at the bottom of a panel
            val bottom = with(LocalDensity.current) { miniPlayerHeight.toDp() }
            val footer = with(LocalDensity.current) { (footerHeights[panels.open] ?: 0).toDp() }
            Box(
                Modifier.align(Alignment.BottomCenter).then(
                    if (panels.open != null) Modifier.padding(bottom = footer)
                    else if (hasMiniPlayer) Modifier.padding(bottom = bottom) else Modifier.navigationBarsPadding()
                )
            ) { SnackbarHost(snackbarHostState) }
        }
    ) {
        var areaHeight by remember { mutableIntStateOf(0) }
        CompositionLocalProvider(LocalFrameActions provides frameActions, LocalCardPlayer provides cardPlayer) {
            Box(Modifier.fillMaxSize().onSizeChanged { areaHeight = it.height }) {
                // A screen reader stays in the player while that covers the screen
                val whileCovered = if (isFullPlayer) Modifier.clearAndSetSemantics {} else Modifier
                // With its room: for the floating look that is the card, the gap around it and the buttons of Android below it
                val miniPlayer = @Composable {
                    Box(Modifier.onSizeChanged { miniPlayerHeight = it.height }) {
                        MiniPlayer(
                            onTap = player::open, viewModel = playbackViewModel,
                            modifier = Modifier.dragsPlayer(player) { (areaHeight - miniPlayerHeight).toFloat() }
                        )
                    }
                }
                var importCardHeight by remember { mutableIntStateOf(0) }
                Scaffold(
                    modifier = whileCovered,
                    // The title bar of a screen goes on behind the status bar, so only the bottom is taken care of here
                    contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Bottom),
                    // The bar has room of its own below the screens. The floating card has none: it stands over them, see below
                    bottomBar = { if (!isFloating) miniPlayer() }
                ) { innerPadding ->
                    val density = LocalDensity.current
                    // What the floating player stands over, of a screen that ends above the buttons of Android
                    val overScreen = with(density) { (miniPlayerHeight - WindowInsets.systemBars.getBottom(density)).coerceAtLeast(0).toDp() }
                    val floatsOver = if (isFloating) overScreen else 0.dp
                    Column(Modifier.padding(innerPadding).consumeWindowInsets(innerPadding)) {
                        // A screen keeps this much room below what scrolls on it. Not while the card about an import is below the screen:
                        // then that card stands above the player, and the screen ends above both
                        CompositionLocalProvider(LocalPlayerSpace provides if (importCardHeight > 0) 0.dp else floatsOver) {
                            WittrPlayerNavGraph(navController = navController, modifier = Modifier.weight(1f))
                        }
                        Box(Modifier.padding(bottom = if (importCardHeight > 0) floatsOver else 0.dp).onSizeChanged { importCardHeight = it.height }) {
                            // Android can open the app at any screen. Manage feeds has the summary itself.
                            if (currentRoute != Screen.AllPublished.route) {
                                ImportFinishedCard(onShow = { navController.navigate(Screen.AllPublished.route) { launchSingleTop = true } })
                            }
                        }
                    }
                }
                if (isFloating) Box(Modifier.align(Alignment.BottomCenter).then(whileCovered)) { miniPlayer() }
                PlayerSheet(player, areaHeight, miniPlayerHeight) {
                    PlayerScreen(navController, playbackViewModel, onOpenUpNext = { panels.show(Panel.UP_NEXT) }, onClose = player::close)
                }
            }
        }
    }
}

/** The status bar is always on the dark title bar, the buttons at the bottom on whatever is there. */
@Composable
internal fun SystemBarIcons(isNavigationOnDark: Boolean) {
    val view = LocalView.current
    val window = LocalActivity.current?.window ?: return
    LaunchedEffect(window, isNavigationOnDark) {
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = !isNavigationOnDark
        }
    }
}
