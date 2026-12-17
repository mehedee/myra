package com.mehedee.myra.tv.data

import androidx.paging.PagingSource
import com.mehedee.myra.tv.core.Kind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LibraryTest {
  private var time = 1_000_000_000_000L
  private val server = FixtureServer()
  private val library = Library { time }
  private val repository = library.repository

  @Before
  fun scan() = runBlocking<Unit> {
    server.publish(
      "/m/",
      listOf("Dune.2021.mkv", "Heat.1995.mkv", "Alien.1979.mkv", "Show/Season 1/Show.S01E01.mkv"),
    )
    repository.scanNow(repository.addSource("M", server.url("/m/")).id)
  }

  @After
  fun close() {
    library.close()
    server.close()
  }

  private fun file(name: String) = server.url("/m/$name")

  @Test
  fun titlesArePagedAndSorted() = runBlocking<Unit> {
    val page = library.db.titles().byName(Kind.MOVIE.id)
      .load(PagingSource.LoadParams.Refresh(null, 2, false)) as PagingSource.LoadResult.Page
    assertEquals(listOf("Alien", "Dune"), page.data.map { it.name })
    assertEquals(4, repository.recentlyAdded(limit = 10).first().size)
  }

  @Test
  fun continueWatchingAndProgress() = runBlocking<Unit> {
    repository.saveProgress(file("Dune.2021.mkv"), 100.0, 1000.0)
    time += 10
    repository.saveProgress(file("Heat.1995.mkv"), 200.0, 1000.0)
    time += 10
    repository.saveProgress(file("Alien.1979.mkv"), 995.0, 1000.0)
    assertEquals(listOf("Heat", "Dune"), repository.continueWatching().first().map { it.title.name })
    repository.playbackEnded(file("Heat.1995.mkv"))
    assertEquals(listOf("Dune"), repository.continueWatching().first().map { it.title.name })
    assertTrue(repository.title("movie|heat|1995")!!.state.watched)
    assertEquals(100.0 to 1000.0, repository.playbackPosition(file("Dune.2021.mkv")))
  }

  @Test
  fun togglesRatingAndNotes() = runBlocking<Unit> {
    val id = "movie|dune|2021"
    repository.toggleWatchlist(id)
    repository.setRating(id, 9)
    repository.setNote(id, "  again  ")
    repository.react(id, Reaction.LIKE)
    val state = repository.title(id)!!.state
    assertEquals(TitleState(true, false, false, 5, "again", true, false, null), state)
    assertEquals(listOf("Dune"), repository.watchlist().first().map { it.name })
    repository.toggleWatchlist(id)
    repository.setRating(id, null)
    repository.setNote(id, " ")
    repository.react(id, Reaction.LIKE)
    assertEquals(TitleState(false, false, false, null, null, false, false, null), repository.title(id)!!.state)
  }

  @Test
  fun correctionMovesFilesAndPersonalData() = runBlocking<Unit> {
    repository.toggleWatchlist("movie|dune|2021")
    repository.correctMatch("movie|dune|2021", "Dune Part One", "2021", Kind.MOVIE)
    assertEquals(null, repository.title("movie|dune|2021"))
    val moved = repository.title("movie|dune part one|2021")!!
    assertTrue(moved.state.inWatchlist)
    assertEquals(1, moved.title.versions.size)
  }

  @Test
  fun batchesCoverEveryTitle() = runBlocking<Unit> {
    val seen = ArrayList<Int>()
    repository.forEachTitleBatch(3) { seen.add(it.size) }
    assertEquals(listOf(3, 1), seen)
  }

  @Test
  fun correctionWithoutAYearFollowsTheRegroupedId() = runBlocking<Unit> {
    server.publish("/y/", listOf("Heat.1995.1080p.mkv"))
    val source = repository.addSource("Y", server.url("/y/")).id
    server.publish("/m/", listOf("Dune.2021.mkv"))
    repository.scanNow(library.db.sources().all().first { it.name == "M" }.id)
    repository.scanNow(source)
    repository.toggleWatchlist("movie|heat|1995")
    repository.setNote("movie|heat|1995", "keep")

    repository.correctMatch("movie|heat|1995", "Heat", null, Kind.MOVIE)

    // The file name still supplies the year, so the data must not move to "movie|heat|".
    val data = PersonalStore(library.db).load()
    assertEquals(setOf("movie|heat|1995"), data.watchlist)
    assertEquals("keep", data.notes!!.getValue("movie|heat|1995"))
    assertTrue(repository.title("movie|heat|1995")!!.state.inWatchlist)
    assertTrue(repository.backupFiles().any { it.name.startsWith("personal-before-correction-") })
  }

  @Test
  fun correctionThatWouldSplitATitleChangesNothing() = runBlocking<Unit> {
    repository.correctMatch("movie|heat|1995", "Alien", "1979", Kind.MOVIE)
    repository.toggleWatchlist("movie|alien|1979")
    val before = PersonalStore(library.db).load()

    val result = runCatching { repository.correctMatch("movie|alien|1979", "Other", null, Kind.MOVIE) }

    assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    assertEquals(before, PersonalStore(library.db).load())
    assertEquals(2, repository.title("movie|alien|1979")!!.title.versions.size)
  }
}
