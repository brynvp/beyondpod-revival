package com.wittrplayer.app.service.car

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.wittrplayer.app.service.AppLog
import com.wittrplayer.app.service.PlaybackAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Who counts as a car, and what a car may do that nothing else may: look through the library and say what to play. Everything
 * else stays with [PlaybackAccess].
 */
@OptIn(UnstableApi::class)
object CarAccess {

    /**
     * Android Auto, the media apps of a car that runs Android itself, and Google's assistant, which carries out "play ..." for both.
     * A name alone proves nothing: Android must also trust the app, see [PlaybackAccess].
     */
    val CAR_PACKAGES = setOf(
        "com.google.android.projection.gearhead", "com.android.car.media", "com.android.car.carlauncher",
        "com.google.android.googlequicksearchbox", "com.google.android.carassistant"
    )

    /** For device tests, which connect the way a car does. Empty in the app. */
    @Volatile internal var testCarPackages: Set<String> = emptySet()

    fun isCar(controller: MediaSession.ControllerInfo): Boolean =
        controller.isTrusted && (controller.packageName in CAR_PACKAGES || controller.packageName in testCarPackages)

    /** The two skip buttons of the car screen. A car has no button of its own that skips by the amounts of the app. */
    val SKIP_BACK = SessionCommand("com.wittrplayer.app.car.SKIP_BACK", Bundle.EMPTY)
    val SKIP_FORWARD = SessionCommand("com.wittrplayer.app.car.SKIP_FORWARD", Bundle.EMPTY)

    /** As everyone, and a car can also say what to play: an entry of the library, or what the driver asked for by voice. */
    private val CAR_PLAYER_COMMANDS: Player.Commands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
        .removeAll(Player.COMMAND_SET_REPEAT_MODE, Player.COMMAND_SET_SHUFFLE_MODE)
        .build()

    private val CAR_SESSION_COMMANDS = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
        .add(SKIP_BACK).add(SKIP_FORWARD).build()

    /**
     * What [controller] gets. A car: the library and the buttons. Anything else: what it had before there was a library, so it
     * can neither look through it nor load something.
     */
    fun connect(session: MediaSession, controller: MediaSession.ControllerInfo, buttons: List<CommandButton>): ListenableFuture<MediaSession.ConnectionResult> {
        if (isCar(controller)) return Futures.immediateFuture(
            MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailablePlayerCommands(CAR_PLAYER_COMMANDS).setAvailableSessionCommands(CAR_SESSION_COMMANDS).setMediaButtonPreferences(buttons).build()
        )
        val usual = PlaybackAccess.onConnectAsync(session, controller).get()   // answers at once
        if (!usual.isAccepted) return Futures.immediateFuture(usual)
        // A car reads its buttons from the notification of the player, so that one can have the two skip buttons. It shows them
        // only while a car is connected, see PlaybackService.carsChanged
        val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.let {
            if (session.isMediaNotificationController(controller)) it.buildUpon().add(SKIP_BACK).add(SKIP_FORWARD).build() else it
        }
        return Futures.immediateFuture(
            MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailablePlayerCommands(usual.availablePlayerCommands).setAvailableSessionCommands(commands).build()
        )
    }

    /** "Skip back 10 seconds" and "Skip forward 30 seconds", with the amounts of the app in their names and, where there is one, in their icons. */
    fun buttons(backSeconds: Int, forwardSeconds: Int): List<CommandButton> = listOf(
        CommandButton.Builder(
            when (backSeconds) {
                5 -> CommandButton.ICON_SKIP_BACK_5; 10 -> CommandButton.ICON_SKIP_BACK_10; 15 -> CommandButton.ICON_SKIP_BACK_15
                30 -> CommandButton.ICON_SKIP_BACK_30; else -> CommandButton.ICON_SKIP_BACK
            }
        ).setDisplayName("Skip back $backSeconds seconds").setSessionCommand(SKIP_BACK).setSlots(CommandButton.SLOT_BACK_SECONDARY).build(),
        CommandButton.Builder(
            when (forwardSeconds) {
                5 -> CommandButton.ICON_SKIP_FORWARD_5; 10 -> CommandButton.ICON_SKIP_FORWARD_10; 15 -> CommandButton.ICON_SKIP_FORWARD_15
                30 -> CommandButton.ICON_SKIP_FORWARD_30; else -> CommandButton.ICON_SKIP_FORWARD
            }
        ).setDisplayName("Skip forward $forwardSeconds seconds").setSessionCommand(SKIP_FORWARD).setSlots(CommandButton.SLOT_FORWARD_SECONDARY).build()
    )
}

/**
 * What the session answers to a car (§7.12). The lists come from [CarLibrary]; playing goes to the service through [Host], the way
 * a tap on the phone does.
 */
