package com.wittrplayer.app.data.network

import com.wittrplayer.app.BuildConfig

/** Sent with every request the app makes: feeds, artwork, search and downloads. */
const val USER_AGENT = "WittrPlayer/${BuildConfig.VERSION_NAME}"
