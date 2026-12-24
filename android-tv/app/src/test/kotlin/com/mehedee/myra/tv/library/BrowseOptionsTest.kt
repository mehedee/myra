@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Metadata
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.home.HomeCatalogueIndex
import com.mehedee.myra.tv.core.recommend.Discovery
import com.mehedee.myra.tv.ui.model.*
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The counts and the size of a browse page, from the same walk as its titles. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class BrowseOptionsTest {
  private val now = 1_700_000_000_000
  private var next = 1

  private fun title(name: String, language: String, year: String, genre: String, kind: Kind = Kind.MOVIE, height: Int = 1080): Title =
    movie(name, year).let {
      it.copy(
        id = "${kind.id}|${name.lowercase()}|$year", kind = kind,
        versions = listOf(version("$name.$year.${height}p.mkv")),
        metadata = Metadata(next++, name, "", rating = 7.0, voteCount = 100, genres = listOf(genre), language = language,
          runtimeMinutes = 100, releaseDate = "$year-01-01"),
      )
    }

  private val titles = listOf(
    title("Alpha", "en", "2020", "Drama"), title("Bravo", "en", "2021", "Comedy", height = 2160),
    title("Charlie", "hi", "2020", "Drama"), title("Delta", "", "2020", "Drama"),
    title("Echo", "ko", "2021", "Action & Adventure", Kind.SERIES), title("Foxtrot", "en", "2020", "Action", Kind.SERIES),
  )
  private val personal = EntertainmentPersonalData(watched = setOf("movie|alpha|2020"))
  private val index = HomeCatalogueIndex.of(titles.asSequence())
  private fun pass(filter: BrowseFilter, kind: TitleKind = TitleKind.Movie) =
    browsePass(index, kind, filter, Marks(personal, emptyMap()), Discovery(index.records, personal, now, zone = ZoneId.of("UTC")))

  private fun BrowseResult.names() = ids.map { it.split('|')[1] }.toSet()
  private fun BrowseResult.counts(facet: Facet) = options.values.getValue(facet).map { it.label to it.count }

  @Test fun eachFacetCountsWhatTheOthersLeave() {
    val all = pass(BrowseFilter())
    assertEquals(4 to 4, all.options.shown to all.options.total)
    assertEquals(listOf("Drama" to 3, "Comedy" to 1), all.counts(Facet.Genre))
    assertEquals(listOf("2020s" to 4, "2021" to 1, "2020" to 3), all.counts(Facet.Year))
    assertEquals(listOf("4K" to 1, "1080p" to 3), all.counts(Facet.Quality))

    val drama = pass(BrowseFilter(values = mapOf(Facet.Genre to setOf("Drama"))))
    assertEquals(3 to 4, drama.options.shown to drama.options.total)
    // Genre keeps its own counts; the others count dramas only.
    assertEquals(listOf("Drama" to 3, "Comedy" to 1), drama.counts(Facet.Genre))
    assertEquals(listOf("2020s" to 3, "2020" to 3), drama.counts(Facet.Year))
    assertEquals(listOf("English" to 1, "Hindi" to 1, "Language unknown" to 1), drama.counts(Facet.Language))
  }

  @Test fun everyCountIsWhatChoosingTheValueLists() {
    val base = BrowseFilter(allKinds = true, unwatchedOnly = true)
    for (facet in Facet.entries) for ((value, count) in pass(base).counts(facet)) {
      assertEquals("$facet $value", count, pass(base.toggling(facet, value)).ids.size)
    }
  }

  @Test fun unknownLanguageIsAValue() {
    val unknown = BrowseFilter(values = mapOf(Facet.Language to setOf("Language unknown")))
    assertEquals(setOf("delta"), pass(unknown).names())
    assertEquals(setOf("delta", "charlie"), pass(unknown.toggling(Facet.Language, "Hindi")).names())
  }

  @Test fun aChosenValueThatOthersEmptyStaysWithZero() {
    val filter = BrowseFilter(values = mapOf(Facet.Genre to setOf("Comedy"), Facet.Language to setOf("Hindi")))
    val found = pass(filter)
    assertEquals(0, found.options.shown)
    assertEquals(listOf("English" to 1, "Hindi" to 0), found.counts(Facet.Language))
  }

  @Test fun allTitlesHoldsBothKindsAndWorldTitles() {
    val page = allTitlesPage.filter
    val all = pass(page)
    assertEquals(setOf("alpha", "bravo", "charlie", "delta", "echo", "foxtrot"), all.names())
    // "Action & Adventure" of a series and "Action" are one genre.
    assertTrue("Action" to 2 in all.counts(Facet.Genre))
    val films = pass(page.toggling(Facet.Kind, "Movies"))
    assertEquals(setOf("alpha", "bravo", "charlie", "delta"), films.names())
    assertEquals(6, films.options.total)
    val series = pass(page.toggling(Facet.Kind, "Series"))
    assertEquals(setOf("echo", "foxtrot"), series.names())
    assertEquals(0, page.activeCount)
    assertEquals(page, page.toggling(Facet.Kind, "Series").copy(unwatchedOnly = true).cleared())
  }

  @Test fun hideWatchedAndACategoryLeaveTheTotal() {
    val unwatched = pass(BrowseFilter(unwatchedOnly = true))
    assertEquals(3 to 4, unwatched.options.shown to unwatched.options.total)
    val hindi = pass(BrowseFilter(values = mapOf(Facet.Category to setOf("Hindi Movies"))))
    assertEquals(1 to 4, hindi.options.shown to hindi.options.total)
    // The page of a Home tile is that category.
    val tile = pass(categoryPage("hindi-movies", "Hindi Movies").filter)
    assertEquals(1 to 1, tile.options.shown to tile.options.total)
  }

  @Test fun runtimeAndRatingAreCountedLikeTheRest() {
    val all = pass(BrowseFilter())
    assertEquals(listOf("90–120 min" to 4), all.counts(Facet.Runtime))
    assertEquals(listOf("Rated 6+" to 4, "Rated 7+" to 4), all.counts(Facet.Rating))
    // One step at a time: another one replaces it.
    val seven = BrowseFilter().toggling(Facet.Rating, "Rated 6+").toggling(Facet.Rating, "Rated 7+")
    assertEquals(setOf("Rated 7+"), seven.values[Facet.Rating])
    assertEquals(4, pass(seven).options.shown)
  }

  @Test fun aPageRuleSetsTheTotalAndIsNoFilter() {
    val drama = genrePage(TitleKind.Movie, "Drama").filter
    val found = pass(drama)
    assertEquals(3 to 3, found.options.shown to found.options.total)
    assertEquals(0, drama.activeCount)
    assertEquals(drama, drama.copy(unwatchedOnly = true).cleared())
    // A series genre counts under its film name.
    assertEquals(2, pass(genrePage(TitleKind.Series, "Action").filter, TitleKind.Series).options.total)
  }

  @Test fun whatIsOnIsSaidInPlainWords() {
    val filter = BrowseFilter(values = mapOf(Facet.Year to setOf("2024"), Facet.Language to setOf("Hindi")), unwatchedOnly = true)
    assertEquals("Hindi, 2024, not watched", filter.summary)
    assertEquals(3, filter.activeCount)
  }

  @Test fun aPassStopsWhenItIsCancelled() {
    assertThrows(CancellationException::class.java) {
      browsePass(index, TitleKind.Movie, BrowseFilter(), Marks(personal, emptyMap()), Discovery(index.records, personal, now)) {
        throw CancellationException()
      }
    }
  }

  @Test fun countsAndGridShareOnePassAndANewFilterDropsTheOld() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val folder: File = Files.createTempDirectory("library").toFile()
    val library = RepositoryLibrary(
      FakeData(titles), File(folder, "home.json"), folder, scope = backgroundScope, io = dispatcher, compute = dispatcher,
      clock = { now }, zone = { ZoneId.of("UTC") },
    )
    val filter = BrowseFilter()
    val seen = ArrayList<BrowsePage>()
    val old = backgroundScope.launch(dispatcher) { library.browsePage(TitleKind.Movie, filter).collect { seen.add(it) } }
    advanceTimeBy(1_000)
    runCurrent()
    assertEquals(4, seen.last().options!!.shown)
    assertEquals(1, library.rankings)
    // The page moves on: the old pass ends at once and is made again only when asked for.
    old.cancel()
    assertEquals(3, library.browseOptions(TitleKind.Movie, filter.copy(unwatchedOnly = false, values = mapOf(Facet.Genre to setOf("Drama")))).first()!!.shown)
    assertEquals(2, library.rankings)
    runCurrent()
    library.browseOptions(TitleKind.Movie, filter).first()
    assertEquals(3, library.rankings)
  }

  /** A page that lives long tries many filters. None may leave work behind in the app's scope. */
  @Test fun aFilterThatWasLeftHoldsNothing() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val folder: File = Files.createTempDirectory("library").toFile()
    val library = RepositoryLibrary(
      FakeData(titles), File(folder, "home.json"), folder, scope = backgroundScope, io = dispatcher, compute = dispatcher,
      clock = { now }, zone = { ZoneId.of("UTC") },
    )
    suspend fun filterBy(genre: String) = library.browseOptions(TitleKind.Movie, BrowseFilter(values = mapOf(Facet.Genre to setOf(genre)))).first()
    fun jobs() = backgroundScope.coroutineContext.job.children.count()
    filterBy("Drama")
    advanceTimeBy(20_000)
    runCurrent()
    val before = jobs()
    for (genre in listOf("Comedy", "Action", "Horror", "Drama")) filterBy(genre)
    advanceTimeBy(20_000)
    runCurrent()
    assertEquals(before, jobs())
  }

  @Test fun seeAllOfASuggestionRowLeavesOut3dOnlyTitles() {
    val flat = title("Flat", "en", "2020", "Drama")
    val deep = title("Deep", "en", "2020", "Drama").copy(versions = listOf(version("Deep.2020.1080p.3D.HSBS.mkv")))
    val index = HomeCatalogueIndex.of(sequenceOf(flat, deep))
    assertTrue(index.record(deep.id)!!.isOnly3D)
    fun ids(filter: BrowseFilter) =
      browsePass(index, TitleKind.Movie, filter, Marks(personal, emptyMap()), Discovery(index.records, personal, now, zone = ZoneId.of("UTC"))).ids
    assertEquals(listOf(flat.id), ids(seeAll(TitleKind.Movie, "topPicks", "Top picks for you").filter))
    assertEquals(listOf(flat.id), ids(seeAll("recommended", "Recommended for You")!!.filter))
    // The whole list has them.
    assertEquals(setOf(flat.id, deep.id), ids(BrowseFilter()).toSet())
  }

  /** The size of the real library. The bound is loose: it guards against a pass that grows with the values. */
  @Test fun aPassOverALargeLibraryIsQuick() {
    val languages = listOf("en", "hi", "ko", "", "fr")
    val genres = listOf("Drama", "Comedy", "Action")
    val many = HomeCatalogueIndex.of((0 until 31_502).asSequence().map { i ->
      title("Film $i", languages[i % 5], "${1960 + i % 60}", genres[i % 3], if (i % 4 == 0) Kind.SERIES else Kind.MOVIE)
    })
    val discovery = Discovery(many.records, personal, now, zone = ZoneId.of("UTC"))
    val filter = allTitlesPage.filter.copy(values = mapOf(Facet.Genre to setOf("Drama")))
    repeat(3) { browsePass(many, TitleKind.Movie, filter, Marks(personal, emptyMap()), discovery) }
    val millis = measureTimeMillis { browsePass(many, TitleKind.Movie, filter, Marks(personal, emptyMap()), discovery) }
    println("BROWSE PASS 31502 titles: $millis ms")
    assertTrue("$millis ms", millis < 2_000)
  }
}
