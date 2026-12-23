package com.wittrplayer.app.cast

import android.content.Context

/** This build has no Google Cast. */
object CastSupport {
    const val IS_AVAILABLE = false

    @Suppress("UNUSED_PARAMETER")
    fun create(context: Context): CastDevice? = null
}
