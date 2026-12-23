package com.wittrplayer.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/** Opens the navigation drawer. AppShell provides it. */
val LocalOpenMenu = staticCompositionLocalOf<() -> Unit> { {} }

/** For the title bar of a screen in the drawer. Other screens have a back button there. Each screen draws its own bar. */
@Composable
fun MenuButton() {
    IconButton(onClick = LocalOpenMenu.current) { Icon(Icons.Default.Menu, contentDescription = "Open menu") }
}
