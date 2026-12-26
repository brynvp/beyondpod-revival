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

    /**
     * What the app says about data, on the About screen and, word for word, in the README. It says what is so today and what would
     * have to be true of any change, not that nothing can ever change: that is the owner's decision (CLAUDE.md).
     */
    const val DATA = "WittrPlayer collects no data about you or what you listen to. It has no tracking, no analytics and no advertising. " +
        "If that ever changes, it will be something you switch on yourself, off by default, announced in the release notes and visible " +
        "in the source code. The F-Droid build will always stay free of it."

    /** On the About screen: [DATA], then what this build has of Google. */
    fun google(isPlay: Boolean = this.isPlay): String =
        if (isPlay) "$DATA\n\nThis version includes Google's Cast library, which does its own logging to Google. The version on F-Droid " +
            "contains no code of Google."
        else "$DATA\n\nThis version contains no code of Google, so it has no Cast."
}
