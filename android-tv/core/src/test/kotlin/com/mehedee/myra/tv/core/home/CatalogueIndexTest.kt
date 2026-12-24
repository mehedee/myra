package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.EntertainmentCollection
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogueIndexTest {
  private fun traits(path: String) =
    TitleFacetDerivation.traits(title("T", versions = listOf(version(path))))

  @Test fun folderWordsNeedToBeWholeComponentsToCountAsGenres() {
    assertEquals(emptyList<String>(), traits("Family Guy/T.mkv").genres)
    assertEquals(listOf("Action"), traits("Hindi Action Movies/T.mkv").genres)
    assertEquals("hi", traits("Hindi Action Movies/T.mkv").language)
    assertEquals(listOf("Science Fiction"), traits("Sci-Fi/2019/T.mkv").genres)
    assertEquals(listOf("2019"), traits("Sci-Fi/2019/T.mkv").years)
  }

  @Test fun genericLanguageFoldersYieldAndAnimeImpliesJapanese() {
    assertEquals("ko", traits("Foreign Language Movies/Korean/T.mkv").language)
    assertEquals("Other foreign", traits("Foreign Language Movies/T.mkv").language)
    assertEquals("South Indian", traits("South Indian Movies/T.mkv").language)
    assertEquals(null, traits("South Park/T.mkv").language)
    assertTrue(traits("Anime-TV Series A — F/T.mkv").folder.isAnime)
    assertEquals("ta", traits("T.Tamil.720p.mkv").language)
    assertEquals("English", TitleFacetDerivation.languageLabel("en"))
    assertEquals("Language unknown", TitleFacetDerivation.languageLabel(""))
  }

  /** As Swift: filters read "K-Drama" as the genre Drama, shelves read it as Korean. */
  @Test fun kDramaFolderIsDramaForFilters() {
    assertEquals(listOf("Drama"), traits("K-Drama/T.mkv").genres)
    assertEquals(null, traits("K-Drama/T.mkv").language)
  }

  private val library = listOf(
    title("Alpha", year = "2019", versions = listOf(version("Bollywood/Action/Alpha.2019.1080p.mkv", "Movies", discovered = 3))),
    title("Beta", folder = "Hollywood/Comedy", file = "Beta.720p.mkv", source = "Movies"),
    title(
      "Gamma", Kind.SERIES,
      versions = listOf(version("Korean/Gamma/Gamma.S01E01.4K.mkv", "Asia", 5, 100.0, 1000.0, played = 50)),
    ),
    title("Delta", metadata = metadata("Delta", genres = listOf("Drama"), rating = 8.0, release = "2021-05-01", runtime = 100)),
    title(
      "Echo",
      versions = listOf(version("Echo.mkv", progress = 30.0, duration = 600.0, played = 90)),
    ),
  )
  private val index = HomeCatalogueIndex.of(library.asSequence())

  private fun ids(vararg names: String) = names.map { name -> library.first { it.name == name }.id }

  @Test fun filtersWorkFromFoldersAndFileNamesWithoutMetadata() {
    val options = index.options
    assertTrue(options.genres.any { it.value == "Action" && it.count > 0 })
    assertTrue(options.languages.map { it.value }.containsAll(listOf("hi", "ko", "en", "")))
    assertEquals(setOf("2160p", "1080p", "720p"), options.qualities.map { it.value }.toSet())
    assertEquals("2160p", options.qualities.first().value)
    assertEquals(listOf("2021", "2019"), options.years.map { it.value })
    assertEquals(setOf("Movies", "Asia", "Library"), options.sources.map { it.value }.toSet())
    val selection = LibraryFilterSelection().toggle("Action", LibraryFacet.GENRE).toggle("hi", LibraryFacet.LANGUAGE)
    val projection = index.project(EntertainmentPersonalData(), HomeFilter(selection = selection))
    assertEquals(ids("Alpha"), projection.filtered)
    assertEquals("Home and the facets share one list", options, projection.options)
  }

  @Test fun facetCountsLeaveTheirOwnFacetOut() {
    val filter = HomeFilter(selection = LibraryFilterSelection(genres = setOf("Action")))
    val options = index.facetOptions(EntertainmentPersonalData(), filter)
    assertTrue(options.genres.any { it.value == "Comedy" })
    assertEquals(listOf("hi"), options.languages.map { it.value })
  }

  @Test fun oneWalkCountsEachFacetAgainstTheOthers() {
    // Each item is a pair of a colour and a size.
    val items = listOf("red" to "S", "red" to "L", "blue" to "S", "green" to "L")
    val chosen = mapOf("colour" to setOf("red"), "size" to setOf("S"))
    fun value(item: Pair<String, String>, facet: String) = if (facet == "colour") item.first else item.second
    val tally = FacetTally<Pair<String, String>, String>(
      listOf("colour", "size"), passes = { item, facet -> value(item, facet) in chosen.getValue(facet) },
      values = { item, facet -> listOf(value(item, facet)) },
    )
    items.forEach(tally::add)
    assertEquals(listOf("red" to "S"), tally.passed)
    // Colours among the small ones, and sizes among the red ones. Green and large fails both.
    assertEquals(mapOf("red" to 1, "blue" to 1), tally.counts("colour"))
    assertEquals(mapOf("S" to 1, "L" to 1), tally.counts("size"))
  }

  @Test fun facetCountsFollowKindAndWatched() {
    val series = index.facetOptions(EntertainmentPersonalData(), HomeFilter(selection = LibraryFilterSelection(kind = LibraryKind.SERIES)))
    assertEquals(1, series.languages.sumOf { it.count })
    val watched = EntertainmentPersonalData(watched = index.records.map { it.id }.toSet())
    assertTrue(index.facetOptions(watched, HomeFilter(selection = LibraryFilterSelection(hideWatched = true))).languages.isEmpty())
  }

  @Test fun queryKindAndWatched() {
    val personal = EntertainmentPersonalData(watched = setOf("movie|Beta"))
    fun filtered(filter: HomeFilter) = index.filtered(personal, filter).map { it.id }
    assertEquals(ids("Delta"), filtered(HomeFilter(query = " DELT ")))
    assertEquals(ids("Gamma"), filtered(HomeFilter(selection = LibraryFilterSelection(kind = LibraryKind.SERIES))))
    assertTrue("movie|Beta" !in filtered(HomeFilter(selection = LibraryFilterSelection(hideWatched = true))))
  }

  @Test fun projectionAndRows() {
    val personal = EntertainmentPersonalData(
      watchlist = setOf("movie|Delta", "movie|Alpha", "gone"),
      collections = listOf(EntertainmentCollection("c", "Mine", setOf("movie|Beta"))),
      homeCategories = HomeCategoryPreferences(pinned = setOf("korean-series")),
    )
    val projection = index.project(personal)
    assertEquals(ids("Echo", "Gamma"), projection.continueWatching)
    assertEquals(ids("Alpha", "Delta"), projection.watchlist)
    assertEquals(ids("Delta"), projection.movies)
    assertEquals(ids("Delta"), projection.latest)
    assertEquals(ids("Gamma", "Alpha"), projection.recent.take(2))
    assertEquals(listOf(HomeCategoryKind.KOREAN_SERIES), projection.shelves.map { it.kind })
    assertTrue(projection.browse.any { it.kind == HomeCategoryKind.HINDI_MOVIES && it.count == 1 })
    val rows = HomeRows.build(projection, personal, recommended = ids("Delta", "Alpha", "Beta"))
    assertEquals(
      listOf("continueWatching", "category:korean-series", "recommended", "recent", "watchlist", "topRated", "latest", "collection:c"),
      rows.map { it.key },
    )
    assertEquals(ids("Gamma"), rows.first().titleIds)
    val hidden = personal.copy(
      homeCategories = personal.homeCategories!!.settingSectionHidden(HomeSection.RECENT, true)
    )
    assertTrue(HomeRows.build(projection, hidden).none { it.key == "recent" })
  }

  @Test fun newEpisodes() {
    val series = library[2]
    val followed = EntertainmentPersonalData(followed = setOf(series.id))
    assertEquals(setOf(series.id), HomeRows.newEpisodeTitleIds(library, followed))
    val known = followed.copy(knownEpisodeIDs = setOf(HomeRows.episodeId(series.versions[0].media.entry.name)))
    assertTrue(HomeRows.newEpisodeTitleIds(library, known).isEmpty())
    val rows = HomeRows.build(index.project(followed), followed, newEpisodes = setOf(series.id))
    assertEquals(listOf(series.id), rows.first { it.key == "newEpisodes" }.titleIds)
  }
}
