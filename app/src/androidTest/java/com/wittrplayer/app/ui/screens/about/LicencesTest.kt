package com.wittrplayer.app.ui.screens.about

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wittrplayer.app.cast.CastSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The build writes the list, so this fails when a build change loses it. */
@RunWith(AndroidJUnit4::class)
class LicencesTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun everyLicence_hasATextOrALink() = Licence.entries.forEach {
        assertTrue(it.id, it.url != null || it.readText(context).length > 1000)
    }

    @Test
    fun theLibrariesInTheApp_areListed() {
        val groups = LibraryGroup.readAll(context)
        val licences = groups.associate { it.name to it.licence }
        assertEquals(Licence.APACHE, licences["androidx.media3"])
        assertEquals(Licence.APACHE, licences["com.squareup.okhttp3"])
        // Only the "play" build may have anything proprietary in it
        assertEquals(if (CastSupport.IS_AVAILABLE) setOf("com.google.android.gms") else emptySet<String>(),
            groups.filter { it.licence == Licence.ANDROID_SDK }.map { it.name }.toSet())
        assertTrue(groups.any { it.name == "androidx.datastore" && it.licence == Licence.BSD })
        assertTrue(groups.sumOf { it.libraries.size } > 100)
    }
}
