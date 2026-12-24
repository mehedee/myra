@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.ui.model.RefreshSchedule
import android.icu.util.Calendar
import android.icu.util.ULocale
import com.mehedee.myra.tv.core.AppleDate
import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.EpisodeInfo
import com.mehedee.myra.tv.core.RecommendationFeedback
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Metadata
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.data.ContinueWatching
import com.mehedee.myra.tv.data.TitleSummary
import com.mehedee.myra.tv.data.tmdb.BulkStep
import com.mehedee.myra.tv.ui.model.*
import com.mehedee.myra.tv.player.subtitles.SubtitleBackground
import com.mehedee.myra.tv.player.subtitles.SubtitleColor
import com.mehedee.myra.tv.player.subtitles.SubtitleEdge
import com.mehedee.myra.tv.player.subtitles.SubtitleSizeStep
import com.mehedee.myra.tv.player.subtitles.SubtitleStyle
import com.mehedee.myra.tv.player.subtitles.SystemCaptions
import com.mehedee.myra.tv.player.tracks.PreferredLanguages
import com.mehedee.myra.tv.core.recommend.RecommendationReaction
import com.mehedee.myra.tv.core.recommend.reacting
import java.io.File
import java.nio.file.Files
import java.time.DayOfWeek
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
class RepositoryLibraryTest {
  private val folder: File = Files.createTempDirectory("library").toFile()

