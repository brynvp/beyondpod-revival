package mobi.beyondpod.revival.service

import kotlinx.coroutines.flow.MutableStateFlow

/** Why something did not play. Written by [PlaybackService], shown by AppShell as soon as the app is on screen. */
object PlaybackMessages {
    val message = MutableStateFlow<String?>(null)
}
