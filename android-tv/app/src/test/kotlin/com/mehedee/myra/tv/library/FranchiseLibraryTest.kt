@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.franchise.CollectionInfo
import com.mehedee.myra.tv.core.franchise.CollectionPart
import com.mehedee.myra.tv.core.franchise.FranchiseCatalogue
import com.mehedee.myra.tv.core.franchise.FranchiseDef
import com.mehedee.myra.tv.core.franchise.FranchiseDefKind
import com.mehedee.myra.tv.core.franchise.FranchiseEngine
import com.mehedee.myra.tv.core.franchise.FranchiseTitle
import com.mehedee.myra.tv.core.franchise.TitleState
import com.mehedee.myra.tv.ui.model.FranchiseKind
import com.mehedee.myra.tv.ui.model.FranchiseStatus
import java.io.File
import java.nio.file.Files
import java.time.DayOfWeek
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class FranchiseLibraryTest {
  private val folder: File = Files.createTempDirectory("franchise").toFile()

  private fun TestScope.library(data: FakeData): RepositoryLibrary {
    val dispatcher = StandardTestDispatcher(testScheduler)
    return RepositoryLibrary(
      data, File(folder, "home.json"), File(folder, "exports"),
      scope = backgroundScope, io = dispatcher, compute = dispatcher,
      clock = { 1_700_000_000_000 }, zone = { ZoneId.of("UTC") }, weekend = { setOf(DayOfWeek.FRIDAY) },
    )
  }

  private fun <T> TestScope.record(flow: Flow<T>): List<T> {
    val seen = ArrayList<T>()
    backgroundScope.launch(StandardTestDispatcher(testScheduler)) { flow.collect { seen.add(it) } }
    runCurrent()
    return seen
  }

  private fun TestScope.settle() {
    advanceTimeBy(1_000)
    runCurrent()
  }

  private val catalogue = FranchiseCatalogue(
    1,
    listOf(
      FranchiseDef("orbit", "Orbital Universe", FranchiseDefKind.UNIVERSE, collections = listOf(1), language = "en"),
      FranchiseDef("cops", "Harbour Cops", FranchiseDefKind.SERIES, collections = listOf(2), language = "hi"),
    ),
  )

  /** Four Orbital films (one on a missing part), two Harbour films. */
  private fun fixture(): Pair<FakeData, com.mehedee.myra.tv.core.franchise.FranchiseSet> {
    val orbit = listOf(movie("Orbit One", "2008"), movie("Orbit Two", "2010"), movie("Orbit Three", "2013"))
    val cops = listOf(movie("Cop One", "2011"), movie("Cop Two", "2014"))
    val all = orbit + cops
    val data = FakeData(all)
    fun title(t: com.mehedee.myra.tv.core.Title, provider: Int, collection: Int, language: String) = FranchiseTitle(
      t.id, false, provider, collection, runtimeMinutes = 120, language = language, title = t.name, year = t.year?.toInt(),
      releaseDate = "${t.year}-01-01", backdropPath = "/b$provider.jpg",
    )
    val titles = orbit.mapIndexed { i, t -> title(t, 10 + i, 1, "en") } + cops.mapIndexed { i, t -> title(t, 20 + i, 2, "hi") }
    val collections = mapOf(
      1 to CollectionInfo(1, "Orbit Collection", parts = listOf(
        CollectionPart(10, "Orbit One", "2008-01-01"), CollectionPart(15, "Orbit Missing", "2009-01-01"),
        CollectionPart(11, "Orbit Two", "2010-01-01"), CollectionPart(12, "Orbit Three", "2013-01-01"), CollectionPart(16, "Orbit Soon", "2030-01-01"),
      )),
    )
    val states = mapOf(
      orbit[0].id to TitleState(watched = true, progress = 1f, lastPlayed = 100),
      orbit[1].id to TitleState(progress = 0.4f, lastPlayed = 200),
      cops[0].id to TitleState(lastPlayed = null),
    )
    val set = FranchiseEngine.derive(catalogue, titles, collections, states, "2026-12-18")
    data.franchiseSet.value = set
    return data to set
  }

  @Test fun franchisesAreCardsOrderedByLastWatched() = runTest {
    val (data, _) = fixture()
    val cards = record(library(data).franchises())
    settle()
    val list = cards.last()
    assertEquals(listOf("orbit", "cops"), list.map { it.id })
    val orbit = list.first()
    assertEquals("Orbital Universe", orbit.name)
    assertEquals(FranchiseKind.UNIVERSE, orbit.kind)
    assertEquals("English", orbit.languageLabel)
    assertEquals(3, orbit.onServer)
    assertEquals(1, orbit.watched)
    // 5 entries: three on the servers, one missing, one upcoming.
    assertEquals(5, orbit.total)
    assertEquals("Orbit Two", orbit.nextLabel)
    assertEquals(data.library.value.values.first { it.name == "Orbit Two" }.id, orbit.nextTitleId)
    assertEquals("https://image.tmdb.org/t/p/w1280/b10.jpg", orbit.art.url)
    assertEquals("Hindi", list[1].languageLabel)
    assertEquals(FranchiseKind.SERIES, list[1].kind)
    assertEquals(0, list[1].watched)
  }

  @Test fun aFranchiseWithOneTitleIsNotListedAndNoLinkIsMade() = runTest {
    val data = FakeData(listOf(movie("Solo", "2000")))
    val title = FranchiseTitle("movie|solo|2000", false, 1, 2, runtimeMinutes = 100)
    data.franchiseSet.value = FranchiseEngine.derive(catalogue, listOf(title), emptyMap(), emptyMap(), "2026-12-18")
    val library = library(data)
    assertTrue(record(library.franchises()).last().isEmpty())
    assertTrue(record(library.titleFranchises("movie|solo|2000")).last().isEmpty())
  }

  @Test fun hidingStoresAPersonalSettingAndKeepsTheDetailPage() = runTest {
    val (data, _) = fixture()
    val library = library(data)
    val cards = record(library.franchises())
    settle()
    library.hideFranchise("orbit", true)
    settle()
    assertEquals(listOf("cops"), cards.last().map { it.id })
    assertEquals("orbit", data.settings["franchises.hidden"])
    // The page and the title links are still there for a hidden franchise.
    assertEquals("orbit", record(library.franchise("orbit")).last()!!.id)
    library.hideFranchise("cops", true)
    assertEquals("cops,orbit", data.settings["franchises.hidden"])
    library.hideFranchise("orbit", false)
    library.hideFranchise("cops", false)
    settle()
    assertNull(data.settings["franchises.hidden"])
    assertEquals(listOf("orbit", "cops"), cards.last().map { it.id })
    // A new library reads the saved setting.
    data.settings["franchises.hidden"] = "cops"
    val next = record(library(data).franchises())
    settle()
    assertEquals(listOf("orbit"), next.last().map { it.id })
  }

  @Test fun hiddenFranchisesListTheHiddenOnesUntilTheyAreShownAgain() = runTest {
    val (data, _) = fixture()
    val library = library(data)
    val hidden = record(library.hiddenFranchises())
    settle()
    assertTrue(hidden.last().isEmpty())
    library.hideFranchise("orbit", true)
    settle()
    assertEquals(listOf("orbit"), hidden.last().map { it.id })
    library.hideFranchise("orbit", false)
    settle()
    assertTrue(hidden.last().isEmpty())
  }

  @Test fun cardsCarryTheFirstAndLastYearOfTheirDatedEntries() = runTest {
    val (data, _) = fixture()
    val list = record(library(data).franchises())
    settle()
    val detail = record(library(data).franchise("orbit"))
    settle()
    val orbit = list.last().first { it.id == "orbit" }
    val years = detail.last()!!.entries.mapNotNull { it.year }
    assertEquals(years.min(), orbit.firstYear)
    assertEquals(years.max(), orbit.lastYear)
    assertEquals(orbit, detail.last()!!.card)
  }

  @Test fun customiseHomeOffersTheFranchisesRowOnlyWhenAFranchiseExists() = runTest {
    val (data, _) = fixture()
    val with = record(library(data).homeChoices())
    settle()
    assertTrue(with.last().categories.any { it.id == "franchises" })
    val none = FakeData(listOf(movie("A", "2000"), movie("B", "2001")))
    val without = record(library(none).homeChoices())
    settle()
    assertTrue(without.last().categories.none { it.id == "franchises" })
  }

  @Test fun detailHasEntriesInReleaseOrderWithStatesAndCards() = runTest {
    val (data, _) = fixture()
    val details = record(library(data).franchise("orbit"))
    settle()
    val detail = details.last()!!
    assertEquals(listOf("Orbit One", "Orbit Missing", "Orbit Two", "Orbit Three", "Orbit Soon"), detail.entries.map { it.title })
    assertEquals(listOf(1, 2, 3, 4, 5), detail.entries.map { it.position })
    assertEquals(
      listOf(FranchiseStatus.WATCHED, FranchiseStatus.NOT_ON_SERVERS, FranchiseStatus.IN_PROGRESS, FranchiseStatus.UNWATCHED, FranchiseStatus.UPCOMING),
      detail.entries.map { it.status },
    )
    assertEquals(0.4f, detail.entries[2].progress!!, 0.001f)
    assertNull(detail.entries[0].progress)
    assertTrue(detail.entries.all { it.storyPosition == null })
    assertFalse(detail.hasStoryOrder)
    // Titles on the servers have cards, missing ones do not.
    assertEquals(listOf(true, false, true, true, false), detail.entries.map { it.card != null })
    assertEquals("Orbit One", detail.entries[0].card!!.title)
    assertEquals("2008 \u2013 2013", detail.years)
    assertEquals(detail.card.id, "orbit")
    assertEquals(5, detail.total)
    assertNull(record(library(data).franchise("nope")).last())
  }

  @Test fun titleLinksCarryPositionAndTotal() = runTest {
    val (data, _) = fixture()
    val id = data.library.value.values.first { it.name == "Orbit Three" }.id
    val links = record(library(data).titleFranchises(id)).last()
    // The universe first; the collection's own series follows (hidden from lists, but linked).
    assertEquals(listOf("orbit", "c1"), links.map { it.franchiseId })
    assertEquals("Orbital Universe", links[0].name)
    assertEquals(4, links[0].position)
    assertEquals(5, links[0].total)
  }

  @Test fun theBackfillRunsOnlyWithATokenAndNothingPlayingAndPendingWorkFirst() = runTest {
    val data = FakeData(listOf(movie("A", "2001"), movie("B", "2002")))
    record(library(data).home())
    advanceTimeBy(40_000)
    runCurrent()
    // No token: neither lookups nor a backfill.
    assertTrue(data.backfills.isEmpty())
    data.token = true
    data.playing = true
    advanceTimeBy(40_000)
    runCurrent()
    assertTrue(data.backfills.isEmpty())
    data.playing = false
    data.backfillResult = 3
    advanceTimeBy(40_000)
    runCurrent()
    assertTrue(data.backfills.isNotEmpty())
    assertTrue(data.backfills.all { it == 20 })
    // The lookups of new titles came first: the enrich step ran before every backfill step.
    assertTrue(data.enrichCalls.isNotEmpty())
  }

  @Test fun lookupsThatKeepFindingTitlesStillLeaveEveryFourthCycleToTheBackfill() = runTest {
    val data = FakeData(listOf(movie("A", "2001"), movie("B", "2002")))
    data.token = true
    data.enrichFound = 5
    record(library(data).home())
    // Eight cycles of ten seconds: the backfill gets the 4th and the 8th, because Home wants nothing more.
    advanceTimeBy(85_000)
    runCurrent()
    assertEquals(8, data.enrichCalls.size)
    assertEquals(2, data.backfills.size)
  }

  @Test fun theBackfillWaitsWhileHomeStillWantsTitlesLookedUp() = runTest {
    val data = FakeData(listOf(movie("A", "2001"), movie("B", "2002")))
    data.token = true
    data.enrichFound = 5
    data.wantedPending = true
    record(library(data).home())
    advanceTimeBy(85_000)
    runCurrent()
    assertTrue(data.enrichCalls.size >= 8)
    assertTrue(data.backfills.isEmpty())
    data.wantedPending = false
    advanceTimeBy(45_000)
    runCurrent()
    assertTrue(data.backfills.isNotEmpty())
  }

  @Test fun theTurnRuleIsPure() {
    assertTrue(backfillTurn(found = 0, cycle = 1, wantedPending = false))
    assertTrue(backfillTurn(found = 0, cycle = 2, wantedPending = true))
    assertFalse(backfillTurn(found = 3, cycle = 3, wantedPending = false))
    assertTrue(backfillTurn(found = 3, cycle = 4, wantedPending = false))
    assertFalse(backfillTurn(found = 3, cycle = 4, wantedPending = true))
    assertTrue(backfillTurn(found = 3, cycle = 8, wantedPending = false))
  }

  @Test fun afterTooManyRequestsNothingIsSentUntilTheEndAndTheBackfillDoesNotStartRightAfter() = runTest {
    val data = FakeData(listOf(movie("A", "2001"), movie("B", "2002")))
    data.token = true
    // The first lookup batch is answered with HTTP 429: the pause starts inside it.
    data.onEnrich = { if (data.pausedFor == 0L && data.enrichCalls.size == 1) data.pausedFor = 120_000 }
    record(library(data).home())
    advanceTimeBy(10_001)
    runCurrent()
    assertEquals(1, data.enrichCalls.size)
    // The cycle that met the 429 does not go on to the backfill.
    assertTrue(data.backfills.isEmpty())
    // While TMDB asks to wait, neither lookups nor the backfill are tried again.
    advanceTimeBy(100_000)
    runCurrent()
    assertEquals(1, data.enrichCalls.size)
    assertTrue(data.backfills.isEmpty())
    // The pause ends: work goes on.
    data.pausedFor = 0
    advanceTimeBy(150_000)
    runCurrent()
    assertTrue(data.enrichCalls.size > 1)
    assertTrue(data.backfills.isNotEmpty())
  }

  // The Home row shows no World title.

  private fun world(title: com.mehedee.myra.tv.core.Title, language: String) = title.copy(
    metadata = com.mehedee.myra.tv.core.Metadata(providerId = title.name.length, title = title.name, overview = "", language = language),
  )

  /** Franchises of Hindi and English films in the proportions that the Home rule looks at. */
  private fun worldFixture(watched: Set<String> = emptySet()): Pair<FakeData, com.mehedee.myra.tv.core.franchise.FranchiseSet> {
    // orbit: English, English, Hindi in the middle. cops: all Hindi. mix: one English, two Hindi. half: one each.
    val orbit = listOf(movie("Orbit One", "2008"), world(movie("Orbit Two", "2010"), "hi"), movie("Orbit Three", "2013"))
    val cops = listOf(world(movie("Cop One", "2011"), "hi"), world(movie("Cop Two", "2014"), "hi"))
    val mix = listOf(movie("Mix One", "2001"), world(movie("Mix Two", "2002"), "hi"), world(movie("Mix Three", "2003"), "hi"))
    val half = listOf(movie("Half One", "2005"), world(movie("Half Two", "2006"), "hi"))
    val all = orbit + cops + mix + half
    val data = FakeData(all)
    fun titles(list: List<com.mehedee.myra.tv.core.Title>, collection: Int, base: Int) = list.mapIndexed { i, t ->
      FranchiseTitle(
        t.id, false, base + i, collection, runtimeMinutes = 120, language = t.metadata?.language ?: "en", title = t.name,
        year = t.year?.toInt(), releaseDate = "${t.year}-01-01",
      )
    }
    val custom = FranchiseCatalogue(
      1,
      listOf(
        FranchiseDef("orbit", "Orbital", FranchiseDefKind.SERIES, collections = listOf(1)),
        FranchiseDef("cops", "Cops", FranchiseDefKind.SERIES, collections = listOf(2)),
        FranchiseDef("mix", "Mix", FranchiseDefKind.SERIES, collections = listOf(3)),
        FranchiseDef("half", "Half", FranchiseDefKind.SERIES, collections = listOf(4)),
      ),
    )
    val states = watched.associateWith { TitleState(watched = true, progress = 1f) }
    data.franchiseSet.value = FranchiseEngine.derive(
      custom, titles(orbit, 1, 10) + titles(cops, 2, 20) + titles(mix, 3, 30) + titles(half, 4, 40), emptyMap(), states, "2026-12-18",
    )
    return data to data.franchiseSet.value
  }

  @Test fun homeLeavesOutFranchisesThatAreMostlyWorldTitles() = runTest {
    val (data, _) = worldFixture()
    val library = library(data)
    val home = record(library.homeFranchises())
    val page = record(library.franchises())
    settle()
    // cops (all Hindi) and mix (two of three Hindi) stay off Home; half (one of two) stays.
    assertEquals(setOf("orbit", "half"), home.last().map { it.id }.toSet())
    // The Franchises page and the detail pages keep everything.
    assertEquals(setOf("orbit", "cops", "mix", "half"), page.last().map { it.id }.toSet())
    assertEquals(3, record(library.franchise("mix")).last()!!.entries.count { it.titleId != null })
    assertEquals(3, record(library.franchise("orbit")).last()!!.onServer)
  }

  @Test fun homeCountsAndPlaysTheNonWorldTitlesOnly() = runTest {
    val (data, _) = worldFixture()
    val library = library(data)
    val home = record(library.homeFranchises())
    settle()
    val orbit = home.last().first { it.id == "orbit" }
    // Orbit Two is Hindi: two titles count, and it is never next.
    assertEquals(2, orbit.onServer)
    assertEquals("Orbit One", orbit.nextLabel)
    val half = home.last().first { it.id == "half" }
    assertEquals(1, half.onServer)
    assertEquals("Half One", half.nextLabel)
  }

  @Test fun homeNextSkipsAWorldTitleThatComesNext() = runTest {
    val (data, _) = worldFixture(watched = setOf("movie|orbit one|2008"))
    val library = library(data)
    val home = record(library.homeFranchises())
    settle()
    val orbit = home.last().first { it.id == "orbit" }
    // The page's next is Orbit Two (Hindi); Home plays Orbit Three.
    assertEquals("Orbit Two", record(library.franchise("orbit")).last()!!.nextLabel)
    assertEquals("Orbit Three", orbit.nextLabel)
    assertEquals("movie|orbit three|2013", orbit.nextTitleId)
    assertEquals(1, orbit.watched)
  }

  @Test fun aFranchiseWithEveryNonWorldTitleWatchedStaysAndPlaysFromItsFirstNonWorldTitle() = runTest {
    val (data, _) = worldFixture(watched = setOf("movie|orbit one|2008", "movie|orbit three|2013"))
    val library = library(data)
    val home = record(library.homeFranchises())
    settle()
    val orbit = home.last().first { it.id == "orbit" }
    assertEquals(2, orbit.watched)
    assertEquals(2, orbit.onServer)
    assertNull(orbit.nextLabel)
    // Play starts it again, never at the Hindi title in between.
    assertEquals("movie|orbit one|2008", orbit.nextTitleId)
  }

  @Test fun hiddenFranchisesStayOffTheHomeRow() = runTest {
    val (data, _) = worldFixture()
    val library = library(data)
    val home = record(library.homeFranchises())
    settle()
    library.hideFranchise("orbit", true)
    settle()
    assertEquals(listOf("half"), home.last().map { it.id })
  }

  @Test fun theDeclinedFlagReachesTheDetailEntries() = runTest {
    val (data, _) = fixture()
    val orbit = data.library.value.values.first { it.name == "Orbit Two" }
    // Rebuild the set with the title declined, as the data layer would.
    val titles = data.library.value.values.map { t ->
      FranchiseTitle(
        t.id, false, t.name.hashCode(), if (t.name.startsWith("Orbit")) 1 else 2, runtimeMinutes = 120,
        title = t.name, year = t.year?.toInt(), releaseDate = "${t.year}-01-01",
      )
    }
    data.franchiseSet.value = FranchiseEngine.derive(
      catalogue, titles, emptyMap(), mapOf(orbit.id to TitleState(declined = true)), "2026-12-18",
    )
    val detail = record(library(data).franchise("orbit")).last()!!
    assertTrue(detail.entries.first { it.titleId == orbit.id }.declined)
    assertFalse(detail.entries.first { it.title == "Orbit One" }.declined)
    // The card and the page agree: neither offers the declined title as next.
    assertNotEquals("Orbit Two", detail.nextLabel)
    assertEquals(detail.nextTitleId, com.mehedee.myra.tv.ui.franchise.nextEntry(detail.entries)?.titleId)
  }

  @Test fun theBundledCatalogueIsTheDefault() = runTest {
    val data = FakeData()
    val library = library(data)
    assertEquals(emptyList<Any>(), record(library.franchises()).last())
    assertTrue(FranchiseCatalogue.bundled().franchises.isNotEmpty())
  }
}
