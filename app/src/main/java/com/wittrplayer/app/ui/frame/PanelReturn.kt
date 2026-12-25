package com.wittrplayer.app.ui.frame

import androidx.compose.runtime.saveable.Saver

/**
 * Remembers from which panel a screen was opened, so that closing the screen leads back to that panel, open. A second Back then closes
 * the panel. Screens are known by the ID of their place in the navigation, which is new for every time a screen is opened.
 */
class PanelReturn internal constructor(screens: List<String> = emptyList(), from: Map<String, Panel> = emptyMap()) {
    /** The screens that are open, the oldest first. */
    private var screens = screens
    private val from = from.toMutableMap()

    /**
     * Call when another screen is in front.
     *
     * @param id the screen in front
     * @param below the screen that Back leads to from there, or null for the first one
     * @param openPanel the panel that is open at this moment
     * @return the panel that has to be open now
     */
    fun onScreen(id: String, below: String?, openPanel: Panel?): Panel? {
        if (screens.lastOrNull() == id) return openPanel   // the same screen, after rotating the phone
        val place = screens.indexOf(id)
        val panel = if (place >= 0) {
            // Back to a screen that was open: the one that stood on it decides
            val closed = screens[place + 1]
            screens = screens.take(place + 1)
            from[closed]
        } else {
            // A new screen. Whatever opens one closes the panel, such as "Episode details" in a menu
            screens = screens.take(screens.indexOf(below) + 1) + id
            if (openPanel != null) from[id] = openPanel
            null
        }
        from.keys.retainAll(screens.toSet())
        return panel
    }

    companion object {
        val Saver = Saver<PanelReturn, List<String>>(
            save = { it.screens.map { id -> "${it.from[id]?.name.orEmpty()}:$id" } },
            restore = { saved ->
                val pairs = saved.map { it.substringAfter(':') to it.substringBefore(':') }
                PanelReturn(pairs.map { it.first }, pairs.filter { it.second.isNotEmpty() }.associate { it.first to Panel.valueOf(it.second) })
            }
        )
    }
}
