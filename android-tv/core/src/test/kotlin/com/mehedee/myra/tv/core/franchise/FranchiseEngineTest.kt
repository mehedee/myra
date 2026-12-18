package com.mehedee.myra.tv.core.franchise

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FranchiseEngineTest {
  private val catalogue = FranchiseCatalogue.bundled()
  private val today = "2026-12-18"

  private fun movie(
    tmdb: Int,
    title: String = "Film $tmdb",
    collection: Int? = null,
    keywords: Set<Int> = emptySet(),
    companies: Set<Int> = emptySet(),
    date: String? = "2010-01-01",
    minutes: Int? = 120,
    language: String? = "en",
  ) = FranchiseTitle(
    id = "movie|$tmdb", series = false, providerId = tmdb, collectionId = collection, collectionName = collection?.let { "Collection $it" },
    companyIds = companies, keywordIds = keywords, releaseDate = date, runtimeMinutes = minutes, language = language, title = title,
    year = date?.take(4)?.toIntOrNull(),
  )

  private fun show(tmdb: Int, title: String = "Show $tmdb") =
    FranchiseTitle("series|$tmdb", true, tmdb, title = title, releaseDate = "2021-01-01", language = "en")

  private fun derive(
    titles: List<FranchiseTitle>,
    collections: Map<Int, CollectionInfo> = emptyMap(),
    states: Map<String, TitleState> = emptyMap(),
    catalogue: FranchiseCatalogue = this.catalogue,
  ) = FranchiseEngine.derive(catalogue, titles, collections, states, today)

  private fun FranchiseSet.members(id: String) = get(id)!!.entries.mapNotNull { it.titleId }

  private fun part(id: Int, title: String, date: String?) = CollectionPart(id, title, date, "en")

  @Test
  fun aFilmCanBeInTwoFranchises() {
    // Deadpool & Wolverine: in the Deadpool collection, and an MCU film by keyword and company.
    val wolverine = movie(533535, "Deadpool & Wolverine", 448150, setOf(180547), setOf(420), "2024-07-24")
    val deadpool = movie(293660, "Deadpool", 448150, date = "2016-02-09")
    val ironMan = movie(1726, "Iron Man", 131292, setOf(180547), setOf(420), "2008-04-30")
    val set = derive(listOf(wolverine, deadpool, ironMan))
    assertEquals(setOf("movie|533535", "movie|1726"), set.members("mcu").toSet())
    assertEquals(setOf("movie|533535", "movie|293660"), set.members("deadpool").toSet())
    assertEquals(listOf("mcu", "deadpool"), set.links.getValue("movie|533535").map { it.franchiseId })
    // Deadpool is not an MCU film, and Iron Man is in the MCU only.
    assertEquals(listOf("deadpool"), set.links.getValue("movie|293660").map { it.franchiseId })
    assertEquals(listOf("mcu"), set.links["movie|1726"]?.map { it.franchiseId } ?: emptyList<String>())
  }

  @Test
  fun aFranchiseNeedsTwoTitlesOnTheServers() {
    val one = derive(listOf(movie(1, collection = 87359)))
    assertEquals(1, one.get("mission-impossible")!!.onServer)
    assertFalse(one.get("mission-impossible")!!.listed)
    assertTrue(one.listed.isEmpty())
    assertTrue(one.links.isEmpty())
    val two = derive(listOf(movie(1, collection = 87359), movie(2, collection = 87359)))
    assertTrue(two.get("mission-impossible")!!.listed)
    assertEquals(2, two.links.size)
  }

  @Test
  fun aCompanyAloneNeverJoinsAndAKeywordNeedsACompany() {
    val titles = listOf(
      movie(1, companies = setOf(420)),
      movie(2, keywords = setOf(180547)),
      movie(3, keywords = setOf(180547), companies = setOf(420)),
    )
    assertEquals(listOf("movie|3"), derive(titles).members("mcu"))
  }

  @Test
  fun aKeywordAloneJoinsOnlyWhereTheCatalogueSaysSo() {
    val lcu = derive(listOf(movie(1, keywords = setOf(352123)), movie(2, collection = 1539122))).members("lcu")
    assertEquals(setOf("movie|1", "movie|2"), lcu.toSet())
    // The conjuring keyword alone joins too; the DCEU keyword alone does not.
    assertEquals(listOf("movie|5"), derive(listOf(movie(5, keywords = setOf(323566)))).members("conjuring"))
    assertTrue(derive(listOf(movie(6, keywords = setOf(229266)))).members("dceu").isEmpty())
  }

  @Test
  fun dcIsSplitIntoItsShelves() {
    val titles = listOf(
      movie(1, "The Dark Knight", 263, date = "2008-07-16"),
      movie(2, "Batman Begins", 263, date = "2005-06-10"),
      movie(3, "Man of Steel", keywords = setOf(229266), companies = setOf(9993), date = "2013-06-12"),
      movie(4, "Wonder Woman", 468552, date = "2017-05-30"),
      movie(5, "Superman", 1540907, keywords = setOf(312528), companies = setOf(184898), date = "2025-07-09"),
      movie(6, "The Batman", 948485, date = "2022-03-01"),
      movie(7, "The Batman 2", 948485, date = "2028-10-01"),
    )
    val set = derive(titles)
    assertEquals(setOf("movie|1", "movie|2"), set.members("dark-knight").toSet())
    assertEquals(setOf("movie|3", "movie|4"), set.members("dceu").toSet())
    assertEquals(listOf("movie|5"), set.members("dcu"))
    assertEquals(setOf("movie|6", "movie|7"), set.members("the-batman").toSet())
    // The trilogy is in neither universe, and no one franchise holds all of DC.
    assertTrue(set.members("dceu").none { it in setOf("movie|1", "movie|2", "movie|6") })
    assertTrue(set.members("dcu").none { it in set.members("dceu") })
  }

  @Test
  fun remakesStaySeparate() {
    val titles = listOf(
      movie(1, "Drishyam", 787649, language = "ml"), movie(2, "Drishyam 2", 787649, language = "ml"),
      movie(3, "Drishyam", 1029834, language = "hi"), movie(4, "Drishyam 2", 1029834, language = "hi"),
    )
    val set = derive(titles)
    assertEquals(setOf("movie|1", "movie|2"), set.members("drishyam-ml").toSet())
    assertEquals(setOf("movie|3", "movie|4"), set.members("drishyam-hi").toSet())
    assertEquals("ml", set.get("drishyam-ml")!!.language)
    assertEquals("hi", set.get("drishyam-hi")!!.language)
    assertEquals(listOf("drishyam-ml"), set.links.getValue("movie|1").map { it.franchiseId })
  }

  @Test
  fun shortsAndSpecialsAreNotEntriesAndNotCounted() {
    val titles = listOf(
      movie(1, "Shrek", 2150, minutes = 90), movie(2, "Shrek 2", 2150, minutes = 93),
      movie(3, "Scared Shrekless", 2150, minutes = 25), movie(4, "Unknown length", 2150, minutes = null),
    )
    val set = derive(titles)
    val shrek = set.get("shrek")!!
    assertEquals(3, shrek.onServer)
    assertEquals(setOf("movie|1", "movie|2", "movie|4"), shrek.entries.mapNotNull { it.titleId }.toSet())
    assertTrue(set.links["movie|3"] == null)
  }

  @Test
  fun aSeriesJoinsOnlyWhenTheCatalogueListsIt() {
    val titles = listOf(
      show(84958, "Loki"), show(85271, "WandaVision"), show(99999, "The Boys"),
      movie(1726, "Iron Man", 131292, setOf(180547), setOf(420), "2008-04-30"),
    )
    val set = derive(titles)
    assertEquals(setOf("series|84958", "series|85271", "movie|1726"), set.members("mcu").toSet())
    assertTrue(set.links["series|99999"] == null)
    val loki = set.get("mcu")!!.entries.first { it.series && it.tmdbId == 84958 }
    assertTrue(loki.series)
  }

  @Test
  fun aTitleWithTheSameNameButAnotherIdNeverJoins() {
    // There is no name fallback: only a TMDB match counts. A series that shares a movie's id does not join either.
    val wrongSeries = show(1726, "Iron Man")
    val set = derive(listOf(wrongSeries, movie(1726, "Iron Man", 131292, setOf(180547), setOf(420)), movie(7, "Iron Man", date = "2008-01-01")))
    assertEquals(listOf("movie|1726"), set.members("mcu"))
  }

  @Test
  fun releaseOrderPositionsCountTheWholeFranchise() {
    val collection = CollectionInfo(
      87359, "Mission: Impossible Collection",
      parts = listOf(
        part(4, "Fallout", "2018-07-25"), part(1, "Mission: Impossible", "1996-05-22"), part(2, "Mission: Impossible 2", "2000-05-24"),
        part(3, "Ghost Protocol", "2011-12-07"), part(9, "Dead Reckoning", null),
      ),
    )
    val only = derive(listOf(movie(4, "Fallout", 87359, date = "2018-07-25"), movie(2, "Mission: Impossible 2", 87359, date = "2000-05-24")), mapOf(87359 to collection))
    val f = only.get("mission-impossible")!!
    assertEquals(listOf(1, 2, 3, 4, 5), f.entries.map { it.position })
    assertEquals(listOf("Mission: Impossible", "Mission: Impossible 2", "Ghost Protocol", "Fallout", "Dead Reckoning"), f.entries.map { it.title })
    // Fallout is #4 although only two of the five are on the servers; the link says so.
    val link = only.links.getValue("movie|4").single()
    assertEquals(4, link.position)
    assertEquals(5, link.total)
    // Nothing about the library changes the numbers: a third title on the servers keeps them.
    val more = derive(listOf(movie(4, "Fallout", 87359, date = "2018-07-25"), movie(2, "Mission: Impossible 2", 87359, date = "2000-05-24"), movie(1, "Mission: Impossible", 87359, date = "1996-05-22")), mapOf(87359 to collection))
    assertEquals(4, more.links.getValue("movie|4").single().position)
    assertEquals("1996 \u2013 2018", f.years)
  }

  @Test
  fun missingReleasedFilmsAreGreyAndFutureOnesAreUpcoming() {
    val collection = CollectionInfo(
      87359, "MI",
      parts = listOf(part(1, "One", "1996-05-22"), part(2, "Two", "2000-05-24"), part(3, "Three", "2006-05-05"), part(4, "Four", "2030-01-01"), part(5, "Five", null)),
    )
    val set = derive(listOf(movie(1, "One", 87359, date = "1996-05-22"), movie(2, "Two", 87359, date = "2000-05-24")), mapOf(87359 to collection))
    val statuses = set.get("mission-impossible")!!.entries.map { it.status }
    assertEquals(
      listOf(EntryStatus.UNWATCHED, EntryStatus.UNWATCHED, EntryStatus.NOT_ON_SERVERS, EntryStatus.UPCOMING, EntryStatus.UPCOMING), statuses,
    )
    // Missing and upcoming entries are not counted as on the servers.
    assertEquals(2, set.get("mission-impossible")!!.onServer)
  }

  @Test
  fun watchedCountsNextAndDeclined() {
    val titles = (1..4).map { movie(it, "Part $it", 87359, date = "201$it-01-01") }
    val states = mapOf(
      "movie|1" to TitleState(watched = true, progress = 1f, lastPlayed = 5),
      "movie|2" to TitleState(progress = 0.4f, lastPlayed = 9, declined = true),
      "movie|3" to TitleState(progress = 0.4f, lastPlayed = 7),
    )
    val f = derive(titles, states = states).get("mission-impossible")!!
    assertEquals(4, f.onServer)
    assertEquals(1, f.watched)
    // Part 2 was turned down, so part 3 (half way) is next.
    assertEquals("movie|3", f.nextTitleId)
    assertEquals("Part 3", f.nextTitle)
    assertEquals(9L, f.lastPlayed)
    assertEquals(
      listOf(EntryStatus.WATCHED, EntryStatus.IN_PROGRESS, EntryStatus.IN_PROGRESS, EntryStatus.UNWATCHED), f.entries.map { it.status },
    )
    val done = derive(titles, states = titles.associate { it.id to TitleState(watched = true, progress = 1f) }).get("mission-impossible")!!
    assertEquals(4, done.watched)
    assertNull(done.nextTitleId)
  }

  @Test
  fun aFilmInTwoFranchisesCountsAsWatchedInBoth() {
    val titles = listOf(
      movie(533535, "Deadpool & Wolverine", 448150, setOf(180547), setOf(420), "2024-07-24"),
      movie(293660, "Deadpool", 448150, date = "2016-02-09"),
      movie(1726, "Iron Man", 131292, setOf(180547), setOf(420), "2008-04-30"),
    )
    val set = derive(titles, states = mapOf("movie|533535" to TitleState(watched = true, progress = 1f)))
    assertEquals(1, set.get("mcu")!!.watched)
    assertEquals(1, set.get("deadpool")!!.watched)
  }

  @Test
  fun storyOrderPlacesTitlesAndPutsTheRestAtTheEnd() {
    val titles = listOf(
      movie(1726, "Iron Man", 131292, date = "2008-04-30", keywords = setOf(180547), companies = setOf(420)),
      movie(1771, "Captain America: The First Avenger", 131295, date = "2011-07-22"),
      movie(299537, "Captain Marvel", date = "2019-03-06", keywords = setOf(180547), companies = setOf(420)),
      movie(1000, "Late Film", date = "2030-01-01", collection = 86311),
    )
    val f = derive(titles).get("mcu")!!
    assertTrue(f.hasStoryOrder)
    // Release order: Iron Man, First Avenger, Captain Marvel, then the late one.
    // The catalogue's two series are entries too, not on the servers.
    assertEquals(
      listOf("Iron Man", "Captain America: The First Avenger", "Captain Marvel", "WandaVision", "Loki", "Late Film"),
      f.entries.map { it.title },
    )
    val story = f.entries.sortedBy { it.storyPosition }.map { it.title }
    assertEquals(listOf("Captain America: The First Avenger", "Captain Marvel", "Iron Man", "WandaVision", "Loki", "Late Film"), story)
    assertEquals(listOf(3, 1, 2, 4, 5, 6), f.entries.map { it.storyPosition })
  }

  @Test
  fun aFranchiseWithoutAStoryOrderHasNone() {
    val f = derive(listOf(movie(1, collection = 87359), movie(2, collection = 87359))).get("mission-impossible")!!
    assertFalse(f.hasStoryOrder)
    assertTrue(f.entries.all { it.storyPosition == null })
  }

  @Test
  fun aCollectionStoryStepKeepsReleaseOrderInside() {
    val titles = listOf(
      movie(1, "Fellowship", 119, date = "2001-12-19"), movie(2, "Two Towers", 119, date = "2002-12-18"),
      movie(3, "An Unexpected Journey", 121938, date = "2012-12-14"), movie(4, "Desolation", 121938, date = "2013-12-13"),
    )
    val f = derive(titles).get("middleearth")!!
    assertEquals(listOf("An Unexpected Journey", "Desolation", "Fellowship", "Two Towers"), f.entries.sortedBy { it.storyPosition }.map { it.title })
    assertEquals(listOf(1, 2, 3, 4), f.entries.map { it.position }.sorted())
    assertEquals(listOf("Fellowship", "Two Towers", "An Unexpected Journey", "Desolation"), f.entries.map { it.title })
  }

  @Test
  fun everyOtherCollectionWithTwoTitlesBecomesAFranchiseOfItsOwn() {
    val info = CollectionInfo(555, "Obscure Collection", backdropPath = "/b.jpg", posterPath = "/p.jpg")
    val set = derive(listOf(movie(1, collection = 555), movie(2, collection = 555), movie(3, collection = 556)), mapOf(555 to info))
    val f = set.get("c555")!!
    assertEquals("Obscure", f.name)
    assertFalse(f.universe)
    assertEquals("/b.jpg", f.backdropPath)
    assertNull(set.get("c556"))
  }

  @Test
  fun aSeriesThatAUniverseHoldsWholeIsNotListedOnItsOwn() {
    val titles = listOf(
      movie(10, "Thor", 131296, setOf(180547), setOf(420), "2011-05-06"),
      movie(11, "Thor 2", 131296, setOf(180547), setOf(420), "2013-11-08"),
      movie(12, "Iron Man", 131292, setOf(180547), setOf(420), "2008-04-30"),
    )
    val set = derive(titles)
    assertTrue(set.get("mcu")!!.listed)
    // Thor is automatic, fully in the MCU, so it is hidden from the list but still has links and an id.
    val thor = set.get("c131296")!!
    assertFalse(thor.listed)
    assertEquals(listOf("mcu", "c131296"), set.links.getValue("movie|10").map { it.franchiseId })
    // A universe with one title on the servers is not listed, so it hides nothing.
    val custom = FranchiseCatalogue(1, listOf(FranchiseDef("uni", "Uni", FranchiseDefKind.UNIVERSE, collections = listOf(131296), films = listOf(TitleRef(10, "Thor")), exclude = listOf(11))))
    val alone = derive(titles.take(2), catalogue = custom)
    assertFalse(alone.get("uni")!!.listed)
    assertTrue(alone.get("c131296")!!.listed)
  }

  @Test
  fun aSeriesWithTitlesOutsideTheUniverseStaysListed() {
    val titles = listOf(
      movie(533535, "Deadpool & Wolverine", 448150, setOf(180547), setOf(420), "2024-07-24"),
      movie(293660, "Deadpool", 448150, date = "2016-02-09"),
      movie(1726, "Iron Man", 131292, setOf(180547), setOf(420), "2008-04-30"),
      movie(1727, "Iron Man 2", 131292, setOf(180547), setOf(420), "2010-05-07"),
    )
    val set = derive(titles)
    assertTrue(set.get("deadpool")!!.listed)
    assertTrue(set.get("mcu")!!.listed)
    // The Iron Man collection is whole inside the MCU.
    assertFalse(set.get("c131292")!!.listed)
  }

  @Test
  fun primaryLinkIsAUniverseThenTheLargestSeries() {
    val titles = (1..3).map { movie(it, "Part $it", 87359, date = "200$it-01-01") } +
      listOf(movie(1, "Part 1", 87359, date = "2001-01-01"))
    val custom = FranchiseCatalogue(
      1,
      listOf(
        FranchiseDef("small", "Small", FranchiseDefKind.SERIES, collections = listOf(87359)),
        FranchiseDef("uni", "Uni", FranchiseDefKind.UNIVERSE, films = listOf(TitleRef(2, "Part 2"), TitleRef(3, "Part 3"))),
      ),
    )
    val set = derive(titles, catalogue = custom)
    assertEquals(listOf("uni", "small"), set.links.getValue("movie|2").map { it.franchiseId })
    assertEquals(listOf("small"), set.links.getValue("movie|1").map { it.franchiseId })
  }

  @Test
  fun excludeWinsOverEverything() {
    val custom = FranchiseCatalogue(
      1, listOf(FranchiseDef("x", "X", collections = listOf(7), films = listOf(TitleRef(2, "Two")), exclude = listOf(1, 2))),
    )
    val set = derive(listOf(movie(1, collection = 7), movie(2), movie(3, collection = 7)), catalogue = custom)
    assertEquals(listOf("movie|3"), set.members("x"))
  }

  @Test
  fun duplicatesOfTheSameFilmCountOnce() {
    val titles = listOf(movie(1, collection = 87359).copy(id = "movie|a"), movie(1, collection = 87359).copy(id = "movie|b"), movie(2, collection = 87359))
    assertEquals(2, derive(titles).get("mission-impossible")!!.onServer)
  }

  @Test
  fun collectionsWorthFetchingAndTitlesWhoseStateMatters() {
    val titles = listOf(
      movie(1, collection = 555), movie(2, collection = 555), movie(3, collection = 9999),
      movie(1726, collection = 131292, keywords = setOf(180547), companies = setOf(420)),
    )
    val wanted = FranchiseEngine.wantedCollections(catalogue, titles)
    // Two titles make 555 worth fetching; one MCU film makes every MCU collection worth it; a lone unknown one is not.
    assertTrue(555 in wanted)
    assertTrue(86311 in wanted)
    assertFalse(9999 in wanted)
    assertEquals(setOf("movie|1", "movie|2", "movie|1726"), FranchiseEngine.relevant(catalogue, titles))
  }

  @Test
  fun languageIsTheMostCommonAmongMembers() {
    val titles = listOf(movie(1, collection = 87359, language = "hi"), movie(2, collection = 87359, language = "hi"), movie(3, collection = 87359, language = "en"))
    assertEquals("hi", derive(titles).get("mission-impossible")!!.language)
    val fixed = FranchiseCatalogue(1, listOf(FranchiseDef("x", "X", language = "ko", collections = listOf(87359))))
    assertEquals("ko", derive(titles, catalogue = fixed).get("x")!!.language)
  }

  @Test
  fun progressOfFilmsAndSeries() {
    fun row(season: Int? = null, episode: Int? = null, seconds: Double?, duration: Double?) = PlayRow(season, episode, seconds, duration, 9)
    assertEquals(TitleState(false, null, false, null), FranchiseProgress.of(false, false, emptyList()))
    assertEquals(0.5f, FranchiseProgress.of(false, false, listOf(row(seconds = 50.0, duration = 100.0))).progress!!, 0.001f)
    // Barely started is not started.
    assertNull(FranchiseProgress.of(false, false, listOf(row(seconds = 3.0, duration = 100.0))).progress)
    assertTrue(FranchiseProgress.of(false, false, listOf(row(seconds = 95.0, duration = 100.0))).watched)
    assertTrue(FranchiseProgress.of(false, true, emptyList()).watched)
    val episodes = listOf(
      row(1, 1, 100.0, 100.0), row(1, 2, 100.0, 100.0), row(1, 2, 0.0, 100.0), row(1, 3, 50.0, 100.0), row(1, 4, null, null),
    )
    val partway = FranchiseProgress.of(true, false, episodes)
    assertFalse(partway.watched)
    assertEquals(2.5f / 4f, partway.progress!!, 0.001f)
    assertTrue(FranchiseProgress.of(true, false, episodes.take(2)).watched)
    assertTrue(FranchiseProgress.of(true, true, episodes).watched)
    assertEquals(9L, partway.lastPlayed)
  }

  @Test
  fun copiesOfOneFilmMergeTheirFactsAndShareOneEntry() {
    // Folder a has no collection facts yet (not backfilled); folder b has them. Both are the same film.
    val a = movie(1, "One", date = "1996-05-22").copy(id = "movie|a")
    val b = movie(1, "One", 87359, date = "1996-05-22").copy(id = "movie|b")
    val two = movie(2, "Two", 87359, date = "2000-05-24")
    val set = derive(listOf(a, b, two))
    val f = set.get("mission-impossible")!!
    assertEquals(2, f.onServer)
    val one = f.entries.first { it.tmdbId == 1 }
    // The first copy by id is the entry; the other is kept for links and state.
    assertEquals("movie|a", one.titleId)
    assertEquals(listOf("movie|b"), one.otherTitleIds)
    // Every local copy gets its links, the one without facts included.
    assertEquals(listOf("mission-impossible"), set.links.getValue("movie|a").map { it.franchiseId })
    assertEquals(listOf("mission-impossible"), set.links.getValue("movie|b").map { it.franchiseId })
    assertEquals(1, set.links.getValue("movie|a").single().position)
    assertEquals(1, set.links.getValue("movie|b").single().position)
  }

  @Test
  fun watchedAndProgressAreTheBestOfTheCopies() {
    val a = movie(1, "One", 87359, date = "1996-05-22").copy(id = "movie|a")
    val b = movie(1, "One", 87359, date = "1996-05-22").copy(id = "movie|b")
    val two = movie(2, "Two", 87359, date = "2000-05-24")
    // Watched on the copy that is not the entry.
    var f = derive(listOf(a, b, two), states = mapOf("movie|b" to TitleState(watched = true, progress = 1f, lastPlayed = 4)))
      .get("mission-impossible")!!
    assertEquals(EntryStatus.WATCHED, f.entries.first { it.tmdbId == 1 }.status)
    assertEquals(1, f.watched)
    assertEquals("movie|2", f.nextTitleId)
    assertEquals(4L, f.lastPlayed)
    // Part-way on one copy and further on the other: the further one counts.
    f = derive(
      listOf(a, b, two),
      states = mapOf("movie|a" to TitleState(progress = 0.2f), "movie|b" to TitleState(progress = 0.7f)),
    ).get("mission-impossible")!!
    assertEquals(0.7f, f.entries.first { it.tmdbId == 1 }.progress!!, 0.001f)
    assertEquals(EntryStatus.IN_PROGRESS, f.entries.first { it.tmdbId == 1 }.status)
  }

  @Test
  fun everyCopyOfAClaimedTitleHasItsStateRead() {
    val a = movie(1, "One", 87359).copy(id = "movie|a")
    val b = movie(1, "One").copy(id = "movie|b")
    val two = movie(2, "Two", 87359)
    assertEquals(setOf("movie|a", "movie|b", "movie|2"), FranchiseEngine.relevant(catalogue, listOf(a, b, two)))
    assertEquals(listOf(87359), FranchiseEngine.wantedCollections(catalogue, listOf(a, b, two)))
  }

  @Test
  fun collectionPartsThatAreExcludedShortsNeverReturnAsMissingEntries() {
    val collection = CollectionInfo(
      2150, "Shrek Collection",
      parts = listOf(
        part(1, "Shrek", "2001-05-18"), part(2, "Shrek 2", "2004-05-19"), part(3, "Scared Shrekless", "2010-10-28"),
        // A part with a known short runtime is left out even when the short is not on the servers.
        CollectionPart(4, "Shrek Short", "2007-12-01", "en", runtimeMinutes = 21),
        CollectionPart(5, "Shrek 3", "2007-05-18", "en", runtimeMinutes = 93),
      ),
    )
    val titles = listOf(
      movie(1, "Shrek", 2150, minutes = 90, date = "2001-05-18"), movie(2, "Shrek 2", 2150, minutes = 93, date = "2004-05-19"),
      movie(3, "Scared Shrekless", 2150, minutes = 25, date = "2010-10-28"),
    )
    val set = derive(titles, mapOf(2150 to collection))
    val shrek = set.get("shrek")!!
    // The on-server short is matched by TMDB id, so the part list does not add it back as "missing".
    assertEquals(listOf("Shrek", "Shrek 2", "Shrek 3"), shrek.entries.map { it.title })
    assertEquals(3, shrek.total)
    assertEquals(2, shrek.onServer)
    assertEquals(listOf(1, 2, 3), shrek.entries.map { it.position })
    assertEquals(EntryStatus.NOT_ON_SERVERS, shrek.entries.last().status)
    assertEquals(3, set.links.getValue("movie|1").single().total)
  }

  @Test
  fun aCatalogueFilmThatIsAShortOnTheServersIsNotAMissingEntryEither() {
    val custom = FranchiseCatalogue(
      1, listOf(FranchiseDef("x", "X", FranchiseDefKind.SERIES, films = listOf(TitleRef(1, "One"), TitleRef(2, "Two"), TitleRef(3, "Short")))),
    )
    val set = derive(listOf(movie(1, "One"), movie(2, "Two"), movie(3, "Short", minutes = 15)), catalogue = custom)
    assertEquals(listOf("One", "Two"), set.get("x")!!.entries.map { it.title })
  }

  @Test
  fun aKeptMembershipTakesNewPersonalStateWithoutRebuilding() {
    val titles = (1..3).map { movie(it, "Part $it", 87359, date = "200$it-01-01") }
    val membership = FranchiseEngine.membership(catalogue, titles, emptyMap())
    assertEquals(setOf("movie|1", "movie|2", "movie|3"), membership.relevant.keys)
    assertEquals(listOf(87359), membership.wantedCollections)
    val fresh = membership.apply(emptyMap(), today).get("mission-impossible")!!
    assertEquals("movie|1", fresh.nextTitleId)
    val later = membership.apply(
      mapOf("movie|1" to TitleState(watched = true, progress = 1f, lastPlayed = 3), "movie|2" to TitleState(declined = true)), today,
    ).get("mission-impossible")!!
    assertEquals(1, later.watched)
    assertEquals("movie|3", later.nextTitleId)
    // The same inputs through the one-step call give the same answer.
    assertEquals(
      later,
      FranchiseEngine.derive(
        catalogue, titles, emptyMap(),
        mapOf("movie|1" to TitleState(watched = true, progress = 1f, lastPlayed = 3), "movie|2" to TitleState(declined = true)), today,
      ).get("mission-impossible"),
    )
  }
}
