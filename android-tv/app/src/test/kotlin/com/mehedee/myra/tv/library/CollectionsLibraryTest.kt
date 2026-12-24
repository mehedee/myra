@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.library

import androidx.paging.PagingData
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import com.mehedee.myra.tv.core.*
import com.mehedee.myra.tv.core.home.SmartCollections
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Collections page and the pinned rows over the real catalogue. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CollectionsLibraryTest {
  private val folder: File = Files.createTempDirectory("collections").toFile()

  private fun TestScope.library(data: FakeData): RepositoryLibrary {
    val dispatcher = StandardTestDispatcher(testScheduler)
    return RepositoryLibrary(
      data, File(folder, "home.json"), File(folder, "exports"), scope = backgroundScope, io = dispatcher, compute = dispatcher,
      clock = { 1_700_000_000_000 }, zone = { ZoneId.of("UTC") },
    )
  }

  private fun title(name: String, language: String = "en", runtime: Int = 100) = movie(name).copy(
    metadata = Metadata(name.hashCode() and 0x7fffffff, name, "", rating = 7.0, voteCount = 500, genres = listOf("Drama"), language = language, runtimeMinutes = runtime),
  )

  /** The first page of a paged list. */
  private fun <T : Any> TestScope.loaded(pages: Flow<PagingData<T>>): List<T> {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val presenter = object : PagingDataPresenter<T>(dispatcher) {
      override suspend fun presentPagingDataEvent(event: PagingDataEvent<T>) {}
    }
    backgroundScope.launch(dispatcher) { presenter.collectFrom(pages.first()) }
    advanceTimeBy(1_000); runCurrent()
    return presenter.snapshot().items
  }

  private val short = title("Alpha", runtime = 20)
  private val shortKorean = title("Bravo", "ko", 25)
  private val long = title("Charlie")

  @Test fun aSmartCollectionShowsWorldTitlesOnItsPageButNotOnHome() = runTest {
    val library = library(FakeData(listOf(short, shortKorean, long)))
    val feeds = ArrayList<com.mehedee.myra.tv.ui.model.HomeFeed>()
    backgroundScope.launch(StandardTestDispatcher(testScheduler)) { library.home().collect { feeds.add(it) } }
    advanceTimeBy(1_000); runCurrent()
    val shelf = library.collections.shelf().first()
    val under = shelf.smart.first { it.name == "Under 30 minutes" }
    assertEquals(2, under.count)
    assertEquals(SmartCollections.defaults.map { it.id }, shelf.smart.map { it.id })
    assertEquals(setOf(short.id, shortKorean.id), library.collections.titles(under.id).let { loaded(it) }.map { it.id }.toSet())
    assertEquals(listOf(short.id), feeds.last().rows.first { it.title == "Under 30 minutes" }.items.map { it.id })

    library.collections.pinSmart(under.id, false)
    advanceTimeBy(1_000); runCurrent()
    assertTrue(feeds.last().rows.none { it.title == "Under 30 minutes" })
  }

  @Test fun anOwnCollectionIsMadeFilledRenamedAndDeleted() = runTest {
    val data = FakeData(listOf(short, shortKorean, long))
    val pages = library(data).collections
    pages.create("  Evenings ", long.id)
    val id = data.data.value.collections.single().id
    assertEquals("Evenings", pages.shelf().first().own.single().name)
    pages.setMember(id, shortKorean.id, true)
    assertEquals(listOf(true), pages.memberships(shortKorean.id).map { it.second })
    assertEquals(listOf(false), pages.memberships(short.id).map { it.second })
    assertEquals(setOf(long.id, shortKorean.id), pages.titles(id).let { loaded(it) }.map { it.id }.toSet())
    pages.setMember(id, long.id, false)
    pages.rename(id, "Nights")
    assertEquals(listOf(EntertainmentCollection(id, "Nights", setOf(shortKorean.id))), data.data.value.collections)
    pages.delete(id)
    assertNull(pages.collection(id).first())
    assertEquals(3, data.library.value.size)
  }
}
