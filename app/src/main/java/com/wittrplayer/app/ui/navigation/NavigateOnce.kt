package com.wittrplayer.app.ui.navigation

import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController

/**
 * Opens [route] for a tap on the screen that is in front. A second tap while that screen is already making room does nothing:
 * without this a double tap opened the same screen twice, and Back had to be pressed twice.
 *
 * Only for taps. Something that opens a screen by itself, after work that can end while the app is in the background, uses
 * `navigate`, which also works then.
 */
fun NavController.navigateOnce(route: String) {
    if (currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) navigate(route)
}
