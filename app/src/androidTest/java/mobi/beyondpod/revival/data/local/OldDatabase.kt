package mobi.beyondpod.revival.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject

/** A database as version [version] of the schema made it, without rows. */
fun createOldDatabase(context: Context, dbName: String, version: Int): SQLiteDatabase {
    val json = InstrumentationRegistry.getInstrumentation().context.assets
        .open("${BeyondPodDatabase::class.java.name}/$version.json")
        .bufferedReader().use { it.readText() }
    val schema = JSONObject(json).getJSONObject("database")
    val db = context.openOrCreateDatabase(dbName, 0, null)

    val entities = schema.getJSONArray("entities")
    for (i in 0 until entities.length()) {
        val entity = entities.getJSONObject(i)
        val table = entity.getString("tableName")
        db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
        val indices = entity.optJSONArray("indices") ?: continue
        for (j in 0 until indices.length()) {
            db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
        }
    }
    val setup = schema.getJSONArray("setupQueries")
    for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
    db.version = version
    return db
}

/** Inserts a row, filling required columns that [values] does not name with an empty value. */
fun SQLiteDatabase.insertRow(table: String, values: Map<String, String>) {
    val row = values.toMutableMap()
    rawQuery("PRAGMA table_info(`$table`)", null).use { c ->
        while (c.moveToNext()) {
            val name = c.getString(1)
            val required = c.getInt(3) == 1 && c.isNull(4)
            if (required && name !in row) row[name] = if (c.getString(2) == "TEXT") "''" else "0"
        }
    }
    execSQL("INSERT INTO `$table` (${row.keys.joinToString { "`$it`" }}) VALUES (${row.values.joinToString()})")
}
