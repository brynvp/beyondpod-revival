package com.wittrplayer.app.ui

import android.content.ClipboardManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.wittrplayer.app.data.network.Lookup
import com.wittrplayer.app.service.FailureReasons
import com.wittrplayer.app.ui.components.FailureMessage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.net.ConnectException

class FailureMessageTest {

    @get:Rule val compose = createComposeRule()

    @Test
    fun copyAddress_copiesOnlyTheNameOfTheServer() {
        val reason = FailureReasons.forNoAnswer(ConnectException(), "pscrb.fm", Lookup.BLOCKED)
        compose.setContent { FailureMessage("Download failed", reason) }
        compose.onNodeWithText("Download failed. $reason").assertIsDisplayed()
        compose.onNodeWithText("Copy address").performClick()
        compose.runOnIdle {   // on the main thread, as Android 8 wants for the clipboard
            val clipboard = InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(ClipboardManager::class.java)
            assertEquals("pscrb.fm", clipboard.primaryClip!!.getItemAt(0).text.toString())
        }
    }

    @Test
    fun otherReasons_haveNothingToCopy() {
        compose.setContent { FailureMessage("Download failed", FailureReasons.forSilence("a.test")) }
        compose.onNodeWithText("Copy address").assertDoesNotExist()
    }
}
