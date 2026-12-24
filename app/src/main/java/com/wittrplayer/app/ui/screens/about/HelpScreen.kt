package com.wittrplayer.app.ui.screens.about

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController

/** A placeholder. The texts are written when the app is finished, see "Known Gaps" in CLAUDE.md. */
@Composable
fun HelpScreen(navController: NavController) = AboutScaffold("Help", navController) { modifier ->
    Box(modifier.fillMaxSize().padding(32.dp), Alignment.Center) {
        Text("Help will be added in a later version.", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}
