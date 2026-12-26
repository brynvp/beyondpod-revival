package com.wittrplayer.app.service

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Every notification of the app is built by `phoneNotification`, which keeps it on the phone. A car may only show notifications meant
 * for the driver, so a notification built in another way could break that rule without anyone noticing.
 */
class PhoneNotificationsTest {

    @Test
    fun `no notification is built in another way`() {
        val sources = listOf("main", "play", "foss").flatMap { File("src/$it/java").walk() }.filter { it.extension == "kt" }
        val builders = sources.flatMap { file ->
            file.readLines().filter { Regex("\\bNotification(Compat)?\\.Builder\\(").containsMatchIn(it) }.map { "${file.name}: ${it.trim()}" }
        }
        assertEquals(
            listOf("PlaybackNotificationManager.kt: NotificationCompat.Builder(context, channelId).setColor(ShownColours.current.notification).setLocalOnly(true)"),
            builders
        )
    }
}
