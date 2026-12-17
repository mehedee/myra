package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.DirectoryEntry
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.MediaFile
import com.mehedee.myra.tv.core.Metadata
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.core.recommend.MyraViewingContext
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class OrganisedHomeTest {
  private val zone = ZoneId.of("UTC")
  private val factory = TitleRecordFactory()

  private fun file(source: String, name: String) = MediaFile(
    source, source, "http://nas.invalid/$source/", DirectoryEntry(name, "http://nas.invalid/$source/$name", EntryKind.FILE), name,
  )

  private fun record(
    name: String,
    year: Int? = 2020,
    source: String = "Sam English Movies",
    files: List<Pair<String, String>> = listOf(source to "$name.${year ?: ""}.1080p.mkv"),
    rating: Double? = 8.0,
    votes: Int = 1000,
    genres: List<String> = listOf("Drama"),
    backdrop: Boolean = true,
    added: Long = 0,
    id: String = "movie|${name.lowercase()}|${year ?: ""}",
  ): TitleRecord = factory.record(
    Title(
      id, name, year?.toString(), Kind.MOVIE,
      files.map { (from, fileName) -> Version(file(from, fileName), firstDiscovered = added) },
      rating?.let {
        Metadata(
          1, name, "", rating = it, voteCount = votes, genres = genres,
          backdropUrl = if (backdrop) "https://image.tmdb.org/t/p/w1280/b.jpg" else null,
        )
      },
    )
  )

  private fun shelves(
    records: List<TitleRecord>,
    personal: EntertainmentPersonalData = EntertainmentPersonalData(),
    filters: HomeFilters = HomeFilters(),
  ) = HomeShelves(records, personal, filters, 2026)

  private val evening = MyraViewingContext(Instant.parse("2026-12-18T14:00:00Z").toEpochMilli(), zone)

  private fun HomeShelves.ids(library: String) = library(library)

  @Test fun sourcesMapToLibraries() {
    fun map(name: String, url: String = "http://x/") = SourceLibraries.defaultFor(name, url)
    val owner = mapOf(
      "Sam 1080p English" to "English 1080p", "Sam English Movies" to "English 1080p",
      "Sam TV Series" to "Sam TV Series", "Hindi Movies" to "Hindi", "South Indian" to "South Indian",
      "Korean TV & Web" to "Korean", "IMDb Top 250" to "IMDb Top 250", "Animation 1080p" to "Animation",
      "Animation" to "Animation", "Kolkata Bangla" to "Bangla", "Foreign Language" to "Foreign Language",
      "3D Movies" to "3D Movies",
    )
    owner.forEach { (name, library) -> assertEquals(name, library, map(name)) }
    assertEquals("Hindi", map("Server 3", "http://x/DHAKA-FLIX-14/Hindi%20Movies/"))
    assertEquals("Foreign Language", map("Foreign Language", "http://x/English%20Movies/"))
    assertEquals(
      listOf("English 1080p", "Hindi", "Bangla", "Foreign Language", "Sam TV Series"),
      SourceLibraries.sorted(listOf("Sam TV Series", "Bangla", "Foreign Language", "English 1080p", "Hindi")),
    )
  }

  @Test fun topRatedNeedsBothRatingAndVotes() {
    val records = listOf(
      record("Both", rating = 7.5, votes = 500),
      record("Low rating", rating = 7.4, votes = 9_000),
      record("Few votes", rating = 9.0, votes = 499),
      record("Best", rating = 8.8, votes = 600),
    )
    assertEquals(listOf("movie|best|2020", "movie|both|2020"), shelves(records).topRated())
  }

  @Test fun rowsOrderByQualityWithUnwatchedFirst() {
    val records = listOf(
      record("Weak", rating = 5.5),
      record("Older", year = 2001),
      record("Newer", year = 2025),
      record("Soft", year = 2025, files = listOf("Sam English Movies" to "Soft.2025.720p.mkv")),
      record("Seen", year = 2025, rating = 9.5),
    )
    val personal = EntertainmentPersonalData(watched = setOf("movie|seen|2025"))
    assertEquals(
      listOf("movie|newer|2025", "movie|soft|2025", "movie|older|2001", "movie|weak|2020", "movie|seen|2025"),
      shelves(records, personal).ids("English 1080p"),
    )
  }

  @Test fun onlyTheBestReleaseOfATitleShows() {
    // The same film twice: once by another spelling of its id, in another library, in 720p.
    val records = listOf(
      record("Dune", source = "IMDb Top 250", files = listOf("IMDb Top 250" to "Dune.720p.mkv"), id = "movie|dune (top)|2020"),
      record("Dune"),
      // Unknown years stay apart.
      record("Home", year = null, id = "folder|a|home"), record("Home", year = null, id = "folder|b|home"),
    )
    val shelves = shelves(records)
    assertEquals(1, shelves.ids("English 1080p").count { "dune" in it })
    assertEquals(listOf("movie|dune|2020"), shelves.ids("IMDb Top 250"))
    assertEquals(3, shelves.newOnServers().size)
  }

  @Test fun titlesOnlyIn3DAreNeverSuggested() {
    val only = record("Glass", source = "3D Movies", rating = 9.0)
    val both = record(
      "Tide", files = listOf("3D Movies" to "Tide.2020.1080p.3D.HSBS.mkv", "Sam English Movies" to "Tide.2020.720p.mkv"),
    )
    assertTrue(only.isOnly3D)
    assertFalse(both.isOnly3D)
    // The 3D release does not raise the resolution of the flat one.
    assertEquals(720, both.height)
    val shelves = shelves(listOf(only, both))
    assertEquals(listOf("movie|tide|2020"), shelves.suggestible.map { it.id })
    assertEquals(listOf("movie|tide|2020"), shelves.topRated())
    assertEquals(listOf("movie|tide|2020"), shelves.genre(HomeGenre.DRAMA))
    assertEquals("movie|tide|2020", shelves.hero(evening))
    // Its own library row still lists it.
    assertTrue("movie|glass|2020" in shelves.ids("3D Movies"))
  }

  @Test fun heroRules() {
    val good = record("Good", rating = 7.0, year = 2000)
    val rejected = listOf(
      record("No backdrop", rating = 9.0, backdrop = false),
      record("Weak", rating = 6.9),
      record("Old", year = 1999, rating = 9.0),
      record("Soft", rating = 9.0, files = listOf("Sam English Movies" to "Soft.480p.mkv")),
      record("Unsharp", rating = 9.0, files = listOf("Sam English Movies" to "Unsharp.mkv")),
      record("Seen", rating = 9.0),
      record("Unmatched", rating = null),
    )
    val personal = EntertainmentPersonalData(watched = setOf("movie|seen|2020"))
    // The filters may be off; the hero rules hold anyway.
    val shelves = shelves(rejected + good, personal, HomeFilters(false, false))
    repeat(20) { assertEquals("movie|good|2000", shelves.hero(evening.copy(seed = it.toLong()))) }
    assertNull(shelves(rejected, personal, HomeFilters(false, false)).hero(evening))
    val dismissed = evening.copy(dismissed = setOf("movie|good|2000"))
    assertNull(shelves.hero(dismissed))
  }

  @Test fun anEveningEndsAtFive() {
    fun evening(at: String) = HomeShelves.evening(Instant.parse(at).toEpochMilli(), zone)
    assertEquals("2026-12-18", evening("2026-12-18T21:00:00Z"))
    assertEquals("2026-12-18", evening("2026-12-19T04:59:00Z"))
    assertEquals("2026-12-19", evening("2026-12-19T05:00:00Z"))
  }

  @Test fun homeFiltersHideOnlyWhatIsKnown() {
    val records = listOf(
      record("Old", year = 1999),
      record("Soft", files = listOf("Sam English Movies" to "Soft.480p.mkv")),
      record("Unknown", year = null, files = listOf("Sam English Movies" to "Unknown.mkv")),
    )
    assertEquals(listOf("movie|unknown|"), shelves(records).newOnServers())
    assertEquals(3, shelves(records, filters = HomeFilters(false, false)).newOnServers().size)
    assertEquals(2, shelves(records, filters = HomeFilters(hideBelow720p = false)).newOnServers().size)
  }

  @Test fun newestOnTheServersFirst() {
    val records = listOf(record("First", added = 1), record("Third", added = 3), record("Second", added = 2))
    assertEquals(listOf("movie|third|2020", "movie|second|2020", "movie|first|2020"), shelves(records).newOnServers())
  }

  @Test fun genreRowsIncludeTheSeriesNames() {
    assertTrue(HomeGenre.ACTION.holds(listOf("action & adventure")))
    assertTrue(HomeGenre.SCIENCE_FICTION.holds(listOf("sci-fi & fantasy")))
    assertEquals("Action", HomeGenre.canonical("Action & Adventure"))
  }

  @Test fun titlesNeedingDetailsComeInRowOrder() {
    val records = listOf(
      record("Rated"), record("Shown", year = 2001, rating = null), record("Newest", year = 2026, rating = null),
      record("Older", year = 2010, rating = null),
    )
    assertEquals(
      listOf("movie|shown|2001", "movie|newest|2026", "movie|older|2010"),
      shelves(records).needingDetails(listOf("movie|rated|2020", "movie|shown|2001"), 10),
    )
  }

  @Test fun rowsArrangeByPinThenOrderThenDefault() {
    val rows = HomeLayout.defaults(listOf("Hindi", "English 1080p"))
    assertEquals(
      listOf("continueWatching", "recent", "topRated", "lib-english-1080p", "lib-hindi", "genre-action"),
      rows.take(6).map { it.id },
    )
    val chosen = HomeCategoryPreferences(order = listOf("topRated", "continueWatching", "recent"), pinned = setOf("lib-hindi"))
    assertEquals(
      listOf("lib-hindi", "topRated", "lib-english-1080p", "genre-action"),
      HomeLayout.arrange(rows, chosen).map { it.id }.take(4),
    )
    val hidden = HomeLayout.settingShown(HomeCategoryPreferences(hiddenSections = setOf("recent")), "recent", true)
    assertTrue(HomeLayout.isShown(hidden, "recent"))
    assertFalse(HomeLayout.isShown(HomeLayout.settingShown(hidden, "lib-hindi", false), "lib-hindi"))
  }
}
