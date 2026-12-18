@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.DirectoryEntry
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.MediaFile
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.data.ContinueWatching
import com.mehedee.myra.tv.data.Source
import com.mehedee.myra.tv.data.TitleSummary
import com.mehedee.myra.tv.ui.model.HomeFeed
import com.mehedee.myra.tv.ui.model.LibraryBuild
import java.io.File
import java.nio.file.Files
import java.time.DayOfWeek
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val MEDIA = "http://nas.invalid/media/"

/**
 * What a saved catalogue may and may not be used for: the facts it was derived from (a source's
 * library, name and address), the history edits that do not move the database generation, and the
 * patches and builds that run against each other.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SavedCatalogueStampTest {
  private val folder: File = Files.createTempDirectory("stamp").toFile()
  private val cacheFile = File(folder, "catalogue.cache")
  private val snapshot = File(folder, "home.json")

  private fun source(library: String, name: String = "Living room") =
    Source("s1", name, MEDIA, null, null, null, 0, 0, library)

  private fun TestScope.launch(data: FakeData, scope: CoroutineScope = backgroundScope): RepositoryLibrary {
    val dispatcher = StandardTestDispatcher(testScheduler)
    return RepositoryLibrary(
      data, snapshot, File(folder, "exports"), scope = scope, io = dispatcher, compute = dispatcher,
      clock = { 1_700_000_000_000 }, zone = { ZoneId.of("UTC") }, weekend = { setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY) },
      catalogueCache = CatalogueCache(cacheFile, 1),
    )
  }

  private fun <T> TestScope.record(flow: Flow<T>): List<T> {
    val seen = ArrayList<T>()
    backgroundScope.launch(StandardTestDispatcher(testScheduler)) { flow.collect { seen.add(it) } }
    runCurrent()
    return seen
  }

  private fun TestScope.wait(millis: Long = 10_000) {
    advanceTimeBy(millis)
    runCurrent()
  }

  private fun HomeFeed.recent() = rows.firstOrNull { it.id == "recent" }?.items?.size

  /** A launch that builds and saves, then ends with its process, as the first launch of a pair. */
  private fun TestScope.firstLaunch(data: FakeData): FakeData {
    val process = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
    val first = launch(data, scope = process)
    val watching = process.launch { first.home().collect { } }
    wait()
    watching.cancel()
    process.cancel()
    assertTrue("the first launch saves a catalogue", cacheFile.exists())
    snapshot.delete()
    data.builds = 0
    return data
  }

  private fun untagged(name: String, sourceName: String) = Title(
    "movie|${name.lowercase()}|2020", name, "2020", Kind.MOVIE,
    listOf(
      Version(
        MediaFile(
          "s1", sourceName, MEDIA, DirectoryEntry("$name.mkv", "$MEDIA$name.mkv", EntryKind.FILE, 2_400_000_000, null), "$name.mkv",
        ),
      ),
    ),
  )

  private fun watching(title: Title) = ContinueWatching(
    TitleSummary(title.id, title.name, title.year, title.kind, null, null, 0),
    title.versions.first().id, title.versions.first().media.entry.name, null, null, 600.0, 6_000.0, 5,
  )

  // Finding 2

  @Test fun aSavedCatalogueFiledUnderOtherLibrariesIsNotPublishedBeforeTheRebuild() = runTest {
    val data = FakeData((1..5).map { movie("Film $it") }).also {
      it.generation = 3
      it.sources.value = listOf(source("English 1080p"))
    }
    firstLaunch(data)
    // The source moved into Hindi while the app was closed.
    data.sources.value = listOf(source("Hindi"))
    data.hold = CompletableDeferred()

    val next = launch(data)
    val feeds = record(next.home())
    val build = record(next.libraryBuild())
    wait()

    assertNull("the stale filing is never shown", next.currentCatalogue)
    assertTrue("so Home draws nothing from it", feeds.isEmpty())
    assertEquals(LibraryBuild(0, 5), build.last())

    data.hold!!.complete(Unit)
    wait()
    val records = next.currentCatalogue!!.index.records
    assertEquals(5, records.size)
    assertTrue("rebuilt under Hindi: every title is World", records.all { it.isWorld })
    assertEquals("World titles stay off Home", null, feeds.lastOrNull()?.recent())
  }

  @Test fun aSavedCatalogueThatOnlyLagsInGenerationIsShownWhileItRefreshes() = runTest {
    val data = FakeData((1..5).map { movie("Film $it") }).also {
      it.generation = 3
      it.sources.value = listOf(source("English 1080p"))
    }
    firstLaunch(data)
    data.library.value = data.library.value + movie("Film 6").let { it.id to it }
    data.generation = 4
    data.hold = CompletableDeferred()

    val next = launch(data)
    val feeds = record(next.home())
    wait()
    assertNotNull("same filing, so it is safe to show", next.currentCatalogue)
    assertEquals(5, feeds.last().recent())
    assertEquals(1, data.builds)

    data.hold!!.complete(Unit)
    wait()
    assertEquals(6, feeds.last().recent())
  }

  // Finding 5

  @Test fun aRenamedSourceDoesNotReuseTheSavedQuality() = runTest {
    val data = FakeData(listOf(untagged("Film", "Living room"))).also {
      it.generation = 3
      it.sources.value = listOf(source("Living room", "Living room"))
    }
    firstLaunch(data)
    assertEquals(0, CatalogueCache(cacheFile, 1).read()!!.catalogue.index.records.single().height)
    // Renamed to a name that says 1080p: files with no resolution tag take their quality from it.
    data.library.value = mapOf(untagged("Film", "Movies 1080p").let { it.id to it })
    data.sources.value = listOf(source("Living room", "Movies 1080p"))
    data.hold = CompletableDeferred()

    val next = launch(data)
    val feeds = record(next.home())
    wait()
    assertNull("name and address are part of the stamp", next.currentCatalogue)
    assertTrue(feeds.isEmpty())

    data.hold!!.complete(Unit)
    wait()
    assertEquals(1080, next.currentCatalogue!!.index.records.single().height)
  }

  @Test fun renamingASourceWhileRunningRebuilds() = runTest {
    val data = FakeData(listOf(untagged("Film", "Living room"))).also {
      it.generation = 3
      it.sources.value = listOf(source("Living room", "Living room"))
    }
    val library = launch(data)
    record(library.home())
    wait()
    assertEquals(0, library.currentCatalogue!!.index.records.single().height)
    data.library.value = mapOf(untagged("Film", "Movies 1080p").let { it.id to it })
    data.sources.value = listOf(source("Living room", "Movies 1080p"))
    wait()
    assertEquals(1080, library.currentCatalogue!!.index.records.single().height)
  }

  // Finding 4

  @Test fun historyEditedWhileClosedPatchesTheSavedRecords() = runTest {
    fun watched(name: String) = movie(name).let { film ->
      film.copy(versions = listOf(version("$name.2020.1080p.mkv", seconds = 600.0, duration = 6_000.0)))
    }
    val data = FakeData(listOf(watched("Cleared"), movie("Started"), movie("Same"))).also { it.generation = 3 }
    firstLaunch(data)
    val saved = CatalogueCache(cacheFile, 1).read()!!.catalogue.index
    assertEquals(1_000L, saved.record("movie|cleared|2020")!!.lastPlayed)
    // While the app was closed an archive import cleared one resume position and gave another film one.
    // Neither is in Continue Watching, and the generation does not count history.
    data.library.value = mapOf(
      movie("Cleared").let { it.id to it },
      watched("Started").let { it.id to it },
      movie("Same").let { it.id to it },
    )

    val next = launch(data)
    record(next.home())
    wait()
    assertEquals("the saved catalogue is current: no rebuild", 0, data.builds)
    val index = next.currentCatalogue!!.index
    val cleared = index.record("movie|cleared|2020")!!
    assertNull(cleared.lastPlayed)
    assertNull(cleared.resumePlayed)
    val started = index.record("movie|started|2020")!!
    assertEquals(1_000L, started.lastPlayed)
    assertEquals(1_000L, started.resumePlayed)
    assertNull(index.record("movie|same|2020")!!.lastPlayed)
  }

  // Finding 6

  @Test fun aPatchThatSuspendedAcrossARebuildIsRedoneAgainstTheNewCatalogue() = runTest {
    val lagaan = movie("Lagaan")
    val data = FakeData((1..5).map { movie("Film $it") } + lagaan).also {
      it.generation = 1
      it.sources.value = listOf(source("English 1080p"))
    }
    val library = launch(data)
    record(library.home())
    wait()
    assertFalse(library.currentCatalogue!!.index.record(lagaan.id)!!.isWorld)

    // A resume patch takes the old filing, then waits on the title read.
    val gate = CompletableDeferred<Unit>()
    data.titleGate = gate
    data.watching.value = listOf(watching(lagaan))
    runCurrent()
    // Meanwhile the source moves to Hindi and the rebuild publishes.
    data.sources.value = listOf(source("Hindi"))
    wait()
    val published = library.currentCatalogue!!
    assertEquals("Hindi", published.libraries["s1"])
    assertTrue("the rebuild filed it as World", published.index.record(lagaan.id)!!.isWorld)

    // The patch now continues. Its record must not be the old one.
    gate.complete(Unit)
    wait()
    val record = library.currentCatalogue!!.index.record(lagaan.id)!!
    assertTrue("the patch was redone with the new library map", record.isWorld)
    assertEquals(listOf("Hindi"), record.libraries.toList())
  }

  // Finding 7

  @Test fun theConsumerStopsForPlaybackLikeTheProducer() = runTest {
    val data = FakeData((1..6).map { movie("Film $it") }).also {
      it.generation = 1
      it.batchSize = 2
    }
    // A film starts after the first batch is queued, before the builder takes it.
    data.beforeBatch = { at -> if (at == 1) data.playing = true }
    val library = launch(data)
    val build = record(library.libraryBuild())
    record(library.home())
    wait()
    assertEquals("nothing is made while the film plays, not even from the queued batch", LibraryBuild(0, 6), build.last())

    data.playing = false
    wait()
    assertNull(build.last())
    assertEquals(6, library.currentCatalogue!!.index.count)
  }
}
