@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mehedee.myra.tv.library

import androidx.paging.PagingData
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import com.mehedee.myra.tv.core.*
import com.mehedee.myra.tv.core.home.AttentionKind
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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

/** Needs Attention and Insights over the real catalogue. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AttentionInsightsLibraryTest {
  private val folder: File = Files.createTempDirectory("pages").toFile()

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

  private fun matched(name: String, released: String?, poster: String? = "poster") =
    title(name).let { it.copy(metadata = it.metadata!!.copy(releaseDate = released, posterUrl = poster)) }

  @Test fun eachGroupListsItsTitlesByNameAndWaitingOnesAreNotCalledUnmatched() = runTest {
    val year = movie("Zulu").year!!
    val double = matched("Echo", "$year-01-01").let { it.copy(versions = it.versions + it.versions) }
    val asked = movie("Zulu").copy(metadata = null)
    val askedToo = movie("Alpha").copy(metadata = null)
    val waiting = movie("Mike").copy(metadata = null)
    val wrong = matched("Bravo", "1950-01-01")
    val bare = matched("Charlie", "$year-01-01", poster = null)
    val fine = matched("Delta", "$year-01-01")
    val data = FakeData(listOf(asked, askedToo, waiting, wrong, bare, fine, double)).apply { unmatched = setOf(asked.id, askedToo.id) }
    val attention = library(data).attention
    val summary = attention.summary().first()
    assertEquals(listOf(2, 1, 1, 1), AttentionKind.entries.map { summary.counts[it] })
    assertEquals(1, summary.waiting)
    fun ids(kind: AttentionKind) = loaded(attention.rows(kind)).map { it.card.id }
    assertEquals(listOf(askedToo.id, asked.id), ids(AttentionKind.UNMATCHED))
    assertEquals(listOf(wrong.id), ids(AttentionKind.WRONG_MATCH))
    assertEquals(listOf(bare.id), ids(AttentionKind.MISSING_POSTER))
    assertEquals(listOf(double.id), ids(AttentionKind.DUPLICATE))
  }

  @Test fun insightsJoinTheHistoryWithTitlesAndWatchedMarks() = runTest {
    val seen = title("Alpha")
    val marked = title("Bravo", runtime = 90)
    val data = FakeData(listOf(seen, marked)).apply {
      plays = listOf(PlaybackFact(seen.id, 9_000.0, 7_200.0, 1_700_000_000_000), PlaybackFact("movie|gone|", 100.0, 200.0, 1_700_000_000_000))
      this.data.value = EntertainmentPersonalData(watched = setOf(seen.id, marked.id))
    }
    val insights = library(data).insights
    val year = insights.insights(InsightsPeriod.THIS_YEAR).first()
    assertEquals(2.0, year.hoursWatched, .001)
    assertEquals(1, year.titlesFinished)
    assertEquals(1, year.currentStreakDays)
    assertEquals(3.5, insights.insights(InsightsPeriod.ALL_TIME).first().hoursWatched, .001)
    assertFalse(library(FakeData(listOf(seen))).insights.insights(InsightsPeriod.ALL_TIME).first().hasHistory)
  }

  @Test fun aClearedTitleLeavesTheLauncherAndItsRecordIsMadeAgain() = runTest {
    val started = title("Alpha").let { it.copy(versions = it.versions.map { v -> v.copy(progressSeconds = 100.0, duration = 6_000.0, lastPlayed = 1_000) }) }
    val data = FakeData(listOf(started)).apply { cleared = setOf(started.id) }
    val dispatcher = StandardTestDispatcher(testScheduler)
    val launcher = ArrayList<String>()
    val library = RepositoryLibrary(
      data, File(folder, "home.json"), File(folder, "exports"), scope = backgroundScope, io = dispatcher, compute = dispatcher,
      clock = { 1_700_000_000_000 }, zone = { ZoneId.of("UTC") }, removeFromLauncher = { launcher.add(it) },
    )
    library.attention.summary().first()
    assertEquals(1_000L, library.currentCatalogue!!.index.record(started.id)!!.lastPlayed)
    data.library.value = mapOf(started.id to started.copy(versions = started.versions.map { it.copy(progressSeconds = 0.0, duration = 0.0, lastPlayed = null) }))
    library.clearContinueWatching(started.id)
    assertEquals(listOf<String?>(started.id), data.clears)
    assertEquals(listOf(started.id), launcher)
    assertNull(library.currentCatalogue!!.index.record(started.id)!!.lastPlayed)
  }

  @Test fun aHiddenListReadsNothingAndKeepsItsPagesWhenNothingChanged() = runTest {
    val data = FakeData(listOf(movie("Alpha").copy(metadata = null))).apply { unmatched = setOf(movie("Alpha").id) }
    val library = library(data)
    val visible = MutableStateFlow(true)
    var lists = 0
    backgroundScope.launch(StandardTestDispatcher(testScheduler)) { library.attention.rows(AttentionKind.UNMATCHED, visible).collect { lists++ } }
    advanceTimeBy(1_000); runCurrent()
    assertEquals(1 to 1, data.unmatchedReads to lists)
    visible.value = false
    runCurrent()
    data.library.value += movie("Bravo").let { it.id to it }
    advanceTimeBy(120_000); runCurrent()
    assertEquals(2, library.currentCatalogue!!.index.count)
    assertEquals("nothing while another page covers it", 1, data.unmatchedReads)
    visible.value = true
    runCurrent()
    assertEquals("read again, and the same list stays", 2 to 1, data.unmatchedReads to lists)
  }

  @Test fun theStreakFollowsMidnightAndTheTimeZone() = runTest {
    val seen = title("Alpha")
    // 23:00 on 14 November 2023 in UTC; played the evening before.
    val start = 1_700_002_800_000L
    var zone = ZoneId.of("UTC")
    val data = FakeData(listOf(seen)).apply { plays = listOf(PlaybackFact(seen.id, 600.0, 7_200.0, start - 24 * 3_600_000)) }
    val dispatcher = StandardTestDispatcher(testScheduler)
    val library = RepositoryLibrary(
      data, File(folder, "home.json"), File(folder, "exports"), scope = backgroundScope, io = dispatcher, compute = dispatcher,
      clock = { start + testScheduler.currentTime }, zone = { zone },
    )
    val streaks = ArrayList<Int>()
    val watching = backgroundScope.launch(dispatcher) { library.insights.insights(InsightsPeriod.ALL_TIME).collect { streaks.add(it.currentStreakDays) } }
    advanceTimeBy(3_599_000); runCurrent()
    assertEquals(listOf(1), streaks)
    advanceTimeBy(2_000); runCurrent()
    assertEquals("the day before yesterday is no streak", listOf(1, 0), streaks)
    // It is still the 14th there.
    zone = ZoneId.of("America/New_York")
    advanceTimeBy(60_000); runCurrent()
    assertEquals(listOf(1, 0, 1), streaks)
    watching.cancel()
  }
}