  private fun TestScope.library(data: FakeData): RepositoryLibrary {
    val dispatcher = StandardTestDispatcher(testScheduler)
    return RepositoryLibrary(
      data, File(folder, "home.json"), File(folder, "exports"),
      scope = backgroundScope, io = dispatcher, compute = dispatcher,
      clock = { 1_700_000_000_000 }, zone = { ZoneId.of("UTC") }, weekend = { setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY) },
    )
  }

  private fun films(count: Int) = (1..count).map { movie("Film $it") }

  /** Collects in the background; the returned list grows as the flow emits. */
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

  private fun watching(title: Title) = ContinueWatching(
    TitleSummary(title.id, title.name, title.year, title.kind, null, null, 0),
    title.versions.first().id, title.versions.first().media.entry.name, null, null, 600.0, 6_000.0, 5,
  )

  @Test fun emptyLibraryHasNoHeroAndNoRows() = runTest {
    val feeds = record(library(FakeData()).home())
    settle()
    assertEquals(HomeFeed(null, emptyList()), feeds.last())
  }

  @Test fun homeRowsAndHeroFromTheLibrary() = runTest {
    val data = FakeData(films(5))
    val feeds = record(library(data).home())
    settle()
    var feed = feeds.last()
    assertEquals("Tonight's pick", feed.hero!!.eyebrow)
    assertEquals(listOf("tonight", "recommended", "recent"), feed.rows.take(3).map { it.id })
    assertEquals(5, feed.rows.first { it.id == "recent" }.items.size)
    assertTrue(feed.rows.none { it.id == "upnext" })

    val films = data.library.value.values.toList()
    data.watching.value = listOf(watching(films[2]), watching(films[3]))
    settle()
    feed = feeds.last()
    assertEquals("Continue watching", feed.hero!!.eyebrow)
    assertEquals(films[2].id, feed.hero!!.card.id)
    assertEquals(90, feed.hero!!.card.resume!!.remainingMinutes)
    assertEquals("upnext", feed.rows.first().id)
    assertEquals(listOf(films[3].id), feed.rows.first().items.map { it.id })
  }

  @Test fun savedHomeShowsBeforeTheIndexIsBuilt() = runTest {
    val data = FakeData(films(3))
    record(library(data).home())
    settle()
    assertTrue(File(folder, "home.json").exists())
    // The next launch, with an index that never finishes.
    val slow = object : LibraryData by data {
      override suspend fun forEachTitleBatch(block: suspend (List<Title>) -> Unit) = kotlinx.coroutines.awaitCancellation()
    }
    val dispatcher = StandardTestDispatcher(testScheduler)
    val next = RepositoryLibrary(
      slow, File(folder, "home.json"), folder, scope = backgroundScope, io = dispatcher, compute = dispatcher,
      clock = { 1_700_000_000_000 }, zone = { ZoneId.of("UTC") },
    )
    val feeds = record(next.home())
    settle()
    assertEquals(3, feeds.last().rows.first { it.id == "recent" }.items.size)
    assertNotNull(feeds.last().hero)
  }

  @Test fun searchWaitsAndCancelsSupersededQueries() = runTest {
    val data = FakeData(listOf(movie("Winter Harbour"), movie("Summer Road")))
    val library = library(data)
    val first = ArrayList<List<TitleCard>>()
    val job = backgroundScope.launch(StandardTestDispatcher(testScheduler)) { library.search("winter").collect { first.add(it) } }
    advanceTimeBy(100)
    assertEquals(0, data.builds)
    job.cancel()
    val second = record(library.search("summer"))
    advanceTimeBy(149)
    runCurrent()
    assertTrue(second.isEmpty())
    settle()
    assertTrue(first.isEmpty())
    assertEquals(listOf("Summer Road"), second.last().map { it.title })
  }

  @Test fun weekendFollowsTheCalendar() {
    fun weekend(locale: String) = Calendar.getInstance(ULocale(locale)).weekData.let { weekendDays(it.weekendOnset, it.weekendCease) }
    assertEquals(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), weekend("en_US"))
    assertEquals(setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY), weekendDays(Calendar.FRIDAY, Calendar.SATURDAY))
    assertEquals(setOf(DayOfWeek.FRIDAY), weekendDays(Calendar.FRIDAY, Calendar.FRIDAY))
  }

  private fun show(): Title {
    val versions = listOf(
      version("Show/S01E01.mkv", 1, 1, 3_000.0, 3_000.0),
      version("Show/S01E03.mkv", 1, 3),
    )
    val metadata = Metadata(
      providerId = 1, title = "Show", overview = "",
      seasonCounts = mapOf("1" to 4),
      episodes = (1..4).associate { "1|$it" to EpisodeInfo("Part $it", 50, airDate = "2020-01-0$it") },
    )
    return Title("series|show|", "Show", null, Kind.SERIES, versions, metadata)
  }

  @Test fun seriesKeepsGapsAndNextEpisode() = runTest {
    val data = FakeData(listOf(show()))
    val library = library(data)
    val episodes = library.episodes("series|show|", 1).first()
    assertEquals(listOf(false, true, false, true), episodes.map { it.missing })
    assertNull(episodes[1].versionId)
    assertTrue(episodes[0].watched)
    assertEquals(listOf(SeasonInfo(1, 4, 1)), library.seasons("series|show|").first())
    val details = record(library.title("series|show|"))
    settle()
    // Episode 2 is missing. Play still offers episode 3; only automatic continuation stops at the gap.
    assertEquals("1|3", details.last()!!.nextEpisode!!.id)

    library.setWatched("series|show|", true, "1|3")
    assertEquals(3_000.0, data.saved.single().second, 0.0)
    library.setWatched("series|show|", false, "1|3")
    assertEquals(0.0, data.saved.last().second, 0.0)
  }

  @Test fun browseFacetsAndPick() = runTest {
    val data = FakeData(films(3) + show())
    val library = library(data)
    val facets = record(library.facets(TitleKind.Movie))
    settle()
    assertEquals(listOf("1080p"), facets.last()[Facet.Quality])
    assertEquals(listOf("2020"), facets.last()[Facet.Year])
    val picks = record(library.pick(null, setOf("movie|film 1|2020", "movie|film 2|2020", "series|show|")))
    settle()
    assertEquals("movie|film 3|2020", picks.last()!!.card.id)
    assertEquals(
      FixResult.Updated("movie|dune|", TitleKind.Movie),
      library.fixMatch("movie|film 1|2020", "Dune", null, TitleKind.Movie, null),
    )
    assertEquals(
      FixResult.Rejected("Enter a title."), library.fixMatch("movie|film 1|2020", " ", null, TitleKind.Movie, null),
    )
  }

  @Test fun setupServerRunsOnlyWhileCollected() = runTest {
    val data = FakeData()
    val library = library(data)
    val state = library.setupStates().first()
    runCurrent()
    assertEquals("http://192.168.1.9:4000/#123456", state.qrUrl)
    assertEquals(1, data.stopped)
  }

  @Test fun playerChoicesAreSaved() = runTest {
    val data = FakeData()
    library(data).savePlayerChoices(PlayerChoices(vlc = true, autoSwitch = false, subtitleSize = 4))
    val saved = library(data).playerPreferences()
    assertEquals("VLC", saved.defaultEngine.name)
    assertFalse(saved.autoSwitchToVlc)
    assertEquals("EXTRA_LARGE", saved.subtitleStyle.size.name)
  }

  @Test fun languagesDefaultToEnglishAndStayChanged() = runTest {
    val data = FakeData()
    assertEquals(PreferredLanguages("en", "en"), library(data).playerPreferences().languages)
    library(data).saveLanguagePreferences(PreferredLanguages(audio = null, subtitles = null))
    assertEquals("original", data.settings["player.audioLanguage"])
    assertEquals("off", data.settings["player.subtitleLanguage"])
    // A new start reads them back, and English stays the default for the one that was never saved.
    assertEquals(PreferredLanguages(null, null), library(data).playerPreferences().languages)
    library(data).saveLanguagePreferences(PreferredLanguages("hi", "en"))
    assertEquals(PreferredLanguages("hi", "en"), library(data).also { it.loadPlayerSettings() }.languagePreferences.value)
    data.settings.remove("player.audioLanguage")
    assertEquals(PreferredLanguages("en", "en"), library(data).playerPreferences().languages)
  }

  @Test fun theSubtitleStyleIsSavedAndReadBackByANewStart() = runTest {
    val data = FakeData()
    val style = SubtitleStyle(
      SubtitleSizeStep.LARGE, SubtitleColor.CYAN, SubtitleEdge.DROP_SHADOW, SubtitleBackground.HALF, 3,
    )
    val first = library(data)
    first.saveSubtitleStyle(style)
    assertEquals(style, first.subtitleStyle.value)
    val second = library(data)
    assertEquals("The flow starts with the default until it is loaded.", SubtitleStyle.DEFAULT, second.subtitleStyle.value)
    second.loadPlayerSettings()
    assertEquals(style, second.subtitleStyle.value)
    assertEquals(style, second.playerPreferences().subtitleStyle)
    assertEquals(SubtitleSizeStep.LARGE.ordinal, second.playerChoices().subtitleSize)
  }

  @Test fun theSizeInSettingsChangesOnlyTheSizeOfTheStyle() = runTest {
    val data = FakeData()
    val library = library(data)
    library.saveSubtitleStyle(SubtitleStyle(color = SubtitleColor.YELLOW, bottomOffset = 4))
    library.savePlayerChoices(PlayerChoices(subtitleSize = SubtitleSizeStep.EXTRA_SMALL.ordinal))
    assertEquals(
      SubtitleStyle(SubtitleSizeStep.EXTRA_SMALL, SubtitleColor.YELLOW, bottomOffset = 4), library.subtitleStyle.value,
    )
  }

  @Test fun theOldFourSizeSettingBecomesTheSameSizeAndKeepsTheSystemLook() = runTest {
    val data = FakeData()
    data.settings["player.subtitleSize"] = "2"
    val system = SystemCaptions(true, 0xFFFFFF00.toInt(), 0xFF000000.toInt(), 1, 1f)
    val dispatcher = StandardTestDispatcher(testScheduler)
    val library = RepositoryLibrary(
      data, File(folder, "home.json"), File(folder, "exports"), scope = backgroundScope, io = dispatcher,
      compute = dispatcher, systemCaptions = { system },
    )
    library.loadPlayerSettings()
    assertEquals(SubtitleSizeStep.LARGE, library.subtitleStyle.value.size)
    assertEquals(SubtitleColor.YELLOW, library.subtitleStyle.value.color)
    assertEquals(SubtitleBackground.MOST, library.subtitleStyle.value.background)
  }

  @Test fun withoutASavedStyleTheSystemCaptionSettingsStartIt() = runTest {
    val data = FakeData()
    val dispatcher = StandardTestDispatcher(testScheduler)
    fun start(system: SystemCaptions?) = RepositoryLibrary(
      data, File(folder, "home.json"), File(folder, "exports"), scope = backgroundScope, io = dispatcher,
      compute = dispatcher, systemCaptions = { system },
    )
    val on = start(SystemCaptions(true, 0xFFFFFFFF.toInt(), 0x00000000, 2, 1.3f))
    on.loadPlayerSettings()
    assertEquals(SubtitleStyle(SubtitleSizeStep.LARGE, SubtitleColor.WHITE, SubtitleEdge.DROP_SHADOW), on.subtitleStyle.value)
    // Once the user saves a style the system is not asked again.
    on.saveSubtitleStyle(SubtitleStyle(size = SubtitleSizeStep.SMALL))
    val again = start(SystemCaptions(true, 0xFFFFFFFF.toInt(), 0x00000000, 2, 1.3f))
    again.loadPlayerSettings()
    assertEquals(SubtitleSizeStep.SMALL, again.subtitleStyle.value.size)
  }

  @Test fun weekendSettingIsSavedAndOverridesTheCalendar() = runTest {
    val data = FakeData()
    assertEquals(WeekendChoice.AUTOMATIC, library(data).weekendChoice())
    library(data).saveWeekendChoice(WeekendChoice.SATURDAY_SUNDAY)
    assertEquals("SATURDAY_SUNDAY", data.settings["weekend"])
    assertEquals(WeekendChoice.SATURDAY_SUNDAY, library(data).weekendChoice())
  }

  @Test fun savedQualityDecidesWhatTheScreensPlay() = runTest {
    val film = Title("movie|dune|2021", "Dune", "2021", Kind.MOVIE, listOf(version("Dune.2160p.mkv"), version("Dune.1080p.mkv")))
    val data = FakeData(listOf(film))
    data.data.value = data.data.value.copy(titleQualities = mapOf(film.id to "1080p"))
    assertEquals(film.versions[1].id, library(data).versions(film.id).first().id)
    val details = record(library(data).title(film.id))
    settle()
    assertEquals(film.versions[1].id, details.last()!!.versions.first().id)
  }

  @Test fun homeRowsFollowTheSavedChoices() = runTest {
    val data = FakeData(films(10) + show())
    val library = library(data)
    val feeds = record(library.home())
    val choices = record(library.homeChoices())
    settle()
    fun ids() = feeds.last().rows.map { it.id }
    fun section(id: String) = choices.last().sections.first { it.id == id }
    fun row(id: String) = choices.last().categories.first { it.id == id }
    assertTrue(ids().containsAll(listOf("tonight", "browse", "recommended", "recent")))

    library.setHomeShown(row("recent"), false)
    library.setHomeShown(section("tonight"), false)
    library.setHomePinned("tv-series", true)
    settle()
    assertFalse("recent" in ids())
    assertFalse("tonight" in ids())
    assertEquals("tv-series", ids().first())
    assertTrue(row("tv-series").pinned)

    // A row moves past its neighbour, never past the pinned ones.
    val before = choices.last().categories.map { it.id }
    library.moveHomeChoice(row("recommended"), -1)
    settle()
    val after = choices.last().categories.map { it.id }
    assertEquals(before.indexOf("recommended") - 1, after.indexOf("recommended"))
    assertEquals("tv-series", after.first())

    // The next launch never shows rows saved under other choices.
    val slow = object : LibraryData by data {
      override suspend fun forEachTitleBatch(block: suspend (List<Title>) -> Unit) = kotlinx.coroutines.awaitCancellation()
    }
    val dispatcher = StandardTestDispatcher(testScheduler)
    fun restarted() = record(RepositoryLibrary(slow, File(folder, "home.json"), folder, scope = backgroundScope, io = dispatcher, compute = dispatcher).home())
    val same = restarted()
    settle()
    assertFalse("recent" in same.last().rows.map { it.id })
    library.resetHome()
    settle()
    assertTrue("recent" in ids())
    assertEquals(HomeCategoryPreferences(), data.data.value.homeCategories)
  }

  /** A matched film that may headline an evening. */
  private fun rated(name: String, rating: Double = 8.0, year: String = "2020", added: Long = 0, file: String = "$name.$year.1080p.mkv") =
    Title(
      "movie|${name.lowercase()}|$year", name, year, Kind.MOVIE, listOf(version(file).copy(firstDiscovered = added)),
      Metadata(
        providerId = (name.hashCode() and 0x7fffffff) + 1, title = name, overview = "", rating = rating, voteCount = 900, genres = listOf("Action"),
        releaseDate = "$year-01-01",
        backdropUrl = "https://image.tmdb.org/t/p/w1280/$name.jpg",
      ),
    )

  private fun FakeData.add(vararg titles: Title) {
    library.value = library.value + titles.associateBy { it.id }
  }

  @Test fun theHeroAndWhatIsBeingWatchedAreLookedUpFirstAndAtOnce() = runTest {
    val films = (1..30).map { movie("Film $it") }
    val data = FakeData(films).also { it.token = true }
    // Avatar is half watched, and is in no row: it is the hero.
    val avatar = movie("Avatar")
    data.add(avatar)
    data.watching.value = listOf(watching(avatar))
    val feeds = record(library(data).home())
    // Well inside the ten second pause of the slow loop.
    advanceTimeBy(2_000)
    runCurrent()
    assertEquals(avatar.id, feeds.last().hero!!.card.id)
    val first = data.enrichCalls.firstOrNull()
    assertNotNull("no lookup yet", first)
    assertEquals(avatar.id, first!!.second.first())
    // The slow loop's list starts with it too.
    advanceTimeBy(11_000)
    runCurrent()
    assertTrue(data.enrichCalls.any { it.second.first() == avatar.id && it.second.size > 1 })
  }

  @Test fun thePopularListsOfTmdbComeBeforeTheSingleLookupsAndTheOthersShareTheTime() = runTest {
    val data = FakeData(films(3)).also { it.token = true }
    data.bulkSteps += listOf(BulkStep.POPULAR, BulkStep.POPULAR, BulkStep.LANGUAGES, BulkStep.LANGUAGES)
    record(library(data).home())
    advanceTimeBy(2_000)
    runCurrent()
    // What Home shows is looked up at once.
    data.tmdbWork.clear()
    advanceTimeBy(24_000)
    runCurrent()
    assertEquals(listOf("bulk", "bulk", "bulk", "lookup", "bulk", "lookup"), data.tmdbWork)
  }

  @Test fun nothingIsLookedUpWithoutATokenOrWhilePlaying() = runTest {
    val data = FakeData(films(3))
    val avatar = movie("Avatar")
    data.add(avatar)
    data.watching.value = listOf(watching(avatar))
    record(library(data).home())
    advanceTimeBy(30_000)
    runCurrent()
    assertTrue(data.enrichCalls.isEmpty())
    assertTrue(data.tmdbWork.isEmpty())
    data.token = true
    data.playing = true
    advanceTimeBy(30_000)
    runCurrent()
    assertTrue(data.enrichCalls.isEmpty())
  }

  @Test fun aTitleWithoutABackdropShowsItsPosterInstead() {
    val summary = TitleSummary("movie|avatar|2009", "Avatar", "2009", Kind.MOVIE, "https://poster", null, 0)
    val card = card(summary, null, Marks(EntertainmentPersonalData(), emptyMap()), null)
    assertEquals("https://poster", card.backdrop.url)
    val withBackdrop = card(summary.copy(backdropUrl = "https://backdrop"), null, Marks(EntertainmentPersonalData(), emptyMap()), null)
    assertEquals("https://backdrop", withBackdrop.backdrop.url)
    assertNull(card(summary.copy(posterUrl = null), null, Marks(EntertainmentPersonalData(), emptyMap()), null).backdrop.url)
  }

  @Test fun theCardYearSkipsANumberThatBelongsToTheTitle() {
    val marks = Marks(EntertainmentPersonalData(), emptyMap())
    val summary = TitleSummary("movie|blade runner|2049", "Blade Runner", "2049", Kind.MOVIE, null, null, 0)
    assertNull(card(summary, null, marks, null).year)
    assertEquals(2020, card(summary.copy(year = "2020"), null, marks, null).year)
  }

  @Test fun theLanguageLabelComesFromTmdbThenFromAFolderThatIsNotADualAudioTag() = runTest {
    val dual = "The Fantastic Four First Steps (2025) 1080p [Dual Audio][Hindi 5.1+English 5.1].mkv"
    fun film(name: String, language: String?) = Title(
      "movie|${name.lowercase()}|2025", name, "2025", Kind.MOVIE, listOf(version("Hindi Movies/(2025) 1080p/$dual")),
      language?.let { Metadata(providerId = name.length, title = name, overview = "", rating = 8.0, voteCount = 900, language = it) },
    )
    val data = FakeData(listOf(film("Four", "en"), film("Five", null)))
    val feeds = record(library(data).home())
    settle()
    val cards = feeds.last().rows.flatMap { it.items }.associateBy { it.title }
    assertEquals("English", cards.getValue("Four").language)
    assertNull(cards["Five"]?.language)
  }

  @Test fun theHeroStaysForTheEveningUntilDismissed() = runTest {
    val data = FakeData(listOf(rated("Harbour", 7.2))).also { it.token = true }
    var now = 1_700_000_000_000 // 14 November 2023, 22:13 UTC
    val dispatcher = StandardTestDispatcher(testScheduler)
    fun library() = RepositoryLibrary(
      data, File(folder, "home.json"), folder, scope = backgroundScope, io = dispatcher, compute = dispatcher,
      clock = { now }, zone = { ZoneId.of("UTC") },
    )
    val feeds = record(library().home())
    settle()
    assertEquals("Harbour", feeds.last().hero!!.card.title)
    // Better titles arrive while indexing, and Myra starts again: the pick does not move.
    data.add(rated("Beacon", 9.0), rated("Cove", 8.8))
    advanceTimeBy(120_000)
    runCurrent()
    assertEquals("Harbour", feeds.last().hero!!.card.title)
    now += 6 * 3_600_000 // 04:13, the same evening
    val again = record(library().home())
    settle()
    assertEquals("Harbour", again.last().hero!!.card.title)

    data.data.value = data.data.value.copy(
      recommendationFeedback = RecommendationFeedback(dismissed = mapOf("movie|harbour|2020" to AppleDate.ofEpochMillis(now))),
    )
    settle()
    assertNotEquals("Harbour", again.last().hero!!.card.title)
    assertNotNull(again.last().hero)
  }

  /** Two releases of one film: what was said about the other one holds for the best one too. */
  @Test fun picksLeaveOutAFilmTurnedDownInAnyRelease() = runTest {
    fun release(id: String, file: String) = rated("Harbour", 9.0, file = file).let { it.copy(id = id) }
    val now = 1_700_000_000_000 // 14 November 2023, 22:13 UTC
    val data = FakeData(
      listOf(release("movie|harbour|2020", "Harbour.2020.1080p.mkv"), release("movie|harbour|old", "Harbour.2020.480p.mkv"), rated("Cove", 7.5)),
    )
    val dispatcher = StandardTestDispatcher(testScheduler)
    val library = RepositoryLibrary(
      data, File(folder, "home.json"), folder, scope = backgroundScope, io = dispatcher, compute = dispatcher,
      clock = { now }, zone = { ZoneId.of("UTC") },
    )
    val picks = record(library.pick(null, emptySet()))
    settle()
    assertEquals("movie|harbour|2020", picks.last()!!.card.id)
    val other = "movie|harbour|old"
    for (said in listOf(
      EntertainmentPersonalData(watched = setOf(other)),
      EntertainmentPersonalData(thumbs = mapOf(other to "down")),
      EntertainmentPersonalData(
        recommendationFeedback = RecommendationFeedback(dismissed = mapOf(other to AppleDate.ofEpochMillis(now))),
      ),
    )) {
      data.data.value = EntertainmentPersonalData()
      settle()
      assertEquals("movie|harbour|2020", picks.last()!!.card.id)
      data.data.value = said
      settle()
      assertEquals("movie|cove|2020", picks.last()!!.card.id)
    }
  }

  @Test fun aLibraryWithATokenWaitsForDetailsBeforeItPicks() = runTest {
    val data = FakeData(films(3)).also { it.token = true }
    val feeds = record(library(data).home())
    settle()
    assertNull(feeds.last().hero)
    assertTrue(data.settings.isEmpty())
  }

  @Test fun homeHidesSoftTitlesButKeepsClassicsUntilAsked() = runTest {
    val data = FakeData(listOf(rated("New"), rated("Old", year = "1980"), rated("Soft", file = "Soft.480p.mkv")))
    val library = library(data)
    val feeds = record(library.home())
    settle()
    fun row(id: String) = feeds.last().rows.first { it.id == id }.items.map { it.title }.sorted()
    assertEquals(HomeHiding(below720p = true, before2000 = false), library.homeHiding())
    assertEquals(listOf("New", "Old"), row("recent"))
    assertEquals(listOf("New", "Old"), row("topRated"))
    library.saveHomeHiding(HomeHiding(below720p = true, before2000 = true))
    settle()
    assertEquals(listOf("New"), row("recent"))
    // Movies and Search still list them.
    assertEquals(3, library.matching(library.currentCatalogue!!, TitleKind.Movie, BrowseFilter(), Marks(data.data.value, emptyMap())).size)
    library.saveHomeHiding(HomeHiding(below720p = false, before2000 = false))
    settle()
    assertEquals(3, row("recent").size)
    assertEquals("false", data.settings["home.hideOld"])
    assertEquals(HomeHiding(false, false), library(data).homeHiding())
  }

  @Test fun favouriteGenresComeFirstAtOnceAndAreKept() = runTest {
    val data = FakeData((10..69).map { rated("Film$it") })
    val library = library(data)
    val feeds = record(library.home())
    settle()
    assertEquals(emptySet<String>(), library.favouriteGenres())
    library.saveFavouriteGenres(setOf("Thriller", "Science Fiction"))
    library.saveHomeHiding(HomeHiding(below720p = false, before2000 = true))
    settle()
    assertEquals(setOf("Thriller", "Science Fiction"), library.favouriteGenres())
    assertEquals(setOf("Thriller", "Science Fiction"), library(data).favouriteGenres())
    assertTrue(feeds.last().rows.isNotEmpty())
    library.saveFavouriteGenres(emptySet())
    assertEquals(emptySet<String>(), library(data).favouriteGenres())
  }

  @Test fun aCardNamesAFavouriteGenreFirst() {
    assertEquals(listOf("Thriller", "Drama"), favouritesFirst(listOf("Drama", "Thriller"), setOf("Thriller")))
    assertEquals(listOf("Sci-Fi & Fantasy", "Drama"), favouritesFirst(listOf("Drama", "Sci-Fi & Fantasy"), setOf("Science Fiction")))
    assertEquals(listOf("Drama", "Thriller"), favouritesFirst(listOf("Drama", "Thriller"), emptySet()))
  }

  @Test fun aDiscoveryGenreRowsSeeAllIsFiltered() = runTest {
    val data = FakeData((10..69).map { rated("Film$it") })
    data.data.value = EntertainmentPersonalData(watched = setOf("movie|film10|2020"))
    val library = library(data)
    val feeds = record(library.home())
    settle()
    val rows = feeds.last().rows
    val genre = rows.first { it.id == "recommended:genre:action" }
    assertTrue(genre.items.all { it.match != null && it.reason != null })
    val request = genre.seeAll!!
    assertEquals(null, request.kind)
    assertEquals("Action", request.filter.rule.genre)
    assertEquals(BrowseSort.RECOMMENDED, request.filter.sort)
    val listed = library.matching(library.currentCatalogue!!, TitleKind.Movie, request.filter, Marks(data.data.value, emptyMap()))
    assertEquals(59, listed.size)
    // Its Customise Home switch brings the fixed row back.
    assertTrue(library.homeChoices().first().categories.any { it.id == "recommended-genres" })
  }

  @Test fun unwatchedOnlyLeavesOutAFinishedFilmAndOldSortsMigrate() = runTest {
    val done = movie("Done").let { it.copy(versions = listOf(it.versions.single().copy(progressSeconds = 950.0, duration = 1_000.0, lastPlayed = 1_000))) }
    val data = FakeData(listOf(done, movie("Fresh")))
    val library = library(data)
    record(library.home())
    settle()
    val listed = library.matching(library.currentCatalogue!!, TitleKind.Movie, BrowseFilter(unwatchedOnly = true), Marks(data.data.value, emptyMap()))
    assertEquals(listOf("movie|fresh|2020"), listed)
    data.settings["browse.sort.Movie"] = "YEAR"
    assertEquals(BrowseSort.RELEASE_DATE, library.browseSort(TitleKind.Movie))
    library.saveBrowseSort(TitleKind.Movie, BrowseSort.RUNTIME, reverse = true)
    assertEquals(BrowseSort.RUNTIME to true, library.browseSort(TitleKind.Movie) to library.browseReverse(TitleKind.Movie))
  }

  @Test fun onlyAFilmOrALastEpisodeWithoutAThumbIsAskedAbout() = runTest {
    val film = movie("End")
    val data = FakeData(listOf(film, show()))
    val library = library(data)
    assertEquals("movie|end|2020", library.thumbPrompt(film.id, film.versions.single().id)?.titleId)
    val series = show()
    assertNull(library.thumbPrompt(series.id, series.versions.first().id))
    assertEquals(series.id, library.thumbPrompt(series.id, series.versions.last().id)?.titleId)
    data.data.value = EntertainmentPersonalData(thumbs = mapOf(film.id to "up"))
    assertNull(library.thumbPrompt(film.id, film.versions.single().id))
  }

  @Test fun notTonightAndWatchedLeaveTopPicksSeeAll() = runTest {
    val data = FakeData((10..39).map { rated("Film$it") })
    data.data.value = EntertainmentPersonalData(watched = setOf("movie|film10|2020"))
    val library = library(data)
    val feeds = record(library.home())
    settle()
    val row = feeds.last().rows.first { it.id == "recommended" }
    val request = row.seeAll!!
    fun listed() = library.matching(library.currentCatalogue!!, TitleKind.Movie, request.filter, Marks(data.data.value, emptyMap()))
    // The hero is on screen already, so only the row leaves it out.
    val hero = feeds.last().hero!!.card.id
    assertEquals(row.items.map { it.id }, listed().filter { it != hero }.take(row.items.size))
    val turned = row.items.first().id
    data.data.value = data.data.value.copy(
      recommendationFeedback = RecommendationFeedback(dismissed = mapOf(turned to AppleDate.ofEpochMillis(1_700_000_000_000))),
    )
    settle()
    assertFalse(turned in listed())
    assertFalse("movie|film10|2020" in listed())
    // Clearing the filters keeps the page's own exclusions.
    assertTrue(request.filter.cleared().suggested)
  }

  @Test fun theMoviesPageIsRankedOncePerEveningAndLosesWhatWasTurnedDown() = runTest {
    val data = FakeData((10..69).map { rated("Film$it") })
    val library = library(data)
    record(library.home())
    val pages = record(library.discover(TitleKind.Movie))
    settle()
    val before = pages.last()
    assertEquals(60, before.picks.size)
    assertTrue(before.picks.all { it.match != null && it.reason != null })
    assertEquals("topPicks", before.rows.first().id)
    assertEquals(60, before.rows.first { it.id == "genres" }.categories.first().count)
    val gone = before.picks.first().id
    data.data.value = EntertainmentPersonalData(watched = setOf(gone), watchlist = setOf(before.picks[1].id))
    settle()
    val after = pages.last()
    // The rest keeps its order.
    assertEquals(before.picks.drop(1).map { it.id }, after.picks.map { it.id })
    assertTrue(after.picks.first().watchlisted)
    assertEquals(1, library.kindRankings)
    assertEquals(KindFeed(emptyList(), emptyList()), library.discover(TitleKind.Series).first())
  }

  @Test fun everySeeAllOfTheMoviesPageHoldsItsRow() = runTest {
    val data = FakeData((10..99).map { rated("Film$it") })
    data.data.value = EntertainmentPersonalData(watched = setOf("movie|film10|2020"))
    val library = library(data)
    record(library.home())
    val pages = record(library.discover(TitleKind.Movie))
    settle()
    val rows = pages.last().rows.filter { it.style == RowStyle.Poster }
    assertTrue(rows.size > 1)
    for (row in rows) {
      val listed = library.matching(library.currentCatalogue!!, TitleKind.Movie, row.seeAll!!.filter, Marks(data.data.value, emptyMap()))
      assertTrue(row.id, listed.containsAll(row.items.map { it.id }))
    }
  }

  @Test fun aBrowsePageIsRankedOnceForItsCountAndItsGrid() = runTest {
    val data = FakeData((10..19).map { rated("Film$it") })
    val library = library(data)
    record(library.home())
    settle()
    val filter = BrowseFilter(sort = BrowseSort.TMDB_RATING)
    val pages = record(library.browsePage(TitleKind.Movie, filter))
    settle()
    assertEquals(10, pages.last().options!!.shown)
    assertEquals(1, library.rankings)
    val titles = pages.last().titles
    // A rebuild with the same titles does not read the grid again, also for a page that comes back.
    data.library.value = LinkedHashMap(data.library.value + ("series|other|2020" to rated("Other").copy(id = "series|other|2020", kind = Kind.SERIES)))
    advanceTimeBy(60_000)
    settle()
    assertTrue(library.rankings > 1)
    assertSame(titles, pages.last().titles)
    assertSame(titles, library.browsePage(TitleKind.Movie, filter, titles).first().titles)
    // One more film is another list, with its own count.
    data.library.value = data.library.value + rated("Film20").let { it.id to it }
    advanceTimeBy(60_000)
    settle()
    assertNotSame(titles, pages.last().titles)
    assertEquals(11, pages.last().options!!.shown)
  }

  @Test fun aTitleHasOneMatchOnEveryPage() = runTest {
    val day = 86_400_000L
    var now = 1_700_000_000_000
    val data = FakeData((10..69).map {
      rated("Film$it", rating = 6.0 + it % 30 / 10.0, added = now - (it - 9) * 7 * day)
        .let { film -> if (it % 3 == 0) film.copy(metadata = film.metadata!!.copy(genres = listOf("Thriller"))) else film }
    })
    data.data.value = EntertainmentPersonalData(watched = setOf("movie|film10|2020"))
    val dispatcher = StandardTestDispatcher(testScheduler)
    fun library() = RepositoryLibrary(
      data, File(folder, "home.json"), folder, scope = backgroundScope, io = dispatcher, compute = dispatcher,
      clock = { now }, zone = { ZoneId.of("UTC") },
    )
    val library = library()
    val homes = record(library.home())
    val pages = record(library.discover(TitleKind.Movie))
    settle()
    suspend fun compare(at: String) {
      val home = homes.last().rows.flatMap { it.items }.filter { it.match != null }.associate { it.id to it.match }
      val movies = (pages.last().picks + pages.last().rows.flatMap { it.items }).associate { it.id to it.match }
      assertTrue(at, home.size > 5 && movies.size > 5)
      for ((id, match) in home + movies) assertEquals("$at $id", library.insight(id).first()!!.match, match)
      for (id in home.keys intersect movies.keys) assertEquals("$at $id", home[id], movies[id])
    }
    compare("at first")
    // The page keeps its order for the evening, and its numbers follow what the viewer said.
    data.data.value = data.data.value.copy(watched = data.data.value.watched + "movie|film12|2020", thumbs = mapOf("movie|film13|2020" to "love"))
    settle()
    compare("after a thumb")
    // Later the same evening nothing has changed in the library.
    now += 5 * 3_600_000
    compare("five hours later")
    // A favourite genre counts on every page, also on one that is open, and on the first one after a start.
    val thriller = "movie|film15|2020"
    val open = record(library.insight(thriller))
    settle()
    val before = open.last()!!.match!!
    library.saveFavouriteGenres(setOf("Thriller"))
    settle()
    compare("after a favourite")
    assertTrue(open.last()!!.match!! > before)
    val started = library()
    record(started.collections.shelf())
    settle()
    assertEquals(open.last()!!.match, started.insight(thriller).first { it?.match != null }!!.match)
  }

  /** The followed series is read from the database, so the held read stands for a slow ranking of a large library. */
  @Test fun whatIsTakenOffContinueWatchingLeavesHomeBeforeAnythingIsRanked() = runTest {
    val started = listOf("Harbour", "Cove", "Beacon").map { rated(it) }
    val series = movie("Show").copy(id = "series|show|2020", kind = Kind.SERIES)
    val data = FakeData(started + series + (10..39).map { rated("Film$it") }).also { it.token = true }
    data.data.value = EntertainmentPersonalData(followed = setOf(series.id))
    data.watching.value = started.map(::watching)
    val feeds = record(library(data).home())
    settle()
    fun hero() = feeds.last().hero?.card?.title
    fun upNext() = feeds.last().rows.firstOrNull { it.id == "upnext" }?.items.orEmpty().map { it.title }
    assertEquals("Harbour", hero())
    assertEquals(listOf("Cove", "Beacon"), upNext())
    data.titleGate = kotlinx.coroutines.CompletableDeferred()
    data.watching.value = started.drop(1).map(::watching)
    settle()
    assertEquals("Cove", hero())
    assertEquals(listOf("Beacon"), upNext())
    data.watching.value = emptyList()
    settle()
    val next = hero()
    assertNotNull(next)
    assertFalse(next in started.map { it.name })
    assertEquals("Tonight's pick", feeds.last().hero!!.eyebrow)
    assertNull(feeds.last().hero!!.card.resume)
    assertEquals(emptyList<String>(), upNext())
    // The ranking that follows keeps the new hero.
    data.titleGate!!.complete(Unit)
    settle()
    assertEquals(next, hero())
  }

  @Test fun otherRowsStepOverTheDiscoverySwitches() = runTest {
    val data = FakeData((10..39).map { rated("Film$it") })
    val library = library(data)
    record(library.home())
    settle()
    suspend fun rows() = library.homeChoices().first().categories
    val before = rows()
    val top = before.indexOfFirst { it.id == "recommended" }
    val switches = before.subList(top + 1, top + 4)
    assertTrue(switches.all { !it.pinnable && !it.canMoveUp && !it.canMoveDown })
    assertTrue(before[top].pinnable)
    val below = before[top + 4]
    assertTrue(below.canMoveUp)
    library.moveHomeChoice(below, -1)
    settle()
    val after = rows().map { it.id }
    assertEquals(after.indexOf(below.id) + 1, after.indexOf("recommended"))
    assertEquals(after.indexOf("recommended") + 1, after.indexOf("recommended-because"))
  }

  @Test fun browseSortsAndFiltersByLibrary() = runTest {
    val data = FakeData(listOf(rated("Alpha", 6.0, "2001", added = 3), rated("Bravo", 9.0, "2010", added = 1), rated("Charlie", 7.0, "2024", added = 2)))
    val library = library(data)
    record(library.home())
    settle()
    fun ids(filter: BrowseFilter) =
      library.matching(library.currentCatalogue!!, TitleKind.Movie, filter, Marks(data.data.value, emptyMap()))
        .map { library.currentCatalogue!!.index.record(it)!!.displayName }
    assertEquals(listOf("Alpha", "Charlie", "Bravo"), ids(BrowseFilter()))
    assertEquals(listOf("Bravo", "Charlie", "Alpha"), ids(BrowseFilter(sort = BrowseSort.TMDB_RATING)))
    assertEquals(listOf("Charlie", "Bravo", "Alpha"), ids(BrowseFilter(sort = BrowseSort.RELEASE_DATE)))
    assertEquals(listOf("Alpha", "Bravo", "Charlie"), ids(BrowseFilter(sort = BrowseSort.NAME)))
    assertEquals(3, ids(BrowseFilter(values = mapOf(Facet.Library to setOf("Living room"), Facet.Genre to setOf("Action")))).size)
    assertTrue(ids(BrowseFilter(values = mapOf(Facet.Library to setOf("Hindi")))).isEmpty())
    library.saveBrowseSort(TitleKind.Movie, BrowseSort.RELEASE_DATE)
    assertEquals(BrowseSort.RELEASE_DATE, library(data).browseSort(TitleKind.Movie))
    assertEquals(BrowseSort.RECENT, library(data).browseSort(TitleKind.Series))
  }

  @Test fun homeIsNotRebuiltDuringALookupBatchOrAFilm() = runTest {
    val data = FakeData(films(2))
    val library = library(data)
    record(library.home())
    settle()
    for (hold in listOf<(Boolean) -> Unit>({ data.lookups.value = it }, { data.playing = it })) {
      val before = data.builds
      hold(true)
      for (count in 3..5) {
        data.add(movie("Film $count ${data.builds}"))
        advanceTimeBy(60_000)
        runCurrent()
      }
      assertEquals(before, data.builds)
      hold(false)
      advanceTimeBy(60_000)
      runCurrent()
      assertEquals(before + 1, data.builds)
    }
  }

  @Test fun aFlatReleasePlaysBeforeA3DOne() = runTest {
    val film = Title("movie|tide|2020", "Tide", "2020", Kind.MOVIE, listOf(version("Tide.2020.2160p.3D.HSBS.mkv"), version("Tide.2020.1080p.mkv")))
    assertEquals(film.versions[1].id, library(FakeData(listOf(film))).versions(film.id).first().id)
  }

  @Test fun markWatchedSetsRatherThanToggles() = runTest {
    val data = FakeData(films(1))
    val library = library(data)
    val id = "movie|film 1|2020"
    launch { library.setWatched(id, true) }
    launch { library.setWatched(id, true) }
    settle()
    assertEquals(setOf(id), data.data.value.watched)
    library.setWatched(id, false)
    assertTrue(data.data.value.watched.isEmpty())
  }

  @Test fun markingAnEpisodePatchesTheCatalogueInPlace() = runTest {
    val data = FakeData(listOf(show()))
    val library = library(data)
    record(library.home())
    settle()
    val before = library.currentCatalogue!!
    library.setWatched("series|show|", true, "1|3")
    assertSame(before.index, library.currentCatalogue!!.index)
    assertNotSame(before, library.currentCatalogue)
    assertEquals(1, data.builds)
  }

  @Test fun rebuildGivesUpTheOldSearchKeysFirst() = runTest {
    val data = FakeData(films(3))
    var during: (() -> Unit)? = null
    val watched = object : LibraryData by data {
      override suspend fun forEachTitleBatch(block: suspend (List<Title>) -> Unit) {
        during?.invoke()
        data.forEachTitleBatch(block)
      }
    }
    val dispatcher = StandardTestDispatcher(testScheduler)
    val library = RepositoryLibrary(watched, File(folder, "home.json"), folder, scope = backgroundScope, io = dispatcher, compute = dispatcher)
    library.rebuild()
    val old = library.currentCatalogue!!
    var held = true
    during = { held = old.search != null }
    library.rebuild()
    assertFalse(held)
    assertNotNull(library.currentCatalogue!!.search)
  }

  @Test fun backgroundHoldsRebuildsAndCatchesUpOnce() = runTest {
    val data = FakeData(films(2))
    val library = library(data)
    record(library.home())
    settle()
    assertEquals(1, data.builds)
    library.setForeground(false)
    for (count in 3..5) {
      data.library.value = films(count).associateBy { it.id }
      advanceTimeBy(120_000)
      runCurrent()
    }
    assertEquals(1, data.builds)
    library.setForeground(true)
    advanceTimeBy(120_000)
    runCurrent()
    assertEquals(2, data.builds)
    assertEquals(5, library.currentCatalogue!!.index.count)
    // Nothing changed while away: nothing is rebuilt.
    library.setForeground(false)
    runCurrent()
    library.setForeground(true)
    advanceTimeBy(120_000)
    runCurrent()
    assertEquals(2, data.builds)
  }

  @Test fun exportsAreAtomicAndNeverOverwrite() = runTest {
    val library = library(FakeData())
    val first = File(library.export())
    val second = File(library.export())
    assertEquals("myra-export-2023-11-14-221320.json", first.name)
    assertEquals("myra-export-2023-11-14-221320-2.json", second.name)
    assertEquals("{}", second.readText())
    assertEquals(setOf(first.name, second.name), first.parentFile!!.list()!!.toSet())
  }

  private fun TestScope.timed(data: LibraryData, now: () -> Long): RepositoryLibrary {
    val dispatcher = StandardTestDispatcher(testScheduler)
    return RepositoryLibrary(
      data, File(folder, "home.json"), folder, scope = backgroundScope, io = dispatcher, compute = dispatcher,
      clock = now, zone = { ZoneId.of("UTC") },
    )
  }

  @Test fun theFirstBuildWaitsForTheFilmToEnd() = runTest {
    val data = FakeData(films(2)).also { it.playing = true }
    record(library(data).home())
    advanceTimeBy(60_000)
    runCurrent()
    assertEquals(0, data.builds)
    data.playing = false
    settle()
    assertEquals(1, data.builds)
  }

  @Test fun aRebuildStandsStillWhileSomethingPlays() = runTest {
    val data = FakeData(films(450))
    var read = 0
    val watched = object : LibraryData by data {
      override val isPlaying get() = data.playing
      override suspend fun awaitIdle() = data.awaitIdle()
      override suspend fun forEachTitleBatch(block: suspend (List<Title>) -> Unit) = data.forEachTitleBatch { batch ->
        block(batch)
        read++
        // A film starts after the first batch.
        if (read == 1) data.playing = true
      }
    }
    val library = timed(watched) { 1_700_000_000_000 }
    record(library.home())
    advanceTimeBy(60_000)
    runCurrent()
    assertEquals(1, read)
    assertNull(library.currentCatalogue)
    data.playing = false
    settle()
    assertEquals(3, read)
    assertEquals(450, library.currentCatalogue!!.index.count)
  }

  @Test fun homeShowsTheMacsCategoriesAsTilesAndRows() = runTest {
    val spanish = (1..8).map { n -> rated("Cine$n").let { it.copy(metadata = it.metadata!!.copy(language = "es")) } }
    val hindi = (1..9).map { n -> rated("Hind$n").let { it.copy(metadata = it.metadata!!.copy(language = "hi")) } }
    val data = FakeData((1..9).map { n -> rated("Film$n").let { it.copy(metadata = it.metadata!!.copy(language = "en")) } } + spanish + hindi + show())
    val library = library(data)
    val feeds = record(library.home())
    val choices = record(library.homeChoices())
    val chips = record(library.categories(TitleKind.Movie))
    settle()
    fun row(id: String) = feeds.last().rows.firstOrNull { it.id == id }
    // A tile from the first title on; a row from 8 on; no Hindi at all. The last tile is the whole library.
    assertEquals(
      listOf("english-movies" to 9, "other-languages" to 8, "tv-series" to 1, "all" to 27),
      row("browse")!!.categories.map { it.id to it.count },
    )
    assertEquals(9, row("english-movies")!!.items.size)
    assertEquals(8, row("other-languages")!!.items.size)
    assertNull(row("tv-series"))
    assertNull(row("hindi-movies"))
    // Movies offers every film category, Hindi too, and its page holds exactly the titles of the chip.
    assertEquals(
      listOf("english-movies" to 9, "hindi-movies" to 9, "other-languages" to 8), chips.last().map { it.id to it.count },
    )
    fun matching(filter: BrowseFilter) =
      library.matching(library.currentCatalogue!!, TitleKind.Movie, filter, Marks(data.data.value, emptyMap()))
    assertEquals(hindi.map { it.id }.toSet(), matching(BrowseFilter(values = mapOf(Facet.Category to setOf("Hindi Movies")))).toSet())
    assertEquals(8, matching(row("other-languages")!!.seeAll!!.filter).size)

    // The viewer may still put Hindi on Home.
    val choice = choices.last().categories.first { it.id == "hindi-movies" }
    assertEquals(9, choice.count)
    assertFalse(choice.shown)
    library.setHomeShown(choice, true)
    settle()
    assertEquals(9, row("hindi-movies")!!.items.size)
    assertTrue(row("browse")!!.categories.any { it.id == "hindi-movies" })
    // The other rows stay without it.
    assertTrue(row("recent")!!.items.none { it.title.startsWith("Hind") })
  }

  @Test fun sourcesAreReadAgainWhenTheScheduleSaysSo() = runTest {
    val now = 1_700_000_000_000L
    val day = 24 * 60 * 60_000L
    fun source(id: String, scan: Long?, problem: Long? = null) =
      com.mehedee.myra.tv.data.Source(id, id, "http://nas.invalid/$id/", scan, problem, null, 0, 0)
    val data = FakeData(films(2))
    data.sources.value = listOf(
      source("old", now - 2 * day), source("fresh", now - day / 2), source("never", null),
      // It failed an hour ago: asking again at once would not help.
      source("failed", now - 9 * day, problem = now - 60 * 60_000L), source("ancient", now - 8 * day),
    )
    val library = timed(data) { now }
    record(library.home())
    settle()
    assertTrue("Home comes first", data.refreshed.isEmpty())
    data.playing = true
    advanceTimeBy(2 * 60_000L)
    runCurrent()
    assertTrue("never beside a film", data.refreshed.isEmpty())
    data.playing = false
    advanceTimeBy(5_000)
    runCurrent()
    assertEquals(listOf("old", "never", "ancient"), data.refreshed)
    data.refreshed.clear()
    library.saveRefreshSchedule(RefreshSchedule.WEEKLY)
    advanceTimeBy(61 * 60_000L)
    runCurrent()
    assertEquals(listOf("never", "ancient"), data.refreshed)
    data.refreshed.clear()
    library.saveRefreshSchedule(RefreshSchedule.MANUAL)
    advanceTimeBy(61 * 60_000L)
    runCurrent()
    assertTrue(data.refreshed.isEmpty())
  }

  @Test fun playerChoicesAreTheOnesAnExportShares() = runTest {
    val data = FakeData()
    data.player = data.player.copy(autoplay = false, speed = 1.25f, markers = mapOf("k" to com.mehedee.myra.tv.core.SkipMarkers()))
    val library = library(data)
    val choices = library.playerChoices()
    assertFalse(choices.autoplayNext)
    assertEquals(1.25f, library.playerPreferences().speed)
    library.savePlayerChoices(choices.copy(autoplayNext = true, autoSkip = true, speed = 1.5f))
    assertTrue(data.player.autoplay && data.player.automaticSkipping)
    assertEquals(1.5f, data.player.speed)
    assertEquals("the skip times stay", setOf("k"), data.player.markers.keys)
  }

  @Test fun movingARowKeepsTheMacsOrder() = runTest {
    val data = FakeData(films(3))
    data.data.value = data.data.value.copy(
      homeCategories = HomeCategoryPreferences(order = listOf("english-movies", "anime"), hidden = setOf("anime")),
    )
    val library = library(data)
    val choices = record(library.homeChoices())
    record(library.home())
    settle()
    // Past the Watchlist, then past New on your servers: this library has no franchise and so no Franchises row.
    repeat(2) {
      library.moveHomeChoice(choices.last().categories.first { it.id == "topRated" }, -1)
      settle()
    }
    val saved = data.data.value.homeCategories!!
    assertEquals(listOf("english-movies", "anime"), saved.order.filter { it == "english-movies" || it == "anime" })
    assertTrue(choices.last().categories.none { it.id == "franchises" })
    assertTrue(saved.order.indexOf("topRated") < saved.order.indexOf("recent"))
    library.setHomeShown(choices.last().categories.first { it.id == "recent" }, false)
    assertEquals(setOf("recent"), data.data.value.homeCategories!!.hiddenSections)
    assertEquals(setOf("anime"), data.data.value.homeCategories!!.hidden)
  }

  private val evening = 1_700_000_000_000 // 14 November 2023, 22:13:20 UTC

  private fun long(name: String, minutes: Int?, file: String = "$name.2020.1080p.mkv", language: String = "en") =
    rated(name, file = file).let { it.copy(metadata = it.metadata!!.copy(runtimeMinutes = minutes, language = language)) }

  @Test fun theTonightLineIsPlannedApartFromHome() = runTest {
    val data = FakeData((10..15).map { long("Film$it", 100) })
    var arranged = 0
    val counted = object : LibraryData by data {
      override suspend fun appSetting(name: String) = data.appSetting(name).also { if (name == "home.hero") arranged++ }
    }
    val library = timed(counted) { evening }
    val feeds = record(library.home())
    val tonight = record(library.tonight())
    settle()
    val before = arranged to feeds.size
    assertTrue(arranged > 0)
    assertEquals(listOf(0 to 100, 100 to 200), tonight.last()!!.blocks.map { it.start to it.end })
    library.changeTonight { it.copy(shuffle = 3) }
    library.changeTonight { it.copy(finishBy = evening + 110 * 60_000) }
    settle()
    assertEquals(1, tonight.last()!!.blocks.size)
    assertEquals(before, arranged to feeds.size)
  }

  @Test fun theTonightLineMovesOnWithTheClockWithoutRankingAgain() = runTest {
    val data = FakeData((10..15).map { long("Film$it", 100) })
    val library = timed(data) { evening + testScheduler.currentTime }
    record(library.home())
    val tonight = record(library.tonight())
    settle()
    val first = tonight.last()!!
    val rankings = library.tonightRankings
    library.changeTonight { it.copy(finishBy = evening + 105 * 60_000) }
    settle()
    assertEquals(1, tonight.last()!!.blocks.size)
    val ranked = library.tonightRankings
    advanceTimeBy(3 * 60_000)
    runCurrent()
    assertEquals(first.now.plusMinutes(3).minute, tonight.last()!!.now.minute)
    assertEquals(1, tonight.last()!!.blocks.size)
    assertEquals(ranked, library.tonightRankings)
    assertEquals(1, rankings)
    // 100 minutes do not fit any more. The line says what would.
    advanceTimeBy(4 * 60_000)
    runCurrent()
    assertTrue(tonight.last()!!.blocks.isEmpty())
    assertEquals(100, tonight.last()!!.blocked!!.minutes)
    // Once the finish time has passed, the whole line is open again.
    advanceTimeBy(100 * 60_000)
    runCurrent()
    assertNull(tonight.last()!!.finish)
    assertEquals(2, tonight.last()!!.blocks.size)
  }

  @Test fun worldAnd3dOnlyTitlesAndUnknownLengthsAreNeverOnTheTonightLine() = runTest {
    val data = FakeData(listOf(
      long("Dangal", 40, language = "hi"), long("Depth", 40, file = "Depth.2020.1080p.3D.HSBS.mkv"), long("Riddle", null), long("Harbour", 90),
    ))
    // Half watched does not make a difference.
    data.watching.value = data.library.value.values.filter { it.name == "Dangal" || it.name == "Depth" }.map(::watching)
    val library = library(data)
    record(library.home())
    val tonight = record(library.tonight())
    settle()
    assertEquals(listOf("Harbour"), tonight.last()!!.blocks.map { it.card.title })
  }

  @Test fun notTonightLeavesTheLineAndWhatIsHalfWatchedStartsIt() = runTest {
    val data = FakeData((10..13).map { long("Film$it", 70) })
    val half = data.library.value.values.last()
    data.watching.value = listOf(watching(half))
    val library = library(data)
    record(library.home())
    val tonight = record(library.tonight())
    settle()
    val before = tonight.last()!!.blocks
    assertEquals(half.id, before.first().card.id)
    // What is left of it, as in the hero, not its whole length.
    assertEquals(90, before.first().minutes)
    assertTrue(before.first().resume)
    for (gone in listOf(before[1].card.id, half.id)) {
      data.data.value = data.data.value.reacting(RecommendationReaction.NOT_TONIGHT, gone, evening)
      settle()
      assertFalse(gone in tonight.last()!!.blocks.map { it.card.id })
    }
    assertEquals(2, tonight.last()!!.blocks.size)
  }

  @Test fun aMoodNarrowsTheTonightLine() = runTest {
    val data = FakeData((10..13).map { long("Film$it", 100) } + long("Short", 45))
    val library = library(data)
    record(library.home())
    val tonight = record(library.tonight())
    library.changeTonight { it.copy(mood = "short") }
    settle()
    assertEquals(listOf("Short"), tonight.last()!!.blocks.map { it.card.title })
    library.changeTonight { it.copy(list = true) }
    settle()
    assertTrue(tonight.last()!!.choice.list)
    assertEquals("short", tonight.last()!!.choice.mood)
  }

  /** The mood chips of 0.5.0 were a row style that no longer exists. */
  @Test fun aHomeSavedByTheLastVersionStillShows() {
    val file = File(folder, "home.json")
    file.writeText(
      """{"hero":"a","eyebrow":"Continue watching","choices":"x","evening":"2023-11-14","rows":[
        {"id":"moods","title":"Tonight's pick","style":"Moods","ids":[],"notes":{},"tiles":[]},
        {"id":"recent","title":"New","style":"Poster","ids":["b"],"notes":{},"tiles":[]}]}""",
    )
    val saved = HomeSnapshot.read(file)!!
    assertEquals(listOf("tonight" to RowStyle.Tonight, "recent" to RowStyle.Poster), saved.rows.map { it.id to it.style })
    file.writeText("""{"eyebrow":"","rows":[{"id":"x","title":"x","style":"Other","ids":[]}]}""")
    assertNull(HomeSnapshot.read(file))
  }

  @Test fun theHeroRollsOverAtFiveWhileHomeIsOpen() = runTest {
    val data = FakeData(listOf(rated("Harbour"))).also { it.token = true }
    var now = 1_700_024_340_000 // 15 November 2023, 04:59 UTC
    record(timed(data) { now }.home())
    settle()
    assertTrue(data.settings.getValue("home.hero").startsWith("2023-11-14\n"))
    now += 61_000
    advanceTimeBy(61_000)
    runCurrent()
    assertTrue(data.settings.getValue("home.hero").startsWith("2023-11-15\n"))
  }

  @Test fun aColdStartNeverShowsAnEarlierEveningsHero() = runTest {
    val data = FakeData(listOf(rated("Harbour"))).also { it.token = true }
    var now = 1_700_000_000_000 // 14 November 2023, 22:13 UTC
    record(timed(data) { now }.home())
    settle()
    val slow = object : LibraryData by data {
      override suspend fun forEachTitleBatch(block: suspend (List<Title>) -> Unit) = kotlinx.coroutines.awaitCancellation()
    }
    val same = record(timed(slow) { now }.home())
    settle()
    assertNotNull(same.last().hero)
    now += 8 * 3_600_000
    val next = record(timed(slow) { now }.home())
    settle()
    assertNull(next.last().hero)
    assertTrue(next.last().rows.isNotEmpty())
  }

  @Test fun theSavedHeroIsCheckedAgainOnEveryBuild() = runTest {
    val data = FakeData(listOf(rated("Harbour"))).also { it.token = true }
    val feeds = record(library(data).home())
    settle()
    assertEquals("Harbour", feeds.last().hero!!.card.title)
    // Its only release is now a 3D one.
    data.add(rated("Harbour", file = "Harbour.2020.1080p.3D.HSBS.mkv"))
    advanceTimeBy(120_000)
    runCurrent()
    assertNull(feeds.last().hero)
  }

  @Test fun theStandInHeroWithoutATokenIsStillAGoodOne() = runTest {
    val data = FakeData(
      listOf(
        movie("Flat"),
        rated("Deep", added = 5, file = "Deep.2020.1080p.SBS.mkv"),
        rated("Soft", added = 4, file = "Soft.480p.mkv"),
        movie("Spare"),
      ),
    )
    data.settings["home.hideLowQuality"] = "false"
    var now = 1_700_000_000_000
    val feeds = record(timed(data) { now }.home())
    settle()
    val first = feeds.last().hero!!.card.title
    assertTrue(first, first == "Flat" || first == "Spare")
    // "Not tonight" moves on, and the turned down title stays out until the morning.
    val dismissed = feeds.last().hero!!.card.id
    data.data.value = data.data.value.copy(
      recommendationFeedback = RecommendationFeedback(dismissed = mapOf(dismissed to AppleDate.ofEpochMillis(now))),
    )
    settle()
    assertNotEquals(dismissed, feeds.last().hero!!.card.id)
    assertTrue(feeds.last().hero!!.card.title in setOf("Flat", "Spare"))
  }
}
