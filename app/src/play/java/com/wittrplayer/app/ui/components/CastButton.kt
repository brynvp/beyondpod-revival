// Copyright (C) 2026 Bryn van Peer and WittrPlayer contributors
// Licensed under the GPL-3.0-or-later, with an additional permission to combine it with Google Play services and the Google Cast SDK.
// See LICENSE.

package com.wittrplayer.app.ui.components

import androidx.annotation.OptIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.media3.cast.MediaRouteButton
import androidx.media3.common.util.UnstableApi

/**
 * Chooses a Cast device, or disconnects from it. Shows nothing without Google Play services.
 *
 * This is the button of Media3, drawn by Compose. The classic MediaRouteButton view crashed inside Compose, because it
 * derives its colors from the theme of the activity.
 */
@OptIn(UnstableApi::class)
@Composable
fun CastButton(tint: Color = LocalContentColor.current) {
    CompositionLocalProvider(LocalContentColor provides tint) { MediaRouteButton() }
}
