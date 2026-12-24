package com.wittrplayer.app.data.local

import androidx.sqlite.db.SupportSQLiteDatabase

/** The place of categories and podcasts in their lists: `sortOrder`, from 1. Podcasts have one row of numbers for all categories. */
object ListOrder {
    /**
     * Gives everything the number of the place where the lists showed it until now, so that nothing moves and new ones can go
     * after it. Before version 18 nearly every number was 0, and the lists fell back to the names.
     */
    fun numberAsShown(db: SupportSQLiteDatabase) {
        for ((table, name) in listOf("categories" to "name", "feeds" to "title")) {
            val ids = db.query("SELECT id FROM $table ORDER BY sortOrder, $name, id").use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }
            ids.forEachIndexed { index, id -> db.execSQL("UPDATE $table SET sortOrder = ? WHERE id = ?", arrayOf<Any>(index + 1, id)) }
        }
    }
}
