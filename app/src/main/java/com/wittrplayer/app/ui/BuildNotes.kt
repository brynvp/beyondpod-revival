package com.wittrplayer.app.ui

import com.wittrplayer.app.BuildConfig

/**
 * What the app says about itself that differs between the two builds: "play", with Google Cast, and "foss", without anything
 * of Google. The texts are here so that both are tested, whichever build runs the tests.
 */
object BuildNotes {
    val isPlay: Boolean get() = BuildConfig.FLAVOR == "play"

    /**
     * On the Backup screen. A backup holds the addresses of the feeds, and the address of a private feed holds its key. The
     * automatic backups are in Download, where they survive an uninstall, as plain files.
     */
    fun backups(isPlay: Boolean = this.isPlay): String =
        "Backups contain the addresses of your private podcasts, including their keys. Whoever can read a backup can listen to " +
            "those podcasts, so keep backups where others cannot read them. " +
            if (isPlay) "Android's own backup to your Google account contains them too, if you have it switched on."
            else "This version takes no part in Android's own backup to a Google account."

    /** On the About screen. The app itself has no telemetry in either build. */
    fun google(isPlay: Boolean = this.isPlay): String =
        if (isPlay) "WittrPlayer collects nothing about you or what you listen to. This version includes Google's Cast library, " +
            "which does its own logging to Google. The version on F-Droid contains no code of Google."
        else "WittrPlayer collects nothing about you or what you listen to. This version contains no code of Google, so it has no Cast."
}
