package com.wittrplayer.app.service

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** "Stop playing when I close the app" (§7.6). Closing means swiping the app away from the recent apps. */
object StopWhenClosed {
    /** Never while casting: the episode plays on the other device, which the user did not close. */
    fun stops(isSettingOn: Boolean, isCasting: Boolean): Boolean = isSettingOn && !isCasting

    /** The settings of the app, for what Hilt cannot inject. */
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Settings {
        val dataStore: DataStore<Preferences>
    }
}
