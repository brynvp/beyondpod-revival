package com.wittrplayer.app.ui.screens.onboarding

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import com.wittrplayer.app.data.backup.BackupStorage
import com.wittrplayer.app.data.repository.DownloadTestBed
import com.wittrplayer.app.data.repository.ImportStatus
import com.wittrplayer.app.data.repository.OpmlImporter
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.OnboardingStep
import com.wittrplayer.app.data.settings.downloadOnWifiOnly
import com.wittrplayer.app.domain.usecase.feed.ImportOpmlUseCase
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Android can close the app at every step of the welcome. Only the settings and the database are left then. */
@OptIn(ExperimentalTestApi::class)
class OnboardingResumeTest {

    @get:Rule val compose = createComposeRule()
    private val bed = DownloadTestBed()
    private val viewModels = mutableListOf<OnboardingViewModel>()
    private var viewModel by mutableStateOf(newViewModel())

    @After
    fun close() {
        runBlocking { viewModels.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() } }   // they read the database
        bed.close()
    }

    private fun newViewModel(): OnboardingViewModel {
        val status = ImportStatus(bed.db.importDao(), bed.db.feedDao(), bed.settings)
        val importer = OpmlImporter(ImportOpmlUseCase(bed.feeds), WorkManager.getInstance(bed.context), status, bed.context)
        return OnboardingViewModel(bed.settings, importer, status, BackupStorage(bed.context)).also(viewModels::add)
    }

    private fun waitFor(text: String) = compose.waitUntilAtLeastOneExists(hasText(text), 5_000)

    /** Nothing of the old screen or its view model is left. */
    private fun closeAndOpen() { viewModel = newViewModel() }

    private fun next(button: String) = compose.onNodeWithText(button).performScrollTo().performClick()

    @Test
    fun everyStep_comesBackWithTheChoicesMade() {
        compose.setContent { key(viewModel) { OnboardingScreen(viewModel) { } } }
        waitFor("Welcome to WittrPlayer")
        closeAndOpen()
        waitFor("Welcome to WittrPlayer")
        next("Get started")
        waitFor("Downloads and backups")
        compose.onNode(isToggleable()).performClick()
        waitFor("New episodes also use mobile data.")
        closeAndOpen()
        waitFor("New episodes also use mobile data.")
        compose.onNode(isToggleable()).assertIsOff()
        next("Next")
        waitFor("Add your podcasts")   // the permission is granted in tests, so there is no step for it
        closeAndOpen()
        waitFor("Add your podcasts")
        runBlocking { assertEquals(false, bed.settings.data.first().downloadOnWifiOnly) }
    }

    @Test
    fun aStepThatIsNotNeededAnyMore_isSkipped() {
        runBlocking { bed.settings.edit { it[AppSettings.ONBOARDING_STEP] = OnboardingStep.NOTIFICATIONS.name } }
        compose.setContent { OnboardingScreen(viewModel) { } }
        waitFor("Add your podcasts")
    }

    @Test
    fun anImport_isKnownAfterTheAppWasClosed() = runBlocking {
        assertEquals(false, viewModel.hasImport.filterNotNull().first())
        bed.feeds.importFromOpml("<opml><body><outline type=\"rss\" text=\"A\" xmlUrl=\"${bed.server.url("/a")}\"/></body></opml>").getOrThrow()
        closeAndOpen()
        assertTrue(viewModel.hasImport.filterNotNull().first())
    }

    @Test
    fun finishing_endsItForGood() = runBlocking {
        viewModel.goTo(OnboardingStep.START)
        viewModel.finish()
        val prefs = bed.settings.data.first { it[AppSettings.ONBOARDING_DONE] == true }
        assertNull(prefs[AppSettings.ONBOARDING_STEP])
        closeAndOpen()
        assertTrue(viewModel.isDone.filterNotNull().first())
    }
}
