package com.wittrplayer.app.data.network

import android.os.Build
import com.wittrplayer.app.BuildConfig

/**
 * Sent with every request the app makes: feeds, artwork, search and downloads. The Android version has to be in it: some
 * servers, NPR's among them, refuse a client that gives only a name and a version (error 403).
 */
val USER_AGENT = "WittrPlayer/${BuildConfig.VERSION_NAME} (Android ${Build.VERSION.RELEASE})"