@OptIn(UnstableApi::class)
class CarSession(private val library: CarLibrary, private val scope: CoroutineScope, private val host: Host) : MediaLibrarySession.Callback {

    interface Host {
        /** The buttons for a car, with the amounts of the app as they are now. */
        fun carButtons(): List<CommandButton>

        /** A car connected or left. */
        fun carsChanged()

        fun skipBack()
        fun skipForward()
    }

    override fun onConnectAsync(session: MediaSession, controller: MediaSession.ControllerInfo): ListenableFuture<MediaSession.ConnectionResult> =
        CarAccess.connect(session, controller, host.carButtons())

    override fun onPostConnect(session: MediaSession, controller: MediaSession.ControllerInfo) {
        if (CarAccess.isCar(controller)) host.carsChanged()
    }

    override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
        if (CarAccess.isCar(controller)) host.carsChanged()
    }

    override fun onCustomCommand(
        session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle
    ): ListenableFuture<SessionResult> {
        when (customCommand.customAction) {
            CarAccess.SKIP_BACK.customAction    -> host.skipBack()
            CarAccess.SKIP_FORWARD.customAction -> host.skipForward()
            else                                -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    /** What the car asks to play goes to the player as it is: SessionPlayer hands it to the service, which decides what it means. */
    override fun onAddMediaItems(
        mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>
    ): ListenableFuture<List<MediaItem>> =
        if (CarAccess.isCar(controller)) Futures.immediateFuture(mediaItems) else Futures.immediateFailedFuture(UnsupportedOperationException())

    // ── The library ───────────────────────────────────────────────────────────

    override fun onGetLibraryRoot(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?
    ): ListenableFuture<LibraryResult<MediaItem>> {
        if (!CarAccess.isCar(browser)) return denied()
        rootLimits[browser.packageName] = params?.extras?.getInt(MediaConstants.EXTRAS_KEY_ROOT_CHILDREN_LIMIT, CarLibrary.DEFAULT_ROOT_LIMIT)
            ?.takeIf { it > 0 } ?: CarLibrary.DEFAULT_ROOT_LIMIT
        // Episodes as a list, and what holds them as a list too: names matter here, and the app has no pictures for a car to fetch
        val style = Bundle().apply {
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
        }
        return Futures.immediateFuture(LibraryResult.ofItem(library.root(), LibraryParams.Builder().setExtras(style).build()))
    }

    /** How many tabs each car said it shows, by its package. */
    private val rootLimits = mutableMapOf<String, Int>()

    override fun onGetChildren(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        if (!CarAccess.isCar(browser)) return denied()
        return answer {
            val children = library.children(parentId, rootLimits[browser.packageName] ?: CarLibrary.DEFAULT_ROOT_LIMIT)
            if (children == null) LibraryResult.ofError(SessionError.ERROR_BAD_VALUE) else LibraryResult.ofItemList(paged(children, page, pageSize), params)
        }
    }

    override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> {
        if (!CarAccess.isCar(browser)) return denied()
        return answer { library.item(mediaId)?.let { LibraryResult.ofItem(it, null) } ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE) }
    }

    override fun onSearch(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?
    ): ListenableFuture<LibraryResult<Void>> {
        if (!CarAccess.isCar(browser)) return denied()
        scope.launch {
            val count = runCatching { library.search(query).size }.getOrDefault(0)
            session.notifySearchResultChanged(browser, query, count, params)
        }
        return Futures.immediateFuture(LibraryResult.ofVoid())
    }

    override fun onGetSearchResult(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        if (!CarAccess.isCar(browser)) return denied()
        return answer { LibraryResult.ofItemList(paged(library.search(query), page, pageSize), params) }
    }

    private fun <T : Any> denied(): ListenableFuture<LibraryResult<T>> = Futures.immediateFuture(LibraryResult.ofError<T>(SessionError.ERROR_PERMISSION_DENIED))

    /** A car that asks page by page gets the list in pages. Android Auto asks for all of it at once. */
    private fun paged(items: List<MediaItem>, page: Int, pageSize: Int): List<MediaItem> =
        if (pageSize <= 0 || pageSize == Int.MAX_VALUE || page < 0) items else items.drop(page.toLong().times(pageSize).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).take(pageSize)

    private fun <T : Any> answer(block: suspend () -> LibraryResult<T>): ListenableFuture<LibraryResult<T>> {
        val future = SettableFuture.create<LibraryResult<T>>()
        scope.launch {
            try {
                future.set(block())
            } catch (e: CancellationException) {
                future.set(LibraryResult.ofError<T>(SessionError.ERROR_UNKNOWN))
                throw e
            } catch (e: Exception) {
                AppLog.e("WP.Car", "The library could not be read", e)
                future.set(LibraryResult.ofError<T>(SessionError.ERROR_IO))
            }
        }
        return future
    }
}
