package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.core.AppleDate
import com.mehedee.myra.tv.core.ArchiveException
import com.mehedee.myra.tv.core.ArchiveReader
import com.mehedee.myra.tv.data.archive.ImportMode
import com.mehedee.myra.tv.data.archive.ImportPreview
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ArchiveServiceTest {
  private val server = FixtureServer()
  private val library = Library()
  private val repository = library.repository

  @After
  fun close() {
    library.close()
    server.close()
  }

  private val sourceId = "0E7C2F52-9C2B-4B8E-9C2A-6A1F0B1C2D3E"

  private fun archive(
    identityVersion: Int? = 5,
    watchlist: String = "\"movie|dune|2021\"",
    watched: String = "",
    history: String = "",
    source: String = "http://library.test/media/",
  ) = ArchiveReader.read(
    """
    {"schemaVersion":1,
     "personal":{"schemaVersion":1,"watchlist":[$watchlist],"watched":[$watched],
       "collections":[{"id":"C1","name":"Favourites","titleIDs":["movie|heat|1995"]}],
       "followed":[],"knownEpisodeIDs":[],"matchCorrections":{},"preferences":{"notifications":false},
       "history":{$history},"ratings":{"movie|dune|2021":4},"notes":{"movie|dune|2021":"mac note"}
       ${if (identityVersion == null) "" else ",\"identityVersion\":$identityVersion"}},
     "sources":[{"id":"$sourceId","name":"Mac","url":"$source"}],
     "playerState":{"speed":1,"audioLanguage":"en","subtitleLanguage":"en","autoplay":true,
       "automaticSkipping":false,"markers":{}}}
    """.trimIndent().toByteArray()
  )

  private fun record(url: String, seconds: Int, updatedMillis: Long) =
    "\"$url\":{\"seconds\":$seconds,\"duration\":1000,\"updated\":" +
      "${AppleDate.ofEpochMillis(updatedMillis).secondsSinceReference}}"

  private suspend fun local() = PersonalStore(library.db).loadWithHistory()

  @Test
  fun previewCountsWithoutChanging() = runBlocking<Unit> {
    val preview = repository.previewImport(archive(history = record("http://library.test/a.mkv", 5, 1)))
    assertEquals(ImportPreview(1, 0, 1, 1, 1, 1, 1), preview)
    assertTrue(local().watchlist.isEmpty())
    assertTrue(repository.backupFiles().isEmpty())
  }

  @Test
  fun replaceBacksUpFirst() = runBlocking<Unit> {
    repository.toggleWatchlist("movie|old|2000")
    repository.saveProgress("http://library.test/old.mkv", 10.0, 100.0)
    repository.importArchive(archive(), ImportMode.REPLACE)

    assertEquals(setOf("movie|dune|2021"), local().watchlist)
    assertTrue(local().history.isEmpty())
    val backup = ArchiveReader.read(repository.backupFiles().single().readBytes()).personal
    assertEquals(setOf("movie|old|2000"), backup.watchlist)
    assertEquals(10.0, backup.history.getValue("http://library.test/old.mkv").seconds, 0.0)
    assertEquals(listOf(sourceId), library.db.sources().all().map { it.id })
    assertEquals(listOf(sourceId), library.scheduler.queued)
  }

  @Test
  fun mergeUnionsAndKeepsNewestHistoryAndLocalRatings() = runBlocking<Unit> {
    val now = System.currentTimeMillis()
    repository.toggleWatchlist("movie|old|2000")
    repository.setRating("movie|dune|2021", 2)
    repository.saveProgress("http://library.test/a.mkv", 10.0, 1000.0)
    repository.saveProgress("http://library.test/b.mkv", 10.0, 1000.0)
    val history = record("http://library.test/a.mkv", 500, now - 3_600_000) + "," +
      record("http://library.test/b.mkv", 500, now + 3_600_000)
    repository.importArchive(archive(history = history), ImportMode.MERGE)

    val data = local()
    assertEquals(setOf("movie|old|2000", "movie|dune|2021"), data.watchlist)
    assertEquals(10.0, data.history.getValue("http://library.test/a.mkv").seconds, 0.0)
    assertEquals(500.0, data.history.getValue("http://library.test/b.mkv").seconds, 0.0)
    assertEquals(2, data.ratings!!.getValue("movie|dune|2021"))
    assertEquals("mac note", data.notes!!.getValue("movie|dune|2021"))
    assertEquals("Favourites", data.collections.single().name)
    assertEquals(1, repository.backupFiles().size)
  }

  @Test
  fun exportRoundTrips() = runBlocking<Unit> {
    repository.importArchive(archive(history = record("http://library.test/a.mkv", 5, 1_000_000)), ImportMode.MERGE)
    val exported = ArchiveReader.read(repository.exportArchive())
    assertEquals(setOf("movie|dune|2021"), exported.personal.watchlist)
    assertEquals(5, exported.personal.identityVersion)
    assertEquals(1_000_000, exported.personal.history.values.single().updated.epochMillis)
    assertEquals(sourceId, exported.sources.single().id)
    assertEquals("en", exported.playerState!!.audioLanguage)
  }

  @Test
  fun failedBackupLeavesDataUntouched() = runBlocking<Unit> {
    repository.toggleWatchlist("movie|old|2000")
    // A file where the backup folder belongs makes every backup write fail.
    library.backups.writeText("in the way")
    val result = runCatching { repository.importArchive(archive(), ImportMode.REPLACE) }
    assertTrue(result.isFailure)
    assertEquals(setOf("movie|old|2000"), local().watchlist)
    assertTrue(library.db.sources().all().isEmpty())
  }

  @Test
  fun pre5IdsMoveAfterTheScan() = runBlocking<Unit> {
    server.publish("/media/", (1..2).map { "The Bear/Season 1/Old.Name.S01E0$it.mkv" })
    val old = "series|old name|"
    repository.importArchive(
      archive(identityVersion = null, watchlist = "\"$old\"", watched = "\"$old\"", source = server.url("/media/")),
      ImportMode.REPLACE,
    )
    assertNull(local().identityVersion)
    repository.scanNow(sourceId)

    val data = local()
    assertEquals(5, data.identityVersion)
    assertEquals(setOf("series|the bear|"), data.watchlist)
    assertEquals(setOf("series|the bear|"), data.watched)
  }

  @Test(expected = ArchiveException::class)
  fun otherFilesAreRefused() {
    repository.readArchive("{\"hello\":1}".toByteArray())
  }
}
