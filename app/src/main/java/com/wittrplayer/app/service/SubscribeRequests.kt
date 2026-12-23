package com.wittrplayer.app.service

import kotlinx.coroutines.flow.MutableStateFlow

/** A link to a podcast that was opened with the app or shared to it. MainActivity sets it, AddFeedScreen previews it. */
object SubscribeRequests {
    val link = MutableStateFlow<String?>(null)
}
