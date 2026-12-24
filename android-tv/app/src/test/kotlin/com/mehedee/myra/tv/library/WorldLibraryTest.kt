@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.DirectoryEntry
import com.mehedee.myra.tv.core.EntertainmentCollection
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.MediaFile
import com.mehedee.myra.tv.core.Metadata
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.core.home.HomeFilters
import com.mehedee.myra.tv.core.home.WorldLanguage
import com.mehedee.myra.tv.data.ContinueWatching
import com.mehedee.myra.tv.data.TitleSummary
import com.mehedee.myra.tv.ui.model.*
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WorldLibraryTest {
  private val folder: File = Files.createTempDirectory("world").toFile()

  private fun TestScope.library(data: FakeData): RepositoryLibrary {
    val dispatcher = StandardTestDispatcher(testScheduler)
    return RepositoryLibrary(
      data, File(folder, "home.json"), File(folder, "exports"),
      scope = backgroundScope, io = dispatcher, compute = dispatcher,
      clock = { 1_700_000_000_000 }, zone = { ZoneId.of("UTC") },
    )
  }

  private fun <T> TestScope.record(flow: kotlinx.coroutines.flow.Flow<T>): List<T> {
    val seen = ArrayList<T>()
    backgroundScope.launch(StandardTestDispatcher(testScheduler)) { flow.collect { seen.add(it) } }
    runCurrent()
    return seen
  }

  private fun TestScope.settle() {
    advanceTimeBy(1_000)
    runCurrent()
  }

  private fun title(
    name: String, language: String = "en", source: String = "Living room", kind: Kind = Kind.MOVIE, rating: Double = 8.0,
  ): Title {
    val path = "$name.2020.1080p.mkv"
    val media = MediaFile("s-$source", source, "http://nas.invalid/$source/", DirectoryEntry(path, "http://nas.invalid/$source/$path", EntryKind.FILE, 2_400_000_000, null), path)
    return Title(
      "${kind.id}|${name.lowercase()}|2020", name, "2020", kind, listOf(Version(media)),
      Metadata(
        providerId = (name.hashCode() and 0x7fffffff) + 1, title = name, overview = "", rating = rating, voteCount = 5000,
        genres = listOf("Action"), language = language, backdropUrl = "https://image.tmdb.org/t/p/w1280/$name.jpg",
      ),
    )
  }

  private val english = listOf("Alpha", "Bravo", "Charlie", "Delta", "Echo", "Foxtrot").map { title(it) }
  private val hindiByLanguage = title("Dangal", "hi")
  private val hindiByLibrary = title("Lagaan", "en", "Hindi Movies")
  private val tamil = title("Vikram", "ta")
  private val bangla = title("Hawa", "bn", "Kolkata Bangla")
  private val korean = title("Parasite", "ko")
  private val koreanSeries = title("Squid Game", "ko", "Korean TV", Kind.SERIES)
  private val world = listOf(hindiByLanguage, hindiByLibrary, tamil, bangla, korean, koreanSeries)
  private val worldIds = world.map { it.id }.toSet()

  private fun watching(title: Title) = ContinueWatching(
    TitleSummary(title.id, title.name, title.year, title.kind, null, null, 0),
    title.versions.first().id, title.versions.first().media.entry.name, null, null, 600.0, 6_000.0, 5,
  )

  @Test fun homeLeavesOutWorldTitlesExceptContinueWatchingAndWatchlist() = runTest {
    val data = FakeData(english + world)
    data.data.value = data.data.value.copy(
      watchlist = setOf(koreanSeries.id),
      followed = setOf(koreanSeries.id),
      collections = listOf(EntertainmentCollection("c1", "Mixed", setOf(english[0].id, hindiByLanguage.id))),
    )
    data.watching.value = listOf(watching(hindiByLanguage), watching(tamil))
    val feeds = record(library(data).home())
    settle()
    val feed = feeds.last()
    // The user's own picks keep World titles in their rows, but a World title is never the hero.
    assertTrue(feed.hero!!.card.id in english.map { it.id })
    assertEquals("Tonight's pick", feed.hero!!.eyebrow)
    assertEquals(listOf(hindiByLanguage.id, tamil.id), feed.rows.first { it.id == "upnext" }.items.map { it.id })
    assertEquals(listOf(koreanSeries.id), feed.rows.first { it.id == "watchlist" }.items.map { it.id })
    // Everything else has none.
    for (row in feed.rows.filter { it.id != "upnext" && it.id != "watchlist" }) {
      assertTrue("${row.id} holds ${row.items.map { it.id }.filter { it in worldIds }}", row.items.none { it.id in worldIds })
    }
    assertTrue(feed.rows.none { it.id in setOf("lib-hindi", "lib-bangla", "lib-south-indian", "lib-korean") })
    assertEquals(english.size, feed.rows.first { it.id == "recent" }.items.size)
    assertEquals(listOf(english[0].id), feed.rows.first { it.id == "collection-c1" }.items.map { it.id })
  }

  @Test fun aResumedWorldTitleStaysInTheRowAndTheHeroIsTheFirstOtherResume() = runTest {
    val data = FakeData(english + world)
    data.watching.value = listOf(watching(hindiByLanguage), watching(english[2]), watching(tamil))
    val feeds = record(library(data).home())
    settle()
    val feed = feeds.last()
    assertEquals(english[2].id, feed.hero!!.card.id)
    assertEquals("Continue watching", feed.hero!!.eyebrow)
    // Every other resume entry keeps its place, the World ones included.
    assertEquals(listOf(hindiByLanguage.id, tamil.id), feed.rows.first { it.id == "upnext" }.items.map { it.id })
  }

  @Test fun theTonightHeroIsNeverWorldAndPicksSkipWorldTitles() = runTest {
    val data = FakeData(world + english.take(1))
    val library = library(data)
    val feeds = record(library.home())
    settle()
    assertEquals(english[0].id, feeds.last().hero!!.card.id)
    val picks = record(library.pick(null, emptySet()))
    settle()
    assertEquals(english[0].id, picks.last()!!.card.id)
    val onlyWorld = FakeData(world)
    val worldPicks = record(library(onlyWorld).pick(null, emptySet()))
    settle()
    assertNull(worldPicks.last())
  }

  @Test fun aCategoryOfHomeCountsAndListsNoWorldTitles() = runTest {
    val french = title("Amelie", "fr")
    val data = FakeData(english + world + french)
    val library = library(data)
    val feeds = record(library.home())
    settle()
    val tile = feeds.last().rows.first { it.id == "browse" }.categories.first { it.id == "other-languages" }
    // Tamil, Bangla and Korean films are in the category too, but have the World page.
    assertEquals(1, tile.count)
    val page = categoryPage(tile.id, tile.name).filter
    fun ids(filter: BrowseFilter) = library.matching(library.currentCatalogue!!, TitleKind.Movie, filter, Marks(data.data.value, emptyMap())).toSet()
    assertEquals(setOf(french.id), ids(page))
    assertEquals("clearing the filters keeps them out", setOf(french.id), ids(page.cleared()))
    // Movies lists the whole category.
    assertEquals(setOf(french.id, tamil.id, bangla.id, korean.id), ids(BrowseFilter(values = mapOf(Facet.Category to setOf(tile.name)))))
  }

  @Test fun customiseHomeHasNoWorldLibraryRows() = runTest {
    val data = FakeData(english + world)
    val library = library(data)
    val choices = record(library.homeChoices())
    settle()
    val titles = choices.last().categories.map { it.title }
    assertTrue(titles.none { it in WorldLanguage.libraries })
    assertTrue("English Movies" in titles)
    // They are listed, so that they can be pinned, but are off.
    assertTrue(choices.last().categories.filter { it.id == "hindi-movies" || it.id == "korean-series" }.let { it.size == 2 && it.none { row -> row.shown } })
  }

  @Test fun oldSavedChoicesNamingRemovedRowsStillWork() = runTest {
    val data = FakeData(english + world)
    data.data.value = data.data.value.copy(
      homeCategories = HomeCategoryPreferences(
        order = listOf("lib-hindi", "recent", "lib-korean", "lib-south-indian", "topRated"),
        hidden = setOf("lib-bangla"), pinned = setOf("lib-hindi"),
      ),
    )
    val library = library(data)
    val feeds = record(library.home())
    val choices = record(library.homeChoices())
    settle()
    val shown = feeds.last().rows.map { it.id }
    assertTrue(shown.indexOf("recent") in 0 until shown.indexOf("topRated"))
    assertTrue(feeds.last().rows.none { it.id.startsWith("lib-") && it.id.substringAfter("lib-") in setOf("hindi", "bangla", "south-indian", "korean") })
    val ids = choices.last().categories.map { it.id }
    assertTrue(ids.none { it in setOf("lib-hindi", "lib-korean", "lib-south-indian", "lib-bangla") })
    assertFalse(choices.last().categories.any { it.pinned })
  }

  @Test fun aSnapshotSavedBeforeWorldIsIgnored() = runTest {
    // What the previous release wrote: Hindi on Home, and the stamp it used.
    val legacy = "|||||true|false"
    HomeSnapshot(
      english[0].id, "Tonight's pick",
      listOf(HomeSnapshot.Row("lib-hindi", "Hindi", RowStyle.Poster, listOf(hindiByLibrary.id))), legacy, "2023-11-14",
    ).write(File(folder, "home.json"))
    assertNotEquals(legacy, HomeSnapshot.stamp(null, HomeFilters()))
    val data = FakeData(english + world)
    val slow = object : com.mehedee.myra.tv.library.LibraryData by data {
      override suspend fun forEachTitleBatch(block: suspend (List<Title>) -> Unit) = kotlinx.coroutines.awaitCancellation()
    }
    val dispatcher = StandardTestDispatcher(testScheduler)
    val next = RepositoryLibrary(
      slow, File(folder, "home.json"), folder, scope = backgroundScope, io = dispatcher, compute = dispatcher,
      clock = { 1_700_000_000_000 }, zone = { ZoneId.of("UTC") },
    )
    val feeds = record(next.home())
    settle()
    assertTrue(feeds.isEmpty())
  }

  @Test fun worldTabsAreTheLanguagesThatHaveTitles() = runTest {
    val library = library(FakeData(english + hindiByLanguage + koreanSeries))
    val tabs = record(library.worlds())
    settle()
    assertEquals(listOf(WorldLanguage.HINDI, WorldLanguage.KOREAN), tabs.last())
    val none = record(library(FakeData(english)).worlds())
    settle()
    assertEquals(emptyList<WorldLanguage>(), none.last())
  }

  @Test fun browseWithAWorldFilterReturnsOnlyThatTab() = runTest {
    val data = FakeData(english + world)
    val library = library(data)
    record(library.home())
    settle()
    fun ids(world: WorldLanguage, kind: TitleKind = TitleKind.Movie, filter: BrowseFilter = BrowseFilter(world = world)) =
      library.matching(library.currentCatalogue!!, kind, filter, Marks(data.data.value, emptyMap())).toSet()
    assertEquals(setOf(hindiByLanguage.id, hindiByLibrary.id), ids(WorldLanguage.HINDI))
    assertEquals(setOf(tamil.id), ids(WorldLanguage.SOUTH_INDIAN))
    assertEquals(setOf(bangla.id), ids(WorldLanguage.BANGLA))
    // Films and series together, whichever kind the page asks for.
    assertEquals(setOf(korean.id, koreanSeries.id), ids(WorldLanguage.KOREAN))
    assertEquals(setOf(korean.id, koreanSeries.id), ids(WorldLanguage.KOREAN, TitleKind.Series))
    // The other filters still apply inside a tab.
    assertEquals(setOf(korean.id), ids(WorldLanguage.KOREAN, filter = BrowseFilter(world = WorldLanguage.KOREAN, values = mapOf(Facet.Genre to setOf("Action"), Facet.Library to setOf("Living room")))))
    assertEquals(
      listOf("Dangal", "Lagaan"),
      library.matching(library.currentCatalogue!!, TitleKind.Movie, BrowseFilter(world = WorldLanguage.HINDI, sort = BrowseSort.NAME), Marks(data.data.value, emptyMap()))
        .map { library.currentCatalogue!!.index.record(it)!!.displayName },
    )
    // Without a world filter the Movies page keeps listing every film, World ones too.
    val movies = library.matching(library.currentCatalogue!!, TitleKind.Movie, BrowseFilter(), Marks(data.data.value, emptyMap())).toSet()
    assertTrue(worldIds.minus(koreanSeries.id).all { it in movies })
    assertFalse(koreanSeries.id in movies)
  }

  @Test fun worldFacetsCoverItsFilmsAndSeries() = runTest {
    val library = library(FakeData(english + world))
    val facets = record(library.facets(TitleKind.Movie, WorldLanguage.KOREAN))
    settle()
    assertEquals(listOf("Korean", "Living room"), facets.last()[Facet.Library]!!.sorted())
  }
}
