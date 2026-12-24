package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.AppleDate
import com.mehedee.myra.tv.core.DirectoryEntry
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.EntryKind
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.MediaFile
import com.mehedee.myra.tv.core.RecommendationFeedback
import com.mehedee.myra.tv.core.Metadata
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.core.recommend.MyraViewingContext
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
    tmdb: Int = (name.hashCode() and 0x7fffffff) + 1,
    library: ((MediaFile) -> String)? = null,
  ): TitleRecord = (library?.let(::TitleRecordFactory) ?: factory).record(
    Title(
      id, name, year?.toString(), Kind.MOVIE,
      files.map { (from, fileName) -> Version(file(from, fileName), firstDiscovered = added) },
      rating?.let {
        Metadata(
          tmdb, name, "", rating = it, voteCount = votes, genres = genres,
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
      shelves(records, personal).category(HomeCategoryKind.ENGLISH_MOVIES, pinned = true),
    )
  }

  @Test fun onlyTheBestReleaseOfATitleShows() {
    // The same TMDB film twice: once by another spelling of its id, in another library, in 720p.
    val records = listOf(
      record("Dune", source = "IMDb Top 250", files = listOf("IMDb Top 250" to "Dune.720p.mkv"), id = "movie|dune (top)|2020"),
      record("Dune"),
      // Unmatched titles stay apart, whatever their names say.
      record("Home", rating = null, id = "folder|a|home"), record("Home", rating = null, id = "folder|b|home"),
    )
    val shelves = shelves(records)
    assertEquals(1, shelves.category(HomeCategoryKind.ENGLISH_MOVIES, pinned = true).count { "dune" in it })
    assertEquals(listOf("movie|dune|2020"), shelves.top250())
    assertEquals(3, shelves.newOnServers().size)
  }

  @Test fun onlyTheSameTitleIsMerged() {
    val records = listOf(
      // Two films that share a name and a year.
      record("Twins", tmdb = 1, id = "movie|twins|2020"),
      record("Twins", tmdb = 2, id = "movie|twins (other)|2020"),
      // One TMDB number for a film and a series means two works.
      record("Film", tmdb = 9, added = 5),
      record("Film again", tmdb = 9, added = 2, files = listOf("Hindi Movies" to "Film.720p.mkv")),
      record("Show", tmdb = 9).copy(kind = Kind.SERIES, id = "series|show|"),
    )
    val merged = HomeShelves.deduplicate(records)
    assertEquals(
      listOf("movie|twins|2020", "movie|twins (other)|2020", "movie|film|2020", "series|show|"), merged.map { it.id },
    )
    assertEquals(2L, merged[2].firstDiscovered)
    assertEquals(listOf("Hindi", "English 1080p").sorted(), merged[2].libraries.sorted())
  }

  @Test fun a3DReleaseIsNeverRecommendedWhereverItIsFiled() {
    val tagged = record("Tagged", rating = 9.0, files = listOf("Sam English Movies" to "Tagged.2020.1080p.3D.HSBS.mkv"))
    val sbs = record("Sbs", rating = 9.0, files = listOf("Sam English Movies" to "Sbs.2020.1080p.SBS.mkv"))
    // The viewer filed the 3D source under another row name; its own name says 3D.
    val mapped = record("Mapped", rating = 9.0, source = "3D Movies", library = { "English 1080p" })
    // The viewer filed a source under 3D.
    val filed = record("Filed", rating = 9.0, library = { SourceLibraries.THREE_D })
    val records = listOf(tagged, sbs, mapped, filed)
    assertTrue(records.all { it.isOnly3D })
    val shelves = shelves(records)
    assertTrue(shelves.suggestible.isEmpty())
    assertTrue(shelves.topRated().isEmpty())
    assertTrue(shelves.newOnServers().isEmpty())
    assertTrue(HomeCategoryKind.entries.all { shelves.category(it, pinned = true).isEmpty() })
    assertNull(shelves.hero(evening))
    assertNull(shelves.heroWithoutDetails(evening))
    records.forEach { assertFalse(shelves.stillSuitsHero(it.id, evening, needsDetails = false)) }
  }

  @Test fun movingARowKeepsTheMacsChoices() {
    val mac = """{"version":1,"order":["english-movies","hindi-movies","anime"],"hidden":["anime"],""" +
      """"pinned":["hindi-movies"],"hiddenSections":["browse"],"sectionOrder":["recent","browse"]}"""
    val imported = Json.decodeFromString(HomeCategoryPreferences.serializer(), mac)
    val ids = HomeLayout.arrange(HomeLayout.defaults(listOf(HomeCategoryKind.TV_SERIES)), imported).map { it.id }
    var moved = HomeLayout.moving(imported, "topRated", 0, ids)
    assertEquals(listOf("english-movies", "hindi-movies", "anime", "topRated"), moved.order.take(4))
    // A second move, with a legacy id between rows of this TV, keeps it behind its neighbour.
    val between = moved.copy(order = listOf("topRated", "kids-and-family") + moved.order.filter { it != "topRated" })
    val again = HomeLayout.moving(between, "topRated", 1, HomeLayout.arrange(HomeLayout.defaults(listOf(HomeCategoryKind.TV_SERIES)), between).map { it.id })
    assertEquals(again.order.indexOf("topRated") + 1, again.order.indexOf("kids-and-family"))
    assertTrue(again.order.containsAll(listOf("english-movies", "hindi-movies", "anime")))

    // Sections are hidden where the Mac reads sections, TV rows where it reads categories.
    moved = HomeLayout.settingShown(moved, "recent", false)
    moved = HomeLayout.settingShown(moved, "tv-series", false)
    val exported = Json.parseToJsonElement(Json.encodeToString(HomeCategoryPreferences.serializer(), moved)).jsonObject
    fun list(name: String) = exported.getValue(name).jsonArray.map { it.jsonPrimitive.content }.toSet()
    assertEquals(setOf("browse", "recent"), list("hiddenSections"))
    assertEquals(setOf("anime", "tv-series"), list("hidden"))
    assertEquals(listOf("recent", "browse"), exported.getValue("sectionOrder").jsonArray.map { it.jsonPrimitive.content })
    assertEquals(setOf("hindi-movies"), list("pinned"))
    assertFalse(HomeLayout.isShown(moved, "recent"))
    assertTrue(HomeLayout.isShown(HomeLayout.settingShown(moved, "recent", true), "recent"))
  }

  @Test fun heroWithoutDetailsStillNeedsAGoodRelease() {
    val records = listOf(
      record("Good", rating = null, added = 1),
      record("Soft", rating = null, added = 5, files = listOf("Sam English Movies" to "Soft.480p.mkv")),
      record("Unsharp", rating = null, added = 4, files = listOf("Sam English Movies" to "Unsharp.mkv")),
      record("Flat no", rating = null, added = 3, files = listOf("Sam English Movies" to "Flat.no.1080p.3D.mkv")),
      record("Seen", rating = null, added = 2),
    )
    val shelves = shelves(records, EntertainmentPersonalData(watched = setOf("movie|seen|2020")), HomeFilters(false, false))
    assertEquals("movie|good|2020", shelves.heroWithoutDetails(evening))
    assertNull(shelves.heroWithoutDetails(evening.copy(dismissed = setOf("movie|good|2020"))))
    // With a token an earlier pick also needs its details.
    assertFalse(shelves.stillSuitsHero("movie|good|2020", evening, needsDetails = true))
  }

  @Test fun aDismissalLastsUntilTheNextRollover() {
    fun at(time: String) = Instant.parse(time).toEpochMilli()
    val feedback = RecommendationFeedback(dismissed = mapOf("early" to AppleDate.ofEpochMillis(at("2026-12-18T05:30:00Z"))))
    // 18 hours end at 23:30, but the evening runs until 5.
    assertEquals(setOf("early"), feedback.activeDismissals(at("2026-12-19T04:59:00Z"), zone))
    assertEquals(emptySet<String>(), feedback.activeDismissals(at("2026-12-19T05:00:00Z"), zone))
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
    assertEquals(listOf("movie|tide|2020"), shelves.category(HomeCategoryKind.ENGLISH_MOVIES, pinned = true))
    assertEquals("movie|tide|2020", shelves.hero(evening))
  }

  @Test fun heroRules() {
    // A classic may headline too.
    val good = record("Good", rating = 7.0, year = 1960)
    val rejected = listOf(
      record("No backdrop", rating = 9.0, backdrop = false),
      record("Weak", rating = 6.9),
      record("Soft", rating = 9.0, files = listOf("Sam English Movies" to "Soft.480p.mkv")),
      record("Unsharp", rating = 9.0, files = listOf("Sam English Movies" to "Unsharp.mkv")),
      record("Seen", rating = 9.0),
      record("Unmatched", rating = null),
    )
    val personal = EntertainmentPersonalData(watched = setOf("movie|seen|2020"))
    // The filters may be off; the hero rules hold anyway.
    val shelves = shelves(rejected + good, personal, HomeFilters(false, false))
    repeat(20) { assertEquals("movie|good|1960", shelves.hero(evening.copy(seed = it.toLong()))) }
    assertNull(shelves(rejected, personal, HomeFilters(false, false)).hero(evening))
    val dismissed = evening.copy(dismissed = setOf("movie|good|1960"))
    assertNull(shelves.hero(dismissed))
  }

  @Test fun theRolloverFollowsTheWallClockAcrossDaylightSaving() {
    val london = ZoneId.of("Europe/London")
    fun at(time: String) = Instant.parse(time).toEpochMilli()
    // Clocks go forward at 1:00 UTC on 28 March 2027, and back at 1:00 UTC on 31 October.
    assertEquals(at("2027-03-28T04:00:00Z"), HomeShelves.nextRollover(at("2027-03-27T20:00:00Z"), london))
    assertEquals(at("2027-10-31T05:00:00Z"), HomeShelves.nextRollover(at("2027-10-30T20:00:00Z"), london))
    assertEquals("2027-03-27", HomeShelves.evening(at("2027-03-28T03:59:00Z"), london))
    assertEquals("2027-03-28", HomeShelves.evening(at("2027-03-28T04:00:00Z"), london))
    assertEquals("2027-10-30", HomeShelves.evening(at("2027-10-31T04:59:00Z"), london))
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
    // Out of the box only soft releases are hidden: classics stay.
    assertEquals(listOf("movie|old|1999", "movie|unknown|"), shelves(records).newOnServers().sorted())
    assertEquals(listOf("movie|unknown|"), shelves(records, filters = HomeFilters(hideBefore2000 = true)).newOnServers())
    assertEquals(3, shelves(records, filters = HomeFilters(false, false)).newOnServers().size)
  }

  @Test fun newestOnTheServersByFirstDiscovery() {
    val show = record("Old show", added = 1).let { it.copy(latestDiscovered = 9) }
    val records = listOf(show, record("Third", added = 3), record("Second", added = 2))
    // A new episode does not make an old show new.
    assertEquals(listOf("movie|third|2020", "movie|second|2020", "movie|old show|2020"), shelves(records).newOnServers())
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

  @Test fun franchisesRowFollowsNewOnYourServersUntilMovedOrHidden() {
    val rows = HomeLayout.defaults(listOf(HomeCategoryKind.TV_SERIES))
    // A viewer who ordered rows before the Franchises row existed gets it after its default neighbour.
    val old = HomeCategoryPreferences(order = listOf("tv-series", "topRated"))
    val ids = HomeLayout.arrange(rows, old).map { it.id }
    assertEquals(ids.indexOf("recent") + 1, ids.indexOf("franchises"))
    assertTrue(ids.indexOf("franchises") >= 0)
    val hidden = HomeLayout.settingShown(HomeCategoryPreferences(), HomeLayout.FRANCHISES, false)
    assertFalse(HomeLayout.isShown(hidden, HomeLayout.FRANCHISES))
    assertTrue(HomeLayout.isShown(HomeLayout.settingShown(hidden, HomeLayout.FRANCHISES, true), HomeLayout.FRANCHISES))
  }

  @Test fun rowsArrangeByPinThenOrderThenDefault() {
    val rows = HomeLayout.defaults(HomeCategoryKind.entries, hasTop250 = true)
    assertEquals(
      listOf(
        "continueWatching", "browse", "newEpisodes", "recommended", "recent", "franchises", "watchlist", "topRated",
        "lib-imdb-top-250", "latest", "collections", "english-movies", "anime", "other-languages", "tv-series",
        "documentaries", "kids-and-family", "hindi-movies", "korean-series",
      ),
      rows.map { it.id },
    )
    assertTrue(HomeLayout.defaults(emptyList()).none { it.id == HomeLayout.TOP_250 })
    // The Mac's category order and pins hold here: the ids are the same.
    val mac = HomeCategoryPreferences(order = listOf("tv-series", "english-movies"), pinned = setOf("anime"))
    val ids = HomeLayout.arrange(rows, mac).map { it.id }
    assertEquals("anime", ids.first())
    assertTrue(ids.indexOf("tv-series") < ids.indexOf("english-movies"))
    val hidden = HomeLayout.settingShown(HomeCategoryPreferences(hiddenSections = setOf("recent")), "recent", true)
    assertTrue(HomeLayout.isShown(hidden, "recent"))
    assertFalse(HomeLayout.isShown(HomeLayout.settingShown(hidden, "anime", false), "anime"))
  }

  @Test fun aWorldCategoryIsOffHomeUntilItIsPinned() {
    var choices = HomeCategoryPreferences()
    assertFalse(HomeLayout.isShown(choices, "hindi-movies"))
    assertFalse(HomeLayout.isShown(choices, "korean-series"))
    assertTrue(HomeLayout.isShown(choices, "other-languages"))
    choices = HomeLayout.settingShown(choices, "hindi-movies", true)
    assertEquals(setOf("hindi-movies"), choices.pinned)
    assertTrue(HomeLayout.isShown(choices, "hindi-movies"))
    assertFalse(HomeLayout.isShown(choices, "korean-series"))
    assertFalse(HomeLayout.isShown(HomeLayout.settingShown(choices, "hindi-movies", false), "hindi-movies"))
  }

  @Test fun aCategoryNeedsEightTitlesUnlessItIsPinned() {
    fun english(count: Int) = shelves((1..count).map { record("Film $it", added = it.toLong()) })
    assertTrue(english(7).category(HomeCategoryKind.ENGLISH_MOVIES).isEmpty())
    assertEquals(7, english(7).category(HomeCategoryKind.ENGLISH_MOVIES, pinned = true).size)
    assertEquals(8, english(8).category(HomeCategoryKind.ENGLISH_MOVIES).size)
    assertEquals(HomeShelves.ROW, english(40).category(HomeCategoryKind.ENGLISH_MOVIES).size)
  }

  @Test fun aCategoryListsWatchedTitlesLastAndTheBestFirst() {
    val shelves = shelves(
      listOf(record("Seen", rating = 9.5), record("Fair", rating = 6.0), record("Good", rating = 9.0)),
      EntertainmentPersonalData(watched = setOf("movie|seen|2020")),
    )
    assertEquals(
      listOf("movie|good|2020", "movie|fair|2020", "movie|seen|2020"),
      shelves.category(HomeCategoryKind.ENGLISH_MOVIES, pinned = true),
    )
  }

  @Test fun tilesPreferALeadOfTheirOwn() {
    val shelves = shelves(listOf(
      record("Best", rating = 9.0, genres = listOf("Family")).copy(hasPoster = true),
      record("Next", rating = 8.0, genres = listOf("Family")).copy(hasPoster = true),
      record("Bare", rating = 9.9),
    ))
    assertEquals(
      mapOf(HomeCategoryKind.ENGLISH_MOVIES to "movie|best|2020", HomeCategoryKind.KIDS_AND_FAMILY to "movie|next|2020"),
      shelves.leads(listOf(HomeCategoryKind.ENGLISH_MOVIES, HomeCategoryKind.KIDS_AND_FAMILY, HomeCategoryKind.ANIME)),
    )
  }

  @Test fun theTop250KeepsItsRowAndLatestFollowsTheReleaseDate() {
    val shelves = shelves(listOf(
      record("Classic", year = 1957, source = "IMDb Top 250").copy(latestReleaseDate = "1957-04-10"),
      record("Fresh", year = 2026).copy(latestReleaseDate = "2026-11-01"),
      record("Undated").copy(latestReleaseDate = null),
    ))
    assertEquals(listOf("movie|classic|1957"), shelves.top250())
    assertEquals(listOf("movie|fresh|2026", "movie|classic|1957"), shelves.latest())
  }
}
