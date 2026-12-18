@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.library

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

/** What a launch does with the catalogue saved by the one before it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SavedCatalogueTest {
  private val folder: File = Files.createTempDirectory("saved").toFile()
  private val cacheFile = File(folder, "catalogue.cache")
  private val snapshot = File(folder, "home.json")

  /** One launch. [version] is the app version the saved file must match. */
  private fun TestScope.launch(
    data: FakeData, version: Int = 1, scope: CoroutineScope = backgroundScope,
  ): RepositoryLibrary {
    val dispatcher = StandardTestDispatcher(testScheduler)
    return RepositoryLibrary(
      data, snapshot, File(folder, "exports"), scope = scope, io = dispatcher, compute = dispatcher,
      clock = { 1_700_000_000_000 }, zone = { ZoneId.of("UTC") }, weekend = { setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY) },
      catalogueCache = CatalogueCache(cacheFile, version),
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

  /** A first launch that builds and saves; the next launch starts from what it left. */
  private fun TestScope.firstLaunch(films: Int = 5, generation: Long = 1): FakeData {
    val data = FakeData((1..films).map { movie("Film $it") }).also { it.generation = generation }
    // The launch ends with its process: its scope goes, so it cannot rebuild for the next one.
    val process = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
    val first = launch(data, scope = process)
    val watching = process.launch { first.home().collect { } }
    wait()
    watching.cancel()
    process.cancel()
    assertTrue("the first launch saves a catalogue", cacheFile.exists())
    // The next launch must not lean on the saved Home rows.
    snapshot.delete()
    data.builds = 0
    return data
  }

  @Test fun homeShowsRowsFromTheSavedCatalogueWhileTheRebuildIsStillRunning() = runTest {
    val data = firstLaunch(5, generation = 1)
    // The library changed since: a new film, and the generation moved.
    data.library.value = data.library.value + movie("Film 6").let { it.id to it }
    data.generation = 2
    data.hold = CompletableDeferred()

    val next = launch(data)
    val feeds = record(next.home())
    wait()

    // Rows are there although the rebuild has been waiting on the database all along.
    assertEquals(1, data.builds)
    assertEquals(5, feeds.last().recent())
    assertNotNull(feeds.last().hero)
    assertEquals("no placeholder once a catalogue exists", null, record(next.libraryBuild()).last())

    data.hold!!.complete(Unit)
    wait()
    assertEquals("the finished rebuild brings the new film", 6, feeds.last().recent())
    assertEquals(2, readGeneration())
  }

  @Test fun aCurrentSavedCatalogueIsNotRebuilt() = runTest {
    val data = firstLaunch(5, generation = 3)
    val feeds = record(launch(data).home())
    wait(60_000)
    assertEquals(5, feeds.last().recent())
    assertEquals("same generation, same library: no rebuild", 0, data.builds)
  }

  @Test fun aChangeAfterAFreshStartStillRebuilds() = runTest {
    val data = firstLaunch(5, generation = 3)
    val next = launch(data)
    val feeds = record(next.home())
    wait()
    assertEquals(0, data.builds)
    data.library.value = data.library.value + movie("Film 6").let { it.id to it }
    data.generation = 4
    wait()
    assertEquals(1, data.builds)
    assertEquals(6, feeds.last().recent())
  }

  @Test fun aSourceMovedToAnotherLibraryRebuilds() = runTest {
    val data = firstLaunch(5, generation = 3)
    val source = com.mehedee.myra.tv.data.Source("s1", "Living room", "http://nas.invalid/media/", null, null, null, 0, 0, "Hindi")
    data.sources.value = listOf(source)
    val feeds = record(launch(data).home())
    wait()
    assertEquals("the saved file knew no sources, so the library mapping differs", 1, data.builds)
    // Hindi is a World library: its titles are off Home, and the rebuilt catalogue files them so.
    assertNull(feeds.lastOrNull()?.recent())
    assertEquals(5, launch(data).also { record(it.home()); wait() }.currentCatalogue!!.index.records.count { it.isWorld })
  }

  @Test fun aSavedCatalogueOfAnotherAppVersionIsIgnored() = runTest {
    val data = firstLaunch(5, generation = 3)
    data.hold = CompletableDeferred()
    val next = launch(data, version = 2)
    val feeds = record(next.home())
    val build = record(next.libraryBuild())
    wait()
    assertTrue("nothing to show: no saved Home, no usable catalogue", feeds.isEmpty())
    assertEquals(LibraryBuild(0, 5), build.last())
    data.hold!!.complete(Unit)
    wait()
    assertEquals(5, feeds.last().recent())
    assertNull(record(next.libraryBuild()).last())
  }

  @Test fun aCorruptSavedCatalogueIsIgnoredAndBuiltAgain() = runTest {
    val data = firstLaunch(5, generation = 3)
    val bytes = cacheFile.readBytes()
    bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 0x7F).toByte()
    cacheFile.writeBytes(bytes)
    val feeds = record(launch(data).home())
    wait()
    assertEquals("a bad file costs one build", 1, data.builds)
    assertEquals(5, feeds.last().recent())
    // The build wrote a good file over it.
    assertNotNull(CatalogueCache(cacheFile, 1).read())
  }

  @Test fun theFirstBuildReportsRealProgressAndOnlyWhileNothingIsShown() = runTest {
    val data = FakeData((1..7).map { movie("Film $it") }).also { it.generation = 1; it.hold = CompletableDeferred() }
    val library = launch(data)
    val build = record(library.libraryBuild())
    val feeds = record(library.home())
    wait()
    assertEquals("nothing saved, nothing built: the placeholder's state", LibraryBuild(0, 7), build.last())
    assertTrue(feeds.isEmpty())
    data.hold!!.complete(Unit)
    wait()
    assertEquals(7, feeds.last().recent())
    assertNull("done: no placeholder", build.last())
  }

  @Test fun withoutALibraryTheBuildEndsAtOnceAndHomeIsEmpty() = runTest {
    val data = FakeData().also { it.generation = 1 }
    val library = launch(data)
    val feeds = record(library.home())
    val build = record(library.libraryBuild())
    wait()
    assertEquals(HomeFeed(null, emptyList()), feeds.last())
    assertNull(build.last())
  }

  @Test fun patchesDuringARebuildAreNotLostWhenTheCatalogueCameFromTheFile() = runTest {
    val data = firstLaunch(3, generation = 1)
    data.generation = 2
    data.library.value = data.library.value + movie("Film 4").let { it.id to it }
    data.hold = CompletableDeferred()
    val next = launch(data)
    val feeds = record(next.home())
    wait()
    // The viewer watches a film while the rebuild waits.
    val film = data.library.value.values.first()
    data.watching.value = listOf(
      com.mehedee.myra.tv.data.ContinueWatching(
        com.mehedee.myra.tv.data.TitleSummary(film.id, film.name, film.year, film.kind, null, null, 0),
        film.versions.first().id, film.versions.first().media.entry.name, null, null, 600.0, 6_000.0, 5,
      )
    )
    wait()
    assertEquals(film.id, feeds.last().hero!!.card.id)
    data.hold!!.complete(Unit)
    wait()
    assertEquals("the rebuilt catalogue keeps the patch", film.id, feeds.last().hero!!.card.id)
    assertFalse(feeds.last().rows.isEmpty())
  }

  private fun readGeneration() = CatalogueCache(cacheFile, 1).read()!!.stamp.generation
}
