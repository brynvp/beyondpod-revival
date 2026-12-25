package com.wittrplayer.app.ui.screens.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.unit.sp
import com.wittrplayer.app.ui.components.CARD_GAP
import com.wittrplayer.app.ui.components.SectionCard
import com.wittrplayer.app.ui.theme.LocalFrameColors
import com.wittrplayer.app.ui.theme.DarkFrame
import com.wittrplayer.app.SystemBarIcons

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.data.backup.BackupStorage
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.wittrplayer.app.data.settings.OnboardingStep
import com.wittrplayer.app.ui.components.ImportSummary
import com.wittrplayer.app.ui.components.ImportSummaryViewModel
import com.wittrplayer.app.ui.navigation.Screen

/**
 * The welcome on the first start. Every step can be skipped. It comes back at the same step until the user finishes or skips it.
 *
 * @param onFinished gets the screen to open, or null for the usual first screen
 */
@Composable
fun OnboardingScreen(viewModel: OnboardingViewModel, onFinished: (Screen?) -> Unit) {
    val context = LocalContext.current
    // Below Android 13 there is no permission to ask for
    val steps = remember {
        val isAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        OnboardingStep.entries.filter { it != OnboardingStep.NOTIFICATIONS || !isAllowed }
    }
    val stored = viewModel.step.collectAsState().value ?: return
    // The step for notifications is gone when the user allowed them just before the app was closed
    val index = steps.indexOfFirst { it >= stored }
    val step = steps[index]
    fun next() = viewModel.goTo(steps[(index + 1).coerceAtMost(steps.lastIndex)])
    BackHandler(enabled = index > 0) { viewModel.goTo(steps[index - 1]) }

    val frame = LocalFrameColors.current
    SystemBarIcons(isNavigationOnDark = frame === DarkFrame)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // The same bar as every screen has, so the welcome looks like the app that follows it
        Row(
            Modifier.fillMaxWidth().background(frame.bar)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                .heightIn(min = 60.dp).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("WittrPlayer", color = frame.onDark, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = { onFinished(null) }, Modifier.heightIn(min = 48.dp)) { Text("Skip", color = frame.onDark) }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(vertical = CARD_GAP / 2)
        ) {
            SectionCard {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    when (step) {
                        OnboardingStep.WELCOME       -> Welcome(::next)
                        OnboardingStep.DOWNLOADS     -> Downloads(viewModel, ::next)
                        OnboardingStep.NOTIFICATIONS -> Notifications(::next)
                        OnboardingStep.START         -> Start(viewModel, onFinished)
                    }
                }
            }
        }
        Text(
            "Step ${index + 1} of ${steps.size}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterHorizontally).navigationBarsPadding().padding(vertical = 12.dp)
        )
    }
}

@Composable
private fun Title(text: String) = Text(
    text,
    style = MaterialTheme.typography.headlineSmall,
    fontWeight = FontWeight.SemiBold,
    modifier = Modifier.semantics { heading() }
)

@Composable
private fun Body(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge)

@Composable
private fun ColumnScope.Next(text: String, onClick: () -> Unit) {
    Spacer(Modifier.height(8.dp))
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(text) }
}

@Composable
private fun ColumnScope.Welcome(onNext: () -> Unit) {
    Title("Welcome to WittrPlayer")
    Body("A podcast player that downloads new episodes for you, keeps them in the order you like and plays them without a connection.")
    Body("It is free, has no ads and needs no account. Nothing about what you listen to is collected.")
    Next("Get started", onNext)
}

@Composable
private fun ColumnScope.Downloads(viewModel: OnboardingViewModel, onNext: () -> Unit) {
    val isWifiOnly by viewModel.isWifiOnly.collectAsState()
    Title("Downloads and backups")
    Row(
        Modifier.fillMaxWidth().toggleable(isWifiOnly, role = Role.Switch, onValueChange = viewModel::setWifiOnly).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text("Download on Wi-Fi only", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(
                if (isWifiOnly) "New episodes wait for Wi-Fi." else "New episodes also use mobile data.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = isWifiOnly, onCheckedChange = null)   // the row handles the tap
    }
    Body(
        "Your podcasts, settings and listening history are backed up automatically to ${BackupStorage.DEFAULT_FOLDER}, " +
            "where they stay if you uninstall the app." +
            if (viewModel.asksForDownload) " That needs access to storage, which the app asks for after this." else ""
    )
    Body("You can change both later in Settings.")
    Next("Next", onNext)
}

@Composable
private fun ColumnScope.Notifications(onNext: () -> Unit) {
    // Whatever the answer is, the app works. Settings has a way to Android's notification settings.
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onNext() }
    Title("Notifications")
    Body("With your permission, the app tells you when new episodes arrive, when a download finishes or fails, and when a backup could not be made.")
    Body("You can switch each of them off in Settings.")
    Next("Allow notifications") {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    TextButton(onClick = onNext, modifier = Modifier.fillMaxWidth()) { Text("Not now") }
}

@Composable
private fun ColumnScope.Start(viewModel: OnboardingViewModel, onFinished: (Screen?) -> Unit) {
    val import by viewModel.import.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let(viewModel::importOpml) }
    val state = import
    val hasImport = viewModel.hasImport.collectAsState().value ?: return
    if (state is ImportState.Done || hasImport && state !is ImportState.Running) {
        Title("Your podcasts")
        val summary: ImportSummaryViewModel = hiltViewModel()
        val shown by summary.state.collectAsState()
        if (shown == null) Body((state as? ImportState.Done)?.message.orEmpty()) else ImportSummary(onOpen = null, viewModel = summary)
        Next("Show my podcasts") { onFinished(Screen.AllPublished) }
        return
    }
    Title("Add your podcasts")
    Body("Coming from BeyondPod or another player? Export your podcasts there as an OPML file, and import it here. Categories come along.")
    if (state is ImportState.Failed) Text(state.message, color = MaterialTheme.colorScheme.error)
    val isIdle = state !is ImportState.Running
    Button(onClick = { picker.launch("*/*") }, enabled = isIdle, modifier = Modifier.fillMaxWidth()) {
        if (isIdle) Text("Import an OPML file") else CircularProgressIndicator(Modifier.height(20.dp).width(20.dp), strokeWidth = 2.dp)
    }
    OutlinedButton(onClick = { onFinished(Screen.PodcastSearch) }, enabled = isIdle, modifier = Modifier.fillMaxWidth()) {
        Text("Search for podcasts")
    }
    OutlinedButton(onClick = { onFinished(null) }, enabled = isIdle, modifier = Modifier.fillMaxWidth()) {
        Text("Start with what's there")
    }
    Body("Kermode & Mayo's Take is there to begin with. You can unsubscribe from it like from any other podcast.")
}
