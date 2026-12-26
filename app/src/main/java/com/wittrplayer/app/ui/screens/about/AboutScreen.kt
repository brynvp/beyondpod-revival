package com.wittrplayer.app.ui.screens.about

import androidx.compose.foundation.layout.fillMaxWidth
import com.wittrplayer.app.ui.components.CARD_GAP
import com.wittrplayer.app.ui.components.SectionCard
import com.wittrplayer.app.ui.BuildNotes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.BuildConfig
import com.wittrplayer.app.ui.frame.clearOfPlayer

private const val PROJECT_URL = "https://github.com/wittrplayer/wittrplayer"

/** The credit to the original app below is the only place in the app that names it. */
@Composable
fun AboutScreen(navController: NavController) {
    val uriHandler = LocalUriHandler.current
    AboutScaffold("About", navController) { modifier ->
        Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).clearOfPlayer().padding(vertical = CARD_GAP / 2)) {
            SectionCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("WittrPlayer", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text("made by a listener", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(16.dp))
            Text("Hello to Jason Isaacs.", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            Text(
                "Inspired by the now-defunct BeyondPod",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            TextButton(onClick = { runCatching { uriHandler.openUri(PROJECT_URL) } }) { Text("Project on GitHub") }
            TextButton(onClick = { navController.navigate(Screen.Licences.route) }) { Text("Open-source licences") }
            TextButton(onClick = { navController.navigate(Screen.LicenceText.createRoute(Licence.GPL)) }) { Text("Licence: GPL-3.0") }
            Spacer(Modifier.height(8.dp))
            Text(BuildNotes.google(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                "Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE}) · ${BuildConfig.BUILD_TIME}\n" +
                    "Copyright © 2026 Bryn van Peer and WittrPlayer contributors\nFree software under the GPL-3.0-or-later, without any warranty",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
            }
        }
    }
}
