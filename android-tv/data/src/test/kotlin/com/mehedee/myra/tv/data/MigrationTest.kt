package com.mehedee.myra.tv.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.mehedee.myra.tv.data.db.HistoryEntity
import com.mehedee.myra.tv.data.db.MetadataEntity
import com.mehedee.myra.tv.data.db.MyraDatabase
import com.mehedee.myra.tv.data.db.PersonalEntity
import com.mehedee.myra.tv.data.db.ReleaseTracksEntity
import com.mehedee.myra.tv.data.db.TitleEntity
import com.mehedee.myra.tv.data.db.TrackChoiceEntity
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

  private suspend fun generation(db: MyraDatabase) = db.catalogueState().generation()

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
      assertEquals(10, db.openHelper.readableDatabase.version)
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

  @Test
  fun version3GainsTheGenerationAndItsTriggersAndKeepsEverything() = runBlocking<Unit> {
    val context: Context = ApplicationProvider.getApplicationContext()
    val file = context.getDatabasePath("myra.db").apply { parentFile!!.mkdirs() }
    var before = emptyMap<String, List<Map<String, String?>>>()
    create(file, version = 3) { db ->
      db.execSQL(
        "INSERT INTO sources (id, name, url, position, failedFolders, consecutiveFailures, library) " +
          "VALUES ('s', 'Media', 'http://x/', 0, 0, 0, 'Hindi')"
      )
      db.execSQL(
        "INSERT INTO files VALUES ('http://x/a/Dune.2021.mkv', 's', 'movie|dune|2021', 'Dune.2021.mkv', " +
          "'a/Dune.2021.mkv', 'http://x/a/', NULL, NULL, NULL, 1200, 5, 4, 90)"
      )
      db.execSQL("INSERT INTO titles VALUES ('movie|dune|2021', 'Dune', '2021', 'movie', 'dune', 4)")
      db.execSQL("INSERT INTO personal VALUES ('watchlist', '[\"movie|dune|2021\"]')")
      before = tables.associateWith { rows(db.rawQuery("SELECT * FROM $it ORDER BY rowid", null)) }
    }

    val db = MyraDatabase.open(context)
    try {
      for (table in tables) assertEquals(table, before.getValue(table), rows(db.query("SELECT * FROM $table ORDER BY rowid", null)))
      assertEquals(10, db.openHelper.readableDatabase.version)
      val start = generation(db)!!
      // Every change to what the catalogue holds moves the number; playback and personal data do not.
      db.titles().upsert(listOf(TitleEntity("movie|heat|1995", "Heat", "1995", "movie", "heat", 0)))
      val afterTitle = generation(db)!!
      assertTrue(afterTitle > start)
      db.files().delete(listOf("http://x/a/Dune.2021.mkv"))
      val afterFile = generation(db)!!
      assertTrue(afterFile > afterTitle)
      db.metadata().put(MetadataEntity(titleId = "movie|heat|1995", cacheKey = "k", fetchedAt = 1))
      val afterMetadata = generation(db)!!
      assertTrue(afterMetadata > afterFile)
      db.history().put(listOf(HistoryEntity("http://x/a/Dune.2021.mkv", 5.0, 100.0, 9)))
      db.personal().put(PersonalEntity("notes", "{}"))
      assertEquals(afterMetadata, generation(db))
    } finally {
      db.close()
    }
  }

  @Test
  fun version4RetriesFailedMatchesOnceAndKeepsGoodMetadata() = runBlocking<Unit> {
    val context: Context = ApplicationProvider.getApplicationContext()
    val file = context.getDatabasePath("myra.db").apply { parentFile!!.mkdirs() }
    val later = 9_000_000_000_000L
    create(file, version = 4) { db ->
      db.execSQL("INSERT INTO titles VALUES ('movie|blade runner|2049', 'Blade Runner', '2049', 'movie', 'blade runner', 1)")
      db.execSQL("INSERT INTO titles VALUES ('movie|dune|2021', 'Dune', '2021', 'movie', 'dune', 2)")
      db.execSQL("INSERT INTO titles VALUES ('movie|heat|1995', 'Heat', '1995', 'movie', 'heat', 3)")
      db.execSQL("INSERT INTO metadata (titleId, rating, voteCount, cacheKey, fetchedAt, retryAt) VALUES ('movie|blade runner|2049', 0, 0, 'k', 1, $later)")
      db.execSQL("INSERT INTO metadata (titleId, rating, voteCount, cacheKey, fetchedAt, providerId, title, retryAt) VALUES ('movie|dune|2021', 0, 0, 'k', 1, 7, 'Dune', $later)")
      db.execSQL("INSERT INTO metadata (titleId, rating, voteCount, cacheKey, fetchedAt, providerId, title) VALUES ('movie|heat|1995', 0, 0, 'k', 1, 5, 'Heat')")
    }

    val db = MyraDatabase.open(context)
    try {
      assertEquals(10, db.openHelper.readableDatabase.version)
      // The failed match is due now, ahead of its old retry time; a row that never failed (Heat) is not queued.
      assertEquals(listOf("movie|blade runner|2049", "movie|dune|2021"), db.titles().needingMetadata(1_000, 10).sorted())
      assertEquals(7, db.metadata().get("movie|dune|2021")!!.providerId)
      assertNull(db.metadata().get("movie|heat|1995")!!.retryAt)
      // A failure after the migration keeps its new retry time.
      db.metadata().put(MetadataEntity(titleId = "movie|blade runner|2049", cacheKey = "k", fetchedAt = 2, retryAt = later))
      assertEquals(listOf("movie|dune|2021"), db.titles().needingMetadata(1_000, 10))
    } finally {
      db.close()
    }
  }

  @Test
  fun version5GainsTheTrackChoicesTableAndKeepsEverything() = runBlocking<Unit> {
    val context: Context = ApplicationProvider.getApplicationContext()
    val file = context.getDatabasePath("myra.db").apply { parentFile!!.mkdirs() }
    var before = emptyMap<String, List<Map<String, String?>>>()
    create(file, version = 5) { db ->
      db.execSQL(
        "INSERT INTO sources (id, name, url, position, failedFolders, consecutiveFailures, library) " +
          "VALUES ('s', 'Media', 'http://x/', 0, 0, 0, 'Hindi')"
      )
      db.execSQL("INSERT INTO titles VALUES ('series|show|', 'Show', NULL, 'series', 'show', 4)")
      db.execSQL("INSERT INTO history VALUES ('http://x/a/Show.S01E01.mkv', 61.5, 9000, 12)")
      db.execSQL("INSERT INTO personal VALUES ('watchlist', '[\"series|show|\"]'), ('extra:tv.player.vlc', 'true')")
      before = tables.associateWith { rows(db.rawQuery("SELECT * FROM $it ORDER BY rowid", null)) }
    }

    val db = MyraDatabase.open(context)
    try {
      assertEquals(10, db.openHelper.readableDatabase.version)
      for (table in tables) assertEquals(table, before.getValue(table), rows(db.query("SELECT * FROM $table ORDER BY rowid", null)))
      // The new table starts empty and works.
      assertTrue(db.trackChoices().forTitle("series|show|").isEmpty())
      db.trackChoices().put(TrackChoiceEntity("series|show|", 0, false, "hi", "Hindi", "Dolby Digital", 6, false, 5))
      db.trackChoices().put(TrackChoiceEntity("series|show|", 1, true, null, null, null, null, false, 6))
      db.trackChoices().put(TrackChoiceEntity("series|show|", 0, false, "en", null, "AAC", 2, false, 7))
      val saved = db.trackChoices().forTitle("series|show|").sortedBy { it.kind }
      assertEquals(listOf("en", null), saved.map { it.language })
      assertTrue(saved[1].off)
      db.trackChoices().clear("series|show|")
      assertTrue(db.trackChoices().forTitle("series|show|").isEmpty())
    } finally {
      db.close()
    }
  }

  @Test
  fun version6GainsTheReleaseTracksTableAndKeepsEverything() = runBlocking<Unit> {
    val context: Context = ApplicationProvider.getApplicationContext()
    val file = context.getDatabasePath("myra.db").apply { parentFile!!.mkdirs() }
    var before = emptyMap<String, List<Map<String, String?>>>()
    var picks = emptyList<Map<String, String?>>()
    create(file, version = 6) { db ->
      db.execSQL(
        "INSERT INTO sources (id, name, url, position, failedFolders, consecutiveFailures, library) " +
          "VALUES ('s', 'Media', 'http://x/', 0, 0, 0, 'Hindi')"
      )
      db.execSQL("INSERT INTO titles VALUES ('movie|dune|2021', 'Dune', '2021', 'movie', 'dune', 4)")
      db.execSQL("INSERT INTO history VALUES ('http://x/a/Dune.2021.mkv', 61.5, 9000, 12)")
      db.execSQL("INSERT INTO personal VALUES ('watchlist', '[\"movie|dune|2021\"]')")
      db.execSQL("INSERT INTO track_choices VALUES ('movie|dune|2021', 0, 0, 'hi', 'Hindi', 'Dolby Digital', 6, 0, 5)")
      before = tables.associateWith { rows(db.rawQuery("SELECT * FROM $it ORDER BY rowid", null)) }
      picks = rows(db.rawQuery("SELECT * FROM track_choices", null))
    }

    val db = MyraDatabase.open(context)
    try {
      assertEquals(10, db.openHelper.readableDatabase.version)
      for (table in tables) assertEquals(table, before.getValue(table), rows(db.query("SELECT * FROM $table ORDER BY rowid", null)))
      assertEquals(picks, rows(db.query("SELECT * FROM track_choices", null)))
      // The new table starts empty and works; saving languages does not make the catalogue out of date.
      assertTrue(db.releaseTracks().all().isEmpty())
      val generation = generation(db)
      db.releaseTracks().put(ReleaseTracksEntity("http://x/a/Dune.2021.mkv", "movie|dune|2021", "en", "", 5))
      db.releaseTracks().put(ReleaseTracksEntity("http://x/a/Dune.2021.mkv", "movie|dune|2021", "en,hi", "en", 6))
      val saved = db.releaseTracks().all().single()
      assertEquals("en,hi", saved.audio)
      assertEquals("en", saved.subtitles)
      assertEquals(generation, generation(db))
    } finally {
      db.close()
    }
  }

  @Test
  fun version7GainsFranchiseColumnsAndTablesAndKeepsEverything() = runBlocking<Unit> {
    val context: Context = ApplicationProvider.getApplicationContext()
    val file = context.getDatabasePath("myra.db").apply { parentFile!!.mkdirs() }
    var before = emptyMap<String, List<Map<String, String?>>>()
    create(file, version = 7) { db ->
      db.execSQL(
        "INSERT INTO sources (id, name, url, position, failedFolders, consecutiveFailures, library) " +
          "VALUES ('s', 'Media', 'http://x/', 0, 0, 0, 'Hindi')"
      )
      db.execSQL("INSERT INTO titles VALUES ('movie|dune|2021', 'Dune', '2021', 'movie', 'dune', 4)")
      db.execSQL("INSERT INTO titles VALUES ('movie|heat|1995', 'Heat', '1995', 'movie', 'heat', 3)")
      db.execSQL(
        "INSERT INTO metadata (titleId, providerId, title, rating, voteCount, cacheKey, fetchedAt) " +
          "VALUES ('movie|dune|2021', 7, 'Dune', 7.8, 10, 'k', 5)"
      )
      db.execSQL("INSERT INTO history VALUES ('http://x/a/Dune.2021.mkv', 61.5, 9000, 12)")
      db.execSQL("INSERT INTO personal VALUES ('watchlist', '[\"movie|dune|2021\"]')")
      before = (tables + "metadata").associateWith { rows(db.rawQuery("SELECT * FROM $it ORDER BY rowid", null)) }
    }

    val db = MyraDatabase.open(context)
    try {
      assertEquals(10, db.openHelper.readableDatabase.version)
      // Old rows are as they were; the new metadata columns are null, so every matched movie is due.
      for (table in tables) assertEquals(table, before.getValue(table), rows(db.query("SELECT * FROM $table ORDER BY rowid", null)))
      val old = rows(db.query("SELECT * FROM metadata", null)).single()
      for ((column, value) in before.getValue("metadata").single()) assertEquals(column, value, old[column])
      for (column in listOf("collectionId", "collectionName", "collectionPoster", "collectionBackdrop", "companyIds", "keywordIds", "franchiseAt")) {
        assertTrue(column, old.containsKey(column))
        assertNull(column, old[column])
      }
      assertEquals(listOf("movie|dune|2021"), db.franchises().due(1_000, 10).map { it.titleId })
      assertEquals(1, db.franchises().dueCount())
      // The new tables start empty and work; the catalogue generation does not move.
      val generation = generation(db)
      assertTrue(db.franchises().collections().isEmpty())
      db.franchises().setFacts("movie|dune|2021", 7, 726871, "Dune Collection", "/p.jpg", "/b.jpg", "1,2", "3", 9)
      db.franchises().putCollection(com.mehedee.myra.tv.data.db.CollectionEntity(726871, "Dune Collection", fetchedAt = 9))
      db.franchises().putParts(
        listOf(
          com.mehedee.myra.tv.data.db.CollectionPartEntity(726871, 438631, "Dune", "2021-09-15", "en", "/d.jpg", 0),
          com.mehedee.myra.tv.data.db.CollectionPartEntity(726871, 693134, "Dune: Part Two", "2024-02-27", "en", null, 1),
        ),
      )
      assertEquals(listOf("Dune", "Dune: Part Two"), db.franchises().parts().map { it.title })
      assertEquals(0, db.franchises().dueCount())
      assertEquals(726871, db.metadata().get("movie|dune|2021")!!.collectionId)
      assertEquals(generation, generation(db))
    } finally {
      db.close()
    }
  }

  @Test
  fun version8GainsFailureColumnsAndTheFactsCounterAndKeepsEverything() = runBlocking<Unit> {
    val context: Context = ApplicationProvider.getApplicationContext()
    val file = context.getDatabasePath("myra.db").apply { parentFile!!.mkdirs() }
    create(file, version = 8) { db ->
      db.execSQL("INSERT INTO titles VALUES ('movie|dune|2021', 'Dune', '2021', 'movie', 'dune', 4)")
      db.execSQL(
        "INSERT INTO metadata (titleId, providerId, title, rating, voteCount, cacheKey, fetchedAt, collectionId) " +
          "VALUES ('movie|dune|2021', 7, 'Dune', 7.8, 10, 'k', 5, 3)"
      )
      db.execSQL("INSERT INTO collections (id, name, fetchedAt, retryAt) VALUES (3, 'Dune', 0, 99)")
    }
    val db = MyraDatabase.open(context)
    try {
      assertEquals(10, db.openHelper.readableDatabase.version)
      val row = db.metadata().get("movie|dune|2021")!!
      assertEquals(3, row.collectionId)
      assertEquals(0, row.franchiseFailures)
      assertNull(row.franchiseRetryAt)
      val collection = db.franchises().collections().single()
      assertEquals(0, collection.failures)
      assertEquals(99L, collection.retryAt)
      // The counter exists and moves with franchise facts and collections only.
      val start = db.franchises().factsVersion()!!
      db.franchises().putCollection(com.mehedee.myra.tv.data.db.CollectionEntity(4, "Other", fetchedAt = 1))
      val afterCollection = db.franchises().factsVersion()!!
      assertTrue(afterCollection > start)
      db.openHelper.writableDatabase.execSQL("UPDATE metadata SET trailerUrl = 't'")
      assertEquals(afterCollection, db.franchises().factsVersion())
      db.openHelper.writableDatabase.execSQL("UPDATE metadata SET keywordIds = '1,2'")
      assertTrue(db.franchises().factsVersion()!! > afterCollection)
    } finally {
      db.close()
    }
  }

  @Test
  fun version9GainsDiscoveryColumnsAndKeepsEverything() = runBlocking<Unit> {
    val context: Context = ApplicationProvider.getApplicationContext()
    val file = context.getDatabasePath("myra.db").apply { parentFile!!.mkdirs() }
    var before = emptyMap<String, List<Map<String, String?>>>()
    create(file, version = 9) { db ->
      db.execSQL("INSERT INTO titles VALUES ('movie|dune|2021', 'Dune', '2021', 'movie', 'dune', 4)")
      db.execSQL(
        "INSERT INTO metadata (titleId, providerId, title, rating, voteCount, cacheKey, fetchedAt, cast, trailerUrl, keywordIds) " +
          "VALUES ('movie|dune|2021', 7, 'Dune', 7.8, 10, 'k', 5, '[]', 'https://www.youtube.com/watch?v=abcdefghijk', '1,2')"
      )
      db.execSQL("INSERT INTO history VALUES ('http://x/a/Dune.2021.mkv', 61.5, 9000, 12)")
      db.execSQL(
        "INSERT INTO personal VALUES ('watchlist', '[\"movie|dune|2021\"]'), ('ratings', '{\"movie|dune|2021\":5}')"
      )
      // The update trigger of version 9, which does not watch the new columns.
      db.execSQL("INSERT INTO catalogue_state VALUES (0, 1)")
      db.execSQL(
        "CREATE TRIGGER catalogue_generation_metadata_update AFTER UPDATE ON metadata " +
          "WHEN OLD.title IS NOT NEW.title BEGIN UPDATE catalogue_state SET generation = generation + 1 WHERE id = 0; END"
      )
      before = listOf("titles", "history", "personal", "metadata")
        .associateWith { rows(db.rawQuery("SELECT * FROM $it ORDER BY rowid", null)) }
    }

    val db = MyraDatabase.open(context)
    try {
      assertEquals(10, db.openHelper.readableDatabase.version)
      for (table in listOf("titles", "history", "personal")) {
        assertEquals(table, before.getValue(table), rows(db.query("SELECT * FROM $table ORDER BY rowid", null)))
      }
      val row = rows(db.query("SELECT * FROM metadata", null)).single()
      for ((column, value) in before.getValue("metadata").single()) assertEquals(column, value, row[column])
      for (column in listOf(
        "tagline", "certification", "keywords", "directors", "castMembers", "trailerKey", "recommendationIds",
        "similarIds", "discoveryFetchedAt",
      )) {
        assertTrue(column, row.containsKey(column))
        assertNull(column, row[column])
      }
      // Every matched row is stale, and new keywords now make a saved catalogue out of date.
      assertEquals(listOf("movie|dune|2021"), db.titles().staleMetadata(0, 10))
      val start = generation(db)!!
      db.openHelper.writableDatabase.execSQL("UPDATE metadata SET keywords = '[]'")
      assertTrue(generation(db)!! > start)
    } finally {
      db.close()
    }
  }

  @Test
  fun aNewDatabaseStartsWithTheGenerationAndTriggers() = runBlocking<Unit> {
    val context: Context = ApplicationProvider.getApplicationContext()
    val db = androidx.room.Room.inMemoryDatabaseBuilder(context, MyraDatabase::class.java)
      .allowMainThreadQueries().addCallback(MyraDatabase.generationTriggers).build()
    try {
      val start = generation(db)!!
      db.titles().upsert(listOf(TitleEntity("movie|heat|1995", "Heat", "1995", "movie", "heat", 0)))
      assertTrue(generation(db)!! > start)
    } finally {
      db.close()
    }
  }
}
