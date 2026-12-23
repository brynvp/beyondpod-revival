package com.wittrplayer.app.ui.theme

import androidx.compose.ui.graphics.Color

// ── WittrPlayer palette (§12) ──────────────────────────────────────────────
val WittrPlayerBlue      = Color(0xFF1565C0)
val WittrPlayerBlueDark  = Color(0xFF003C8F)
val WittrPlayerBlueLight = Color(0xFF5E92F3)
val WittrPlayerOrange    = Color(0xFFFF6D00)   // Accent / action

// ── Dark surface palette ──────────────────────────────────────────────────────
val SurfaceDark        = Color(0xFF121212)
val SurfaceVariantDark = Color(0xFF1E1E1E)
val OnSurfaceDark      = Color(0xFFE0E0E0)

// ── Episode state indicators ──────────────────────────────────────────────────
val EpisodeNew         = WittrPlayerBlue       // Blue left border for NEW episodes
val EpisodeInProgress  = WittrPlayerOrange     // Orange left border for IN_PROGRESS
val EpisodePlayed      = Color(0xFF616161)   // Greyed-out for PLAYED
val EpisodeStarred     = Color(0xFFFFD600)   // Gold star