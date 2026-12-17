package com.mehedee.myra.tv.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.mehedee.myra.tv.data.db.MyraDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Builds a version 1 database from its exported schema; Room validates the result on open. */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {
  private fun JsonElement.text(key: String) = jsonObject.getValue(key).jsonPrimitive.content

  private fun create(file: File, version: Int = 1, fill: (SQLiteDatabase) -> Unit = ::version1Rows) {
    val schema = Json.parseToJsonElement(File("schemas/${MyraDatabase::class.java.name}/$version.json").readText())
      .jsonObject.getValue("database").jsonObject
    SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
      for (entity in schema.getValue("entities").jsonArray) {
        val table = entity.text("tableName")
        db.execSQL(entity.text("createSql").replace("\${TABLE_NAME}", table))
        for (index in entity.jsonObject["indices"]?.jsonArray.orEmpty()) {
          db.execSQL(index.text("createSql").replace("\${TABLE_NAME}", table))
        }
      }
      for (query in schema.getValue("setupQueries").jsonArray) db.execSQL(query.jsonPrimitive.content)
      fill(db)
      db.version = version
    }
  }

  private fun version1Rows(db: SQLiteDatabase) {
    db.execSQL(
      "INSERT INTO sources (id, name, url, position, lastScan, failedFolders, consecutiveFailures) " +
        "VALUES ('s', 'Media', 'http://x/', 0, 7, 0, 0)"
    )
    db.execSQL("INSERT INTO personal VALUES ('watchlist', '[\"movie|dune|2021\"]')")
  }

  private val tables = listOf("sources", "files", "folders", "titles", "history", "personal")

  private fun rows(cursor: Cursor): List<Map<String, String?>> = cursor.use {
    buildList {
      while (cursor.moveToNext()) add(cursor.columnNames.indices.associate { i -> cursor.getColumnName(i) to cursor.getString(i) })
    }
  }

  @Test
  fun aFilledVersion2KeepsEverythingAndGainsAnEmptyLibrary() = runBlocking<Unit> {
    val context: Context = ApplicationProvider.getApplicationContext()
    val file = context.getDatabasePath("myra.db").apply { parentFile!!.mkdirs() }
    var before = emptyMap<String, List<Map<String, String?>>>()
    create(file, version = 2) { db ->
      db.execSQL(
        "INSERT INTO sources (id, name, url, position, lastScan, lastProblem, lastError, failedFolders, " +
          "consecutiveFailures, scanGeneration, scanStarted, lastCompleteScan) VALUES " +
          "('s', 'Sam English Movies', 'http://x/', 0, 7, 8, 'Folder unreadable', 1, 2, 90, 91, 6), " +
          "('t', 'Hindi', 'http://y/', 1, NULL, NULL, NULL, 0, 0, NULL, NULL, NULL)"
      )
      db.execSQL(
        "INSERT INTO files VALUES ('http://x/a/Dune.2021.mkv', 's', 'movie|dune|2021', 'Dune.2021.mkv', " +
          "'a/Dune.2021.mkv', 'http://x/a/', 'http://x/a/poster.jpg', NULL, NULL, 1200, 5, 4, 90)"
      )
      db.execSQL("INSERT INTO folders VALUES ('s', 'http://x/a/', '\"tag\"', 'Mon', 'hash', '[]', 90)")
      db.execSQL("INSERT INTO titles VALUES ('movie|dune|2021', 'Dune', '2021', 'movie', 'dune', 4)")
      db.execSQL("INSERT INTO history VALUES ('http://x/a/Dune.2021.mkv', 61.5, 9000, 12)")
      db.execSQL("INSERT INTO personal VALUES ('watchlist', '[\"movie|dune|2021\"]'), ('watched', '[]')")
      before = tables.associateWith { rows(db.rawQuery("SELECT * FROM $it ORDER BY rowid", null)) }
    }
    assertTrue(before.values.all { it.isNotEmpty() })

    val db = MyraDatabase.open(context)
    try {
      for (table in tables) {
        val expected = before.getValue(table).map { if (table == "sources") it + ("library" to null) else it }
        assertEquals(table, expected, rows(db.query("SELECT * FROM $table ORDER BY rowid", null)))
      }
      assertEquals(3, db.openHelper.readableDatabase.version)
    } finally {
      db.close()
    }
  }

  @Test
  fun version1KeepsItsDataAndGainsTheNewColumnAndIndex() = runBlocking<Unit> {
    val context: Context = ApplicationProvider.getApplicationContext()
    val file = context.getDatabasePath("myra.db").apply { parentFile!!.mkdirs() }
    create(file)

    val db = MyraDatabase.open(context)
    try {
      val source = db.sources().all().single()
      assertEquals(7L, source.lastScan)
      assertNull(source.lastCompleteScan)
      assertNull(source.library)
      assertEquals("[\"movie|dune|2021\"]", db.personal().get("watchlist"))
      val indexed = db.query("PRAGMA index_info(index_files_sourceId_generation_url)", null).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(2)) }
      }
      assertTrue(indexed == listOf("sourceId", "generation", "url"))
    } finally {
      db.close()
    }
  }
}
