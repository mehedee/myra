package com.mehedee.myra.tv.data

import androidx.paging.PagingSource
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.data.db.MetadataEntity
import com.mehedee.myra.tv.data.db.TitleEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
  fun onlyEpisodesAddedAfterFollowingAreNew() = runBlocking<Unit> {
    val show = "series|show|"
    suspend fun new() = com.mehedee.myra.tv.core.home.HomeRows.newEpisodeTitleIds(
      listOf(repository.title(show)!!.title), repository.personalData.first(),
    )
    repository.setFollowed(show, true)
    assertTrue(repository.title(show)!!.state.followed)
    assertTrue("what was there before is not new", new().isEmpty())
    server.publish("/m/", listOf("Dune.2021.mkv", "Show/Season 1/Show.S01E01.mkv", "Show/Season 1/Show.S01E02.mkv"))
    time += 1_000
    repository.scanNow(repository.sources.first().single().id)
    assertEquals(setOf(show), new())
    repository.episodesSeen(show)
    assertTrue(new().isEmpty())
    repository.setFollowed(show, false)
    assertTrue(repository.personalData.first().followed.isEmpty())
  }

  @Test
  fun playerStateKeepsWhatAnEditDoesNotTouch() = runBlocking<Unit> {
    repository.updatePlayerState { it.copy(markers = mapOf("dune|2021|||" to com.mehedee.myra.tv.core.SkipMarkers())) }
    repository.updatePlayerState { it.copy(autoplay = false) }
    assertEquals(setOf("dune|2021|||"), repository.skipMarkers().keys)
    assertEquals(false, repository.playerState().autoplay)
  }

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
  fun clearingContinueWatchingLeavesOtherHistoryAndMarks() = runBlocking<Unit> {
    val episode = file("Show/Season 1/Show.S01E01.mkv")
    val gone = server.url("/elsewhere/Old.2001.mkv")
    repository.saveProgress(file("Dune.2021.mkv"), 100.0, 1000.0)
    repository.saveProgress(gone, 100.0, 1000.0)
    repository.saveProgress(episode, 995.0, 1000.0)
    // Watched, and started again since: the Mac keeps that position too.
    repository.setWatched("movie|heat|1995", true)
    repository.saveProgress(file("Heat.1995.mkv"), 200.0, 1000.0)
    repository.saveProgress(file("Alien.1979.mkv"), 300.0, 1000.0)
    repository.toggleWatchlist("movie|dune|2021")
    val before = repository.personalData.first()
    val kept = library.db.history().get(listOf(episode, file("Heat.1995.mkv"))).toSet()

    time += 10
    assertEquals(setOf("movie|alien|1979"), repository.clearContinueWatching("movie|alien|1979"))
    assertEquals(listOf("Dune"), repository.continueWatching().first().map { it.title.name })
    assertEquals(time, repository.continueClearedAt("movie|alien|1979"))
    assertEquals(0, repository.continueClearedAt("movie|dune|2021"))

    time += 10
    assertEquals(setOf("movie|dune|2021"), repository.clearContinueWatching())
    assertTrue(repository.continueWatching().first().isEmpty())
    assertEquals(kept, library.db.history().all().toSet())
    assertEquals(before, repository.personalData.first())
    assertEquals(time, repository.continueClearedAt("movie|alien|1979"))
    assertEquals(4, repository.titleCount())

    // It returns when it is played again.
    time += 10
    repository.saveProgress(file("Dune.2021.mkv"), 50.0, 1000.0)
    assertEquals(listOf("Dune"), repository.continueWatching().first().map { it.title.name })
  }

  @Test
  fun onlyTitlesThatTmdbAnsweredCountAsUnmatched() = runBlocking<Unit> {
    assertTrue(repository.unmatchedTitles().isEmpty())
    library.db.metadata().put(MetadataEntity("movie|dune|2021", cacheKey = "k", fetchedAt = time))
    assertEquals(setOf("movie|dune|2021"), repository.unmatchedTitles())
  }

  @Test
  fun trackChoicesAreKeptPerTitleAndKindAndStayOutOfTheExport() = runBlocking<Unit> {
    val show = "series|show|"
    assertTrue(repository.trackChoices(show).isEmpty())
    repository.saveTrackChoice(show, SavedTrackChoice(subtitle = false, language = "hi", codec = "Dolby Digital", channels = 6))
    repository.saveTrackChoice(show, SavedTrackChoice(subtitle = true, off = true))
    // A later pick of the same kind replaces the earlier one.
    repository.saveTrackChoice(show, SavedTrackChoice(subtitle = false, language = "en", label = "Main"))
    repository.saveTrackChoice("movie|dune|2021", SavedTrackChoice(subtitle = true, language = "en", forced = true))
    val saved = repository.trackChoices(show)
    assertEquals(listOf("en", null), saved.sortedBy { it.subtitle }.map { it.language })
    assertTrue(saved.single { it.subtitle }.off)
    assertEquals("Main", saved.single { !it.subtitle }.label)
    assertEquals(1, repository.trackChoices("movie|dune|2021").size)
    // Personal data and the export do not carry them.
    assertTrue("track_choices" !in String(repository.exportArchive()))
    repository.clearTrackChoices(show)
    assertTrue(repository.trackChoices(show).isEmpty())
    assertEquals(1, repository.trackChoices("movie|dune|2021").size)
  }

  @Test
  fun releaseLanguagesAreKeptPerFileAndStayOutOfTheExportAndTheGeneration() = runBlocking<Unit> {
    assertTrue(repository.releaseTracks().isEmpty())
    val generation = repository.catalogueGeneration()
    val dune = file("Dune.2021.mkv")
    repository.saveReleaseTracks(SavedReleaseTracks(dune, "movie|dune|2021", listOf("en", "hi", "en"), listOf("en")))
    repository.saveReleaseTracks(SavedReleaseTracks(file("Heat.1995.mkv"), "movie|heat|1995", listOf("en")))
    // A later play of the same file replaces what was stored for it.
    repository.saveReleaseTracks(SavedReleaseTracks(dune, "movie|dune|2021", listOf("hi", "en"), emptyList()))
    val saved = repository.releaseTracks().associateBy { it.url }
    assertEquals(listOf("hi", "en"), saved.getValue(dune).audio)
    assertTrue(saved.getValue(dune).subtitles.isEmpty())
    assertEquals(2, saved.size)
    assertEquals(generation, repository.catalogueGeneration())
    assertTrue("release_tracks" !in String(repository.exportArchive()))
  }

  @Test
  fun lastPlayedByTitleFollowsHistoryButNotTheGeneration() = runBlocking<Unit> {
    assertEquals(emptyMap<String, Long>(), repository.lastPlayedByTitle())
    val generation = repository.catalogueGeneration()
    repository.saveProgress(file("Dune.2021.mkv"), 100.0, 1000.0)
    time += 10
    repository.saveProgress(file("Heat.1995.mkv"), 200.0, 1000.0)
    assertEquals(setOf("movie|dune|2021", "movie|heat|1995"), repository.lastPlayedByTitle().keys)
    assertTrue(repository.lastPlayedByTitle().getValue("movie|heat|1995") > repository.lastPlayedByTitle().getValue("movie|dune|2021"))
    // The catalogue cannot see this change in the generation, so a launch asks for it.
    assertEquals(generation, repository.catalogueGeneration())
    library.db.history().clear()
    assertEquals(emptyMap<String, Long>(), repository.lastPlayedByTitle())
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
  fun batchesHoldTheSameTitlesAsOpeningEachOne() = runBlocking<Unit> {
    // One title with full TMDB details, one whose lookup failed, history on one file.
    library.db.metadata().put(
      MetadataEntity(
        titleId = "movie|dune|2021", providerId = 438631, title = "Dune", overview = "Spice.",
        posterPath = "/p.jpg", backdropPath = "/b.jpg", rating = 8.1, voteCount = 900, releaseDate = "2021-10-22",
        genres = "[\"Science Fiction\",\"Adventure\"]", language = "en", runtimeMinutes = 155,
        cast = "[{\"name\":\"Timothee\",\"role\":\"Paul\"}]", trailerUrl = "https://www.youtube.com/watch?v=abcdefghijk",
        seasonCounts = "{\"1\":1}", episodes = "{\"1|1\":{\"name\":\"Pilot\"}}",
        episodeReleaseDates = "{\"1|1\":\"2020-01-01\"}", cacheKey = "k", fetchedAt = 1,
      )
    )
    library.db.metadata().put(MetadataEntity(titleId = "movie|heat|1995", cacheKey = "k2", fetchedAt = 1, retryAt = 5))
    library.db.metadata().put(
      MetadataEntity(
        titleId = "series|show|", providerId = 7, title = "The Show", overview = "", rating = 7.0,
        episodeReleaseDates = "{\"1|1\":\"2020-02-02\",\"1|2\":\"2021-03-03\"}", cacheKey = "k3", fetchedAt = 1,
      )
    )
    repository.saveProgress(file("Dune.2021.mkv"), 100.0, 1000.0)

    val batched = ArrayList<com.mehedee.myra.tv.core.Title>()
    repository.forEachTitleBatch(2) { batched.addAll(it) }

    assertEquals(4, batched.size)
    for (title in batched) {
      val opened = repository.title(title.id)!!.title
      // The batch leaves out what the catalogue never reads.
      val expected = opened.copy(
        metadata = opened.metadata?.copy(
          credits = null, trailerUrl = null, seasonCounts = null, episodes = null,
          episodeReleaseDates = opened.metadata?.episodeReleaseDates.takeIf { opened.kind == Kind.SERIES },
        )
      )
      assertEquals(title.id, expected, title)
    }
    assertEquals(100.0, batched.first { it.id == "movie|dune|2021" }.versions.single().progressSeconds, 0.0)
  }

  @Test
  fun titleCountAndGenerationTrackTheCatalogue() = runBlocking<Unit> {
    assertEquals(4, repository.titleCount())
    val before = repository.catalogueGeneration()
    assertTrue(before > 0)
    repository.scanNow(library.db.sources().all().single().id)
    assertEquals(before, repository.catalogueGeneration())
    library.db.titles().upsert(listOf(TitleEntity("movie|new|2000", "New", "2000", "movie", "new", 0)))
    assertTrue(repository.catalogueGeneration() > before)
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

  @Test
  fun aResultFromBeforeAClearIsNeitherSavedNorFinished() = runBlocking<Unit> {
    val dune = "movie|dune|2021"
    val url = file("Dune.2021.mkv")
    val began = time
    time += 10
    repository.clearContinueWatching()
    assertEquals(false, repository.recordPlayback(dune, url, began, ended = true) { 100.0 to 1000.0 })
    assertEquals(null, repository.playbackPosition(url))
    assertEquals(false, repository.title(dune)!!.state.watched)
    // Nothing to save, and a run that began after.
    assertEquals(false, repository.recordPlayback(dune, url, time + 1, ended = false) { null })
    assertTrue(repository.recordPlayback(dune, url, time + 1, ended = false) { before -> assertEquals(null, before); 100.0 to 1000.0 })
    assertEquals(100.0 to 1000.0, repository.playbackPosition(url))
  }

  @Test
  fun aClearDuringASaveStillClears() = runBlocking<Unit> {
    val url = file("Dune.2021.mkv")
    var clear: kotlinx.coroutines.Job? = null
    repository.recordPlayback("movie|dune|2021", url, time, ended = false) {
      // The check has passed; the clear now has to wait for the write.
      clear = launch(kotlinx.coroutines.Dispatchers.IO) { repository.clearContinueWatching() }
      Thread.sleep(100)
      100.0 to 1000.0
    }
    clear!!.join()
    assertEquals(null, repository.playbackPosition(url))
  }

  @Test
  fun aCorrectedTitleStaysCleared() = runBlocking<Unit> {
    repository.saveProgress(file("Dune.2021.mkv"), 100.0, 1000.0)
    repository.clearContinueWatching("movie|dune|2021")
    val next = repository.correctMatch("movie|dune|2021", "Dune Part One", "2021", Kind.MOVIE)!!
    assertEquals(time, repository.continueClearedAt(next))
  }
}
