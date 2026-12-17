package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.core.EntertainmentGrouping
import com.mehedee.myra.tv.data.index.PlaybackGate
import com.mehedee.myra.tv.data.index.ScanState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class IndexerTest {
  private var time = 1_000_000_000_000L
  private val server = FixtureServer()
  private val library = Library { time }
  private val files = listOf(
    "Movies/Dune (2021) 1080p.mkv",
    "Series/The Bear/Season 1/The.Bear.S01E01.mkv",
    "Series/The Bear/Season 1/The.Bear.S01E02.mkv",
    "Other/Heat.1995.mkv",
    "Other/notes.txt",
  )

  @After
  fun close() {
    library.close()
    server.close()
  }

  private suspend fun source(path: String = "/media/"): String =
    library.repository.addSource("Media", server.url(path)).id

  private suspend fun urls(source: String) =
    library.db.files().stale(source, -1, "", 500).map { it.url.substringAfter("/media/") }

  @Test
  fun indexesAllFoldersWithCoreTitleIds() = runBlocking<Unit> {
    server.publish("/media/", files)
    val id = source()
    assertTrue(library.repository.scanNow(id))

    assertEquals(4, library.db.files().count())
    val episode = server.url("/media/Series/The%20Bear/Season%201/The.Bear.S01E01.mkv")
    val expected = EntertainmentGrouping.placement("The.Bear.S01E01.mkv", episode).key
    val row = library.db.files().get(listOf(episode)).single()
    assertEquals(expected, row.titleId)
    assertEquals(1, row.episode)
    assertEquals(3, library.db.titles().count())
    val detail = library.repository.title(expected)!!
    assertEquals(2, detail.title.versions.size)
    assertEquals(listOf(1, 2), library.repository.seriesOutline(expected)!!.playable.map { it.number })
    val source = library.db.sources().get(id)!!
    assertNull(source.lastError)
    assertNotNull(source.lastScan)
    assertEquals(ScanState.DONE, library.repository.progress.value.sources[id]!!.state)
  }

  @Test
  fun rescanKeepsFirstDiscoveryAndRemovesOnlyMissingFiles() = runBlocking<Unit> {
    server.publish("/media/", files)
    val id = source()
    library.repository.scanNow(id)
    val first = time
    time += 100_000

    library.repository.scanNow(id)
    assertEquals(4, library.db.files().count())
    val progress = library.repository.progress.value.sources[id]!!
    assertEquals(progress.folders, progress.unchangedFolders)
    assertEquals(0, progress.removed)

    time += 100_000
    server.publish("/media/", files - "Other/Heat.1995.mkv" + "Other/Alien.1979.mkv")
    library.repository.scanNow(id)
    val rows = library.db.files().stale(id, -1, "", 500).associateBy { it.name }
    assertFalse("Heat.1995.mkv" in rows)
    assertEquals(time, rows.getValue("Alien.1979.mkv").firstDiscovered)
    assertEquals(first, rows.getValue("Dune (2021) 1080p.mkv").firstDiscovered)
    assertNull(library.db.titles().get("movie|heat|1995"))
  }

  @Test
  fun failedFolderKeepsItsRowsAndRecordsHealth() = runBlocking<Unit> {
    server.publish("/media/", files)
    val id = source()
    library.repository.scanNow(id)
    time += 100_000

    server.statuses["/media/Series/"] = 500
    server.publish("/media/", files - "Movies/Dune (2021) 1080p.mkv")
    assertTrue(library.repository.scanNow(id))

    val left = urls(id)
    assertEquals(3, left.size)
    assertFalse(left.any { "Dune" in it })
    val source = library.db.sources().get(id)!!
    assertEquals(1, source.failedFolders)
    assertTrue(source.lastError!!.contains("500"))
    // One retry for a transient error.
    assertEquals(3, server.requests.getValue("/media/Series/").get())
  }

  @Test
  fun unreachableRootRemovesNothing() = runBlocking<Unit> {
    server.publish("/media/", files)
    val id = source()
    library.repository.scanNow(id)
    time += 100_000
    server.statuses["/media/"] = 404
    assertFalse(library.repository.scanNow(id))
    assertEquals(4, library.db.files().count())
  }

  @Test
  fun redirectOutsideTheSourceIsNotFollowed() = runBlocking<Unit> {
    server.publish("/media/", files)
    FixtureServer().use { other ->
      other.publish("/secret/", listOf("Hidden.2000.mkv"))
      server.redirects["/media/Other/"] = other.url("/secret/")
      server.redirects["/media/Movies/"] = "/elsewhere/"
      val id = source()
      library.repository.scanNow(id)

      assertEquals(2, library.db.files().count())
      assertTrue(other.requests.isEmpty())
      assertNull(server.requests["/elsewhere/"])
      assertEquals(2, library.db.sources().get(id)!!.failedFolders)
    }
  }

  @Test
  fun atMostTwoRequestsRunForAllSources() = runBlocking<Unit> {
    val many = (1..6).map { "Folder $it/Movie.$it.2001.mkv" }
    server.publish("/a/", many)
    server.publish("/b/", many)
    server.publish("/c/", many)
    val ids = listOf("/a/", "/b/", "/c/").map { library.repository.addSource(it, server.url(it)).id }
    ids.map { async { library.repository.scanNow(it) } }.awaitAll()
    assertEquals(18, library.db.files().count())
    assertEquals(2, server.peak.get())
  }

  @Test
  fun largeFolderIsCommittedCompletely() = runBlocking<Unit> {
    server.publish("/media/", (1..1203).map { "Movie.$it.2001.mkv" })
    val id = source()
    library.repository.scanNow(id)
    assertEquals(1203, library.db.files().count())
    assertEquals(1203, library.db.titles().count())
  }

  @Test
  fun removingASourceKeepsPersonalData() = runBlocking<Unit> {
    server.publish("/media/", files)
    val id = source()
    library.repository.scanNow(id)
    library.repository.toggleWatchlist("movie|heat|1995")
    library.repository.removeSource(id)
    assertEquals(0, library.db.files().count())
    assertEquals(0, library.db.titles().count())
    assertEquals(setOf("movie|heat|1995"), PersonalStore(library.db).load().watchlist)
  }

  @Test(expected = IllegalArgumentException::class)
  fun credentialsInASourceAddressAreRefused() = runBlocking<Unit> {
    library.repository.addSource("X", "http://user:secret@host/media/")
  }

  @Test
  fun redirectedListingResolvesLinksAgainstItsTarget() = runBlocking<Unit> {
    server.publish("/media/", listOf("Other/x.mkv"))
    server.publish("/media/Moved/Here/", listOf("Heat.1995.mkv"))
    server.redirects["/media/Other/"] = "/media/Moved/Here/"
    val id = source()
    library.repository.scanNow(id)
    assertEquals(listOf("Moved/Here/Heat.1995.mkv"), urls(id))

    // A failed redirected folder keeps its files, though their addresses are under the target.
    time += 100_000
    server.statuses["/media/Other/"] = 404
    library.repository.scanNow(id)
    assertEquals(listOf("Moved/Here/Heat.1995.mkv"), urls(id))
  }

  @Test
  fun removingAnOverlappingSourceKeepsSharedFiles() = runBlocking<Unit> {
    server.publish("/media/", files)
    server.publish("/media/Series/", listOf("The Bear/Season 1/The.Bear.S01E01.mkv", "The Bear/Season 1/The.Bear.S01E02.mkv"))
    val whole = source()
    library.repository.scanNow(whole)
    val first = time
    time += 100_000
    val part = source("/media/Series/")
    library.repository.scanNow(part)
    assertEquals(2, library.db.files().count(part))

    library.repository.removeSource(part)
    assertEquals(4, library.db.files().count())
    assertEquals(listOf(whole), library.scheduler.replaced)
    library.repository.scanNow(whole)
    val rows = library.db.files().stale(whole, -1, "", 500)
    assertEquals(4, rows.size)
    assertTrue(rows.all { it.firstDiscovered == first })
  }

  @Test
  fun aNewAddressRestartsTheScanAndKeepsDiscoveryDates() = runBlocking<Unit> {
    server.publish("/media/", files)
    server.publish("/media/Series/", listOf("The Bear/Season 1/The.Bear.S01E01.mkv", "The Bear/Season 1/The.Bear.S01E02.mkv"))
    val id = source()
    library.repository.scanNow(id)
    val first = time
    time += 100_000

    library.repository.updateSource(id, "Media", server.url("/media/Series/"))
    assertEquals(2, library.db.files().count())
    assertEquals(listOf(id), library.scheduler.replaced)
    library.repository.scanNow(id)
    assertTrue(library.db.files().stale(id, -1, "", 500).all { it.firstDiscovered == first })
  }

  @Test
  fun indexingStopsForPlaybackAndAsksToRunAgain() = runBlocking<Unit> {
    server.publish("/media/", files)
    val id = source()
    library.repository.playback.player(true)
    // Returning at once, not waiting inside the worker's time limit.
    assertFalse(library.repository.scanNow(id))
    assertTrue(library.repository.isDeferred(id))
    assertTrue(server.requests.isEmpty())
    assertNull(library.db.sources().get(id)!!.lastError)
    assertEquals(ScanState.QUEUED, library.repository.progress.value.sources[id]!!.state)

    // A refresh asked for meanwhile replaces the work that waits out its delay.
    library.repository.refresh(id)
    assertEquals(listOf(id), library.scheduler.replaced)

    library.repository.playback.player(false)
    assertTrue(library.repository.scanNow(id))
    assertFalse(library.repository.isDeferred(id))
    assertEquals(4, library.db.files().count())
  }

  @Test
  fun followUpsWaitForPlaybackWithoutAnotherScan() = runBlocking<Unit> {
    server.publish("/media/", files)
    val id = source()
    server.onRequest = { if (it.endsWith("/Season%201/")) library.repository.playback.player(true) }
    assertTrue(library.repository.scanNow(id))
    assertTrue(library.repository.isDeferred(id))
    val asked = server.requests.values.sumOf { it.get() }

    library.repository.playback.player(false)
    assertTrue(library.repository.scanNow(id))
    assertFalse(library.repository.isDeferred(id))
    assertEquals(asked, server.requests.values.sumOf { it.get() })
  }

  /** A file leaves a folder, and the scan that sees it stops for a film before it cleans up. */
  private fun aPausedScanStillRemoves(later: Long) = runBlocking<Unit> {
    server.publish("/media/", files + "Other/Gone.2001.mkv")
    val id = source()
    library.repository.scanNow(id)
    time += 100_000
    server.publish("/media/", files)
    // The listing of Other is read and saved; Season 1 is still to come.
    server.onRequest = { if (it == "/media/Other/") library.repository.playback.player(true) }
    assertFalse(library.repository.scanNow(id))
    assertTrue(library.repository.isDeferred(id))
    assertNotNull(library.db.titles().get("movie|gone|2001"))

    server.onRequest = {}
    library.repository.playback.player(false)
    time += later
    assertTrue(library.repository.scanNow(id))
    assertEquals(4, library.db.files().count())
    assertNull(library.db.titles().get("movie|gone|2001"))
    assertNotNull(library.db.titles().get("movie|heat|1995"))
  }

  @Test fun aResumedScanRemovesWhatItsSavedListingsDropped() = aPausedScanStillRemoves(later = 1_000)

  @Test fun aScanStartedAfreshRemovesWhatAPausedOneLeftBehind() = aPausedScanStillRemoves(later = 7 * 3_600_000L)

  @Test
  fun aHoldForAnotherPlayerEndsByItself() {
    var now = 1_000L
    val gate = PlaybackGate { now }
    gate.external(true)
    assertTrue(gate.isPlaying)
    now += PlaybackGate.EXTERNAL_LIMIT
    assertFalse(gate.isPlaying)
    gate.external(true)
    gate.external(false)
    assertFalse(gate.isPlaying)
  }

  @Test
  fun sourcesKeepTheirHomeLibrary() = runBlocking<Unit> {
    val added = library.repository.addSource("Sam English Movies", server.url("/media/"))
    assertEquals("English 1080p", added.library)
    library.repository.setSourceLibrary(added.id, "Hindi")
    library.repository.updateSource(added.id, "Renamed", server.url("/other/"))
    assertEquals("Hindi", library.repository.sources.first().single().library)
    library.repository.setSourceLibrary(added.id, null)
    assertEquals("Renamed", library.repository.sources.first().single().library)
  }
}
