package com.wittrplayer.app.ui.screens.about

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.wittrplayer.app.ui.navigation.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** A licence of the app or one of its libraries. The build writes the texts and the list of libraries, see app/build.gradle.kts. */
enum class Licence(val id: String, val title: String, val url: String? = null) {
    /** The licence of WittrPlayer itself. */
    GPL("LICENSE", "GNU General Public License 3.0"),
    APACHE("Apache-2.0", "Apache License 2.0"),
    BSD("BSD-3-Clause", "BSD 3-Clause License"),
    MPL("MPL-2.0", "Mozilla Public License 2.0", "https://www.mozilla.org/MPL/2.0/"),
    ANDROID_SDK("Android-SDK", "Android Software Development Kit License", "https://developer.android.com/studio/terms.html");

    fun readText(context: Context): String = context.assets.open("licences/${if (this == GPL) id else "$id.txt"}").use { it.readBytes().decodeToString() }
}

/** Libraries of one publisher under one licence. */
data class LibraryGroup(val name: String, val licence: Licence, val libraries: List<String>) {
    companion object {
        fun readAll(context: Context): List<LibraryGroup> {
            val json = JSONArray(context.assets.open("licences/libraries.json").use { it.readBytes().decodeToString() })
            return List(json.length()) { index ->
                val group = json.getJSONObject(index)
                val libraries = group.getJSONArray("libraries")
                LibraryGroup(
                    group.getString("group"),
                    Licence.entries.first { it.id == group.getString("licence") },
                    List(libraries.length()) { libraries.getString(it) }
                )
            }
        }
    }
}

@Composable
fun LicencesScreen(navController: NavController) = AboutScaffold("Open-source licences", navController) { modifier ->
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val groups by produceState(emptyList<LibraryGroup>()) { value = withContext(Dispatchers.IO) { LibraryGroup.readAll(context) } }
    LazyColumn(modifier.fillMaxSize()) {
        item {
            Text(
                "WittrPlayer is built with these libraries. Tap one to read its licence.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp)
            )
        }
        items(groups, key = { it.name + it.licence }) { group ->
            Column(
                Modifier.fillMaxWidth().clickable {
                    val url = group.licence.url
                    if (url == null) navController.navigate(Screen.LicenceText.createRoute(group.licence)) else runCatching { uriHandler.openUri(url) }
                }.padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(group.name, style = MaterialTheme.typography.bodyLarge)
                Text(group.licence.title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                Text(
                    group.libraries.joinToString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider(thickness = 0.5.dp)
        }
    }
}

@Composable
fun LicenceTextScreen(navController: NavController, licence: Licence) = AboutScaffold(licence.title, navController) { modifier ->
    val context = LocalContext.current
    val paragraphs by produceState(emptyList<String>()) {
        value = withContext(Dispatchers.IO) { licence.readText(context).split(Regex("\\n\\s*\\n")) }
    }
    SelectionContainer(modifier) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            items(paragraphs) {
                Text(it.trim('\n'), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(vertical = 6.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AboutScaffold(title: String, navController: NavController, content: @Composable (Modifier) -> Unit) = Scaffold(
    topBar = {
        TopAppBar(
            title = { Text(title, fontWeight = FontWeight.SemiBold) },
            navigationIcon = {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
        )
    }
) { innerPadding -> content(Modifier.padding(innerPadding)) }
