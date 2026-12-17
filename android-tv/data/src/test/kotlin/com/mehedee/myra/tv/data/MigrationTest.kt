package com.mehedee.myra.tv.data

import android.content.Context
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

  private fun create(file: File) {
    val schema = Json.parseToJsonElement(File("schemas/${MyraDatabase::class.java.name}/1.json").readText())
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
      db.execSQL(
        "INSERT INTO sources (id, name, url, position, lastScan, failedFolders, consecutiveFailures) " +
          "VALUES ('s', 'Media', 'http://x/', 0, 7, 0, 0)"
      )
      db.execSQL("INSERT INTO personal VALUES ('watchlist', '[\"movie|dune|2021\"]')")
      db.version = 1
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
