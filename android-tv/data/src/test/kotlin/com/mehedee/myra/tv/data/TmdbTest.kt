package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.data.tmdb.MetadataService
import com.mehedee.myra.tv.data.tmdb.TmdbException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TmdbTest {
  private var time = 1_000_000_000_000L
  private var status = 200
  /** A status, or 0 for no answer at all, for the requests whose path starts with the key. */
  private val broken = HashMap<String, Int>()
  private val requests = ArrayList<String>()
  private var movieDetails: String? = null
  private var onRequest: (String) -> Unit = {}
  private val tmdb = MockWebServer().apply {
    dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path!!
        requests.add(path)
        onRequest(path)
        assertEquals("Bearer read-token", request.getHeader("Authorization"))
        if (status != 200) return MockResponse().setResponseCode(status)
        broken.entries.firstOrNull { path.startsWith(it.key) }?.let {
          return if (it.value == 0) MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
          else MockResponse().setResponseCode(it.value)
        }
        val body = when {
          path.startsWith("/3/search/movie?query=Dune") ->
            """{"results":[{"id":1,"title":"Dune!","release_date":"2021-09-01"},{"id":2,"title":"Dune World","release_date":"2021-01-01"}]}"""
          path.startsWith("/3/movie/1") -> movieDetails ?:
            """{"id":1,"title":"Dune","overview":"Sand","poster_path":"/p.jpg","backdrop_path":"/b.jpg",
              "vote_average":7.8,"vote_count":10,"release_date":"2021-09-01","genres":[{"name":"Science Fiction"}],"runtime":155,
              "credits":{"cast":[{"name":"A","character":"Paul"}],"crew":[{"name":"D","job":"Director"}]},
              "videos":{"results":[{"key":"abcdefghijk","site":"YouTube","type":"Trailer","official":true}]}}"""
          path.startsWith("/3/search/movie") ->
            """{"results":[{"id":5,"title":"Heat","release_date":"1995-01-01"},{"id":6,"title":"Heat","release_date":"1995-02-01"}]}"""
          path.startsWith("/3/search/tv") -> """{"results":[{"id":9,"name":"Show"}]}"""
          path.startsWith("/3/tv/9/season/1") ->
            """{"episodes":[{"episode_number":1,"name":"Pilot","air_date":"2020-01-01","runtime":30}]}"""
          path.startsWith("/3/tv/9") -> """{"id":9,"name":"Show","seasons":[{"season_number":1,"episode_count":8}]}"""
          else -> return MockResponse().setResponseCode(404)
        }
        return MockResponse().setBody(body)
      }
    }
    start()
  }
  private val files = FixtureServer()
  private val library =
    Library(tmdb, OkHttpClient.Builder().readTimeout(500, TimeUnit.MILLISECONDS).build()) { time }
  private val repository = library.repository

  @After
  fun close() {
    library.close()
    files.close()
    tmdb.shutdown()
  }

  private suspend fun scan(vararg names: String) {
    files.publish("/m/", names.toList())
    repository.scanNow(repository.addSource("M", files.url("/m/")).id)
  }

  @Test
  fun noTokenMeansNoRequests() = runBlocking<Unit> {
    scan("Dune.2021.mkv")
    assertNull(repository.loadMetadata("movie|dune|2021"))
    assertEquals(0, repository.enrichPending())
    assertTrue(requests.isEmpty())
  }

  @Test
  fun matchesAndCaches() = runBlocking<Unit> {
    scan("Dune.2021.mkv")
    repository.setToken("read-token")
    val metadata = repository.loadMetadata("movie|dune|2021")!!
    assertEquals("https://image.tmdb.org/t/p/w342/p.jpg", metadata.posterUrl)
    assertEquals("https://image.tmdb.org/t/p/w1280/b.jpg", metadata.backdropUrl)
    assertEquals(listOf("D", "A"), metadata.credits!!.map { it.name })
    assertEquals("https://www.youtube.com/watch?v=abcdefghijk", metadata.trailerUrl)
    val count = requests.size
    assertEquals(metadata, repository.loadMetadata("movie|dune|2021"))
    assertEquals(metadata, repository.title("movie|dune|2021")!!.title.metadata)
    assertEquals(count, requests.size)
  }

  @Test
  fun ambiguousIsCachedUntilTheRetryTime() = runBlocking<Unit> {
    scan("Heat.1995.mkv")
    repository.setToken("read-token")
    assertEquals(0, repository.enrichPending())
    val count = requests.size
    assertEquals(0, repository.enrichPending())
    assertNull(repository.loadMetadata("movie|heat|1995"))
    assertEquals(count, requests.size)
    time += 8 * 86_400_000L
    repository.enrichPending()
    assertTrue(requests.size > count)
  }

  @Test
  fun badTokenStopsWithoutMarkingTitles() = runBlocking<Unit> {
    scan("Dune.2021.mkv", "Heat.1995.mkv")
    repository.setToken("read-token")
    status = 401
    assertEquals(0, repository.enrichPending())
    assertEquals(1, requests.size)
    assertEquals(2, library.db.titles().needingMetadata(time, 10).size)
    // Nothing asks by itself again with that token: not the queue, not an opened page, not the backfill.
    assertEquals(0, repository.enrichPending())
    assertNull(repository.loadMetadata("movie|dune|2021"))
    assertEquals(0, repository.backfillFranchises(com.mehedee.myra.tv.core.franchise.FranchiseCatalogue(1, emptyList())))
    assertEquals(1, requests.size)
    // What the viewer starts may try, and an answer opens the way again.
    val error = runCatching { repository.searchMatches("Dune", "2021", Kind.MOVIE) }.exceptionOrNull()
    assertTrue(error is TmdbException)
    assertEquals(2, requests.size)
    status = 200
    repository.setToken("read-token")
    assertEquals(1, repository.enrichPending())
  }

  @Test
  fun seriesGetEpisodes() = runBlocking<Unit> {
    scan("Show/Season 1/Show.S01E01.mkv")
    repository.setToken("read-token")
    assertEquals(1, repository.enrichPending())
    val metadata = repository.title("series|show|")!!.title.metadata!!
    assertEquals(mapOf("1" to 8), metadata.seasonCounts)
    assertEquals("Pilot", metadata.episodes!!.getValue("1|1").name)
  }

  @Test
  fun candidateSearchListsTitlesWithoutMatching() = runBlocking<Unit> {
    assertTrue(repository.searchMatches("Heat", null, Kind.MOVIE).isEmpty())
    assertTrue(requests.isEmpty())
    repository.setToken("read-token")
    val found = repository.searchMatches(" Heat ", "1995", Kind.MOVIE, limit = 1).single()
    assertEquals(MatchCandidate(5, "Heat", "1995", Kind.MOVIE, null), found)
    assertTrue(requests.single().startsWith("/3/search/movie?query=Heat&include_adult=false&primary_release_year=1995"))
    val dune = repository.searchMatches("Dune", null, Kind.MOVIE)
    assertEquals(listOf(1, 2), dune.map { it.providerId })
  }

  @Test
  fun homeTitlesAreLookedUpFirstAndNotDuringPlayback() = runBlocking<Unit> {
    scan("Dune.2021.mkv", "Heat.1995.mkv")
    repository.setToken("read-token")
    requests.clear()
    repository.playback.player(true)
    assertEquals(0, repository.enrichPending(1, listOf("movie|heat|1995")))
    assertTrue(requests.isEmpty())
    repository.playback.player(false)
    repository.enrichPending(1, listOf("movie|gone|2000", "movie|heat|1995"))
    assertTrue(requests.single().contains("query=Heat"))
    // Heat now waits for its retry, so the batch moves on.
    requests.clear()
    repository.enrichPending(1, listOf("movie|heat|1995"))
    assertTrue(requests.first().contains("query=Dune"))
  }

  @Test
  fun playbackStartingMidBatchStopsBeforeTheNextRequest() = runBlocking<Unit> {
    scan("Dune.2021.mkv", "Heat.1995.mkv")
    repository.setToken("read-token")
    requests.clear()
    // Playback starts while Dune's search is answered: its movie request and Heat must not follow.
    onRequest = { if (it.startsWith("/3/search/movie?query=Dune")) repository.playback.player(true) }
    assertEquals(0, repository.enrichPending(10, listOf("movie|dune|2021", "movie|heat|1995")))
    assertEquals(1, requests.size)
    // Nothing was stored, not even a failure time: both titles are still due.
    assertEquals(2, library.db.titles().needingMetadata(time, 10).size)
    repository.playback.player(false)
    onRequest = {}
    assertEquals(1, repository.enrichPending(10, listOf("movie|dune|2021")))
  }

  @Test
  fun playbackStartingBetweenSeasonRequestsStopsTheSeriesLookup() = runBlocking<Unit> {
    scan("Show/Season 1/Show.S01E01.mkv", "Show/Season 2/Show.S02E01.mkv")
    repository.setToken("read-token")
    requests.clear()
    onRequest = { if (it.startsWith("/3/tv/9/season/1")) repository.playback.player(true) }
    assertEquals(0, repository.enrichPending(10, listOf("series|show|")))
    assertTrue(requests.none { it.startsWith("/3/tv/9/season/2") })
    assertNull(library.db.metadata().get("series|show|"))
    assertEquals(1, library.db.titles().needingMetadata(time, 10).size)
  }

  @Test
  fun discoveryDetailsAreReadFromTheOneDetailsRequest() = runBlocking<Unit> {
    scan("Dune.2021.mkv")
    repository.setToken("read-token")
    movieDetails = """{"id":1,"title":"Dune","tagline":"","vote_average":7.8,
      "credits":{"cast":[{"id":22,"name":"B","character":"Chani","order":1},{"id":21,"name":"A","character":"Paul","order":0}],
        "crew":[{"id":30,"name":"D","job":"Director"},{"id":30,"name":"D","job":"Director"},{"id":31,"name":"W","job":"Writer"}]},
      "keywords":{"keywords":[{"id":5,"name":"desert"},{"id":5,"name":"desert"},{"id":6,"name":"spice"}]},
      "release_dates":{"results":[{"iso_3166_1":"GB","release_dates":[{"certification":"12A","type":3}]},
        {"iso_3166_1":"US","release_dates":[{"certification":"TV","type":6},{"certification":"","type":3},
          {"certification":"PG-13","type":4},{"certification":"R","type":3}]}]},
      "recommendations":{"results":[{"id":2},{"id":3}]},"similar":{"results":[{"id":4}]}}"""
    val metadata = repository.loadMetadata("movie|dune|2021")!!
    assertEquals(
      "/3/movie/1?append_to_response=videos%2Ccredits%2Ckeywords%2Crelease_dates%2Crecommendations%2Csimilar",
      requests.last(),
    )
    assertNull(metadata.tagline)
    assertEquals("R", metadata.certification)
    assertEquals(listOf("desert", "spice"), metadata.keywords.map { it.name })
    assertEquals(listOf(30), metadata.directors.map { it.id })
    assertEquals(listOf("Paul", "Chani"), metadata.cast.map { it.character })
    assertEquals(listOf(2, 3), metadata.tmdbRecommendationIds)
    assertEquals(listOf(4), metadata.tmdbSimilarIds)
    assertNull(metadata.trailerKey)
    assertEquals(metadata, repository.title("movie|dune|2021")!!.title.metadata)
  }

  @Test
  fun staleDetailsAreAskedForAgainByTheQueueAndAFailureWaitsADay() = runBlocking<Unit> {
    scan("Dune.2021.mkv")
    repository.setToken("read-token")
    assertEquals(1, repository.enrichPending())
    requests.clear()
    assertEquals(0, repository.enrichPending())
    assertTrue(requests.isEmpty())
    time += 7 * 86_400_000L
    // Opening the page uses what is stored; only the queue refreshes.
    repository.loadMetadata("movie|dune|2021")
    assertTrue(requests.isEmpty())
    assertEquals(1, repository.enrichPending())
    // The id is known, so there is no new search.
    assertTrue(requests.single().startsWith("/3/movie/1?"))
    time += 7 * 86_400_000L
    requests.clear()
    status = 404
    assertEquals(0, repository.enrichPending())
    assertEquals(0, repository.enrichPending())
    assertEquals(1, requests.size)
    assertEquals("Dune", repository.title("movie|dune|2021")!!.title.metadata!!.title)
    time += 86_400_000L
    status = 200
    assertEquals(1, repository.enrichPending())
  }

  private suspend fun aFailingTitleWaitsADayAndTheBatchGoesOn(failure: Int) {
    scan("Dune.2021.mkv", "Show/Season 1/Show.S01E01.mkv")
    repository.setToken("read-token")
    broken["/3/search/movie"] = failure
    requests.clear()
    // Dune is first in the batch and fails; the series is still looked up.
    assertEquals(1, repository.enrichPending(10, listOf("movie|dune|2021", "series|show|")))
    assertTrue(requests.first().startsWith("/3/search/movie"))
    broken.clear()
    requests.clear()
    time += 86_400_000L - 1
    assertEquals(0, repository.enrichPending())
    assertTrue(requests.isEmpty())
    time += 1
    assertEquals(1, repository.enrichPending())
  }

  @Test
  fun aServerErrorDoesNotStarveTheOtherTitles() = runBlocking<Unit> { aFailingTitleWaitsADayAndTheBatchGoesOn(500) }

  @Test
  fun aTimeoutDoesNotStarveTheOtherTitles() = runBlocking<Unit> { aFailingTitleWaitsADayAndTheBatchGoesOn(0) }

  @Test
  fun threeServerErrorsInARowEndTheBatchAsAnOutage() = runBlocking<Unit> {
    scan("Alpha.2001.mkv", "Bravo.2002.mkv", "Charlie.2003.mkv", "Delta.2004.mkv", "Echo.2005.mkv")
    repository.setToken("read-token")
    broken["/3/search/movie"] = 503
    requests.clear()
    assertEquals(0, repository.enrichPending())
    assertEquals(3, requests.size)
    // The rest rests, and is left unmarked.
    assertEquals(0, repository.enrichPending())
    assertEquals(3, requests.size)
    broken.clear()
    requests.clear()
    time += 10 * 60_000L
    repository.enrichPending()
    assertEquals(2, requests.size)
  }

  @Test
  fun anyAnswerFromTmdbEndsAnOutageStreak() = runBlocking<Unit> {
    scan("Alpha.2001.mkv", "Heat.1995.mkv", "Charlie.2003.mkv", "Delta.2004.mkv", "Echo.2005.mkv")
    repository.setToken("read-token")
    broken["/3/search/movie?query=Alpha"] = 503
    broken["/3/search/movie?query=Charlie"] = 503
    broken["/3/search/movie?query=Delta"] = 0
    requests.clear()
    val order = listOf("movie|alpha|2001", "movie|heat|1995", "movie|charlie|2003", "movie|delta|2004")
    assertEquals(0, repository.enrichPending(4, order))
    assertEquals(4, requests.size)
    // No pause: the fifth title is looked up right away.
    repository.enrichPending()
    assertEquals(5, requests.size)
  }

  @Test
  fun aFailingStaleRefreshWaitsADayAndKeepsWhatIsStored() = runBlocking<Unit> {
    scan("Dune.2021.mkv", "Show/Season 1/Show.S01E01.mkv")
    repository.setToken("read-token")
    assertEquals(2, repository.enrichPending())
    time += 7 * 86_400_000L
    broken["/3/movie/1"] = 503
    requests.clear()
    assertEquals(1, repository.enrichPending(10, listOf("movie|dune|2021")))
    assertEquals("Dune", repository.title("movie|dune|2021")!!.title.metadata!!.title)
    requests.clear()
    assertEquals(0, repository.enrichPending())
    assertTrue(requests.isEmpty())
  }

  @Test
  fun aRefreshOfDetailsAloneAdvancesTheCatalogue() = runBlocking<Unit> {
    scan("Dune.2021.mkv")
    repository.setToken("read-token")
    assertEquals(1, repository.enrichPending())
    val before = repository.catalogueGeneration()
    time += 7 * 86_400_000L
    movieDetails = """{"id":1,"title":"Dune","overview":"Sand","poster_path":"/p.jpg","backdrop_path":"/b.jpg",
      "vote_average":7.8,"vote_count":10,"release_date":"2021-09-01","genres":[{"name":"Science Fiction"}],"runtime":155,
      "keywords":{"keywords":[{"id":5,"name":"desert"}]}}"""
    assertEquals(1, repository.enrichPending())
    assertTrue(repository.catalogueGeneration() > before)
    val batches = ArrayList<String>()
    repository.forEachTitleBatch { list -> list.forEach { t -> batches += t.metadata!!.keywords.map { it.name } } }
    assertEquals(listOf("desert"), batches)
  }

  @Test
  fun namesCompareWithoutPunctuation() {
    assertEquals(
      MetadataService.comparable("Spider-Man: Homecoming"), MetadataService.comparable("spider man homecoming"),
    )
    assertEquals("fast and furious", MetadataService.comparable("Fast & Furious"))
    assertEquals("amelie", MetadataService.comparable("Amélie"))
  }

  @Test
  fun anAnswerNeverReplacesOneThatCameMeanwhile() = runBlocking<Unit> {
    scan("Dune.2021.mkv")
    repository.setToken("read-token")
    val newer = com.mehedee.myra.tv.data.db.MetadataEntity("movie|dune|2021", providerId = 42, title = "Newer", cacheKey = "list|k", fetchedAt = time)
    onRequest = { if (it.startsWith("/3/movie/1")) runBlocking { library.db.metadata().put(newer) } }
    assertEquals(42, repository.loadMetadata("movie|dune|2021")!!.providerId)
    assertEquals(newer, library.db.metadata().get("movie|dune|2021"))
  }

  @Test
  fun aFailureNeverReplacesAnAnswerThatCameMeanwhile() = runBlocking<Unit> {
    scan("Heat.1995.mkv")
    repository.setToken("read-token")
    val newer = com.mehedee.myra.tv.data.db.MetadataEntity("movie|heat|1995", providerId = 42, title = "Newer", cacheKey = "list|k", fetchedAt = time)
    onRequest = { runBlocking { library.db.metadata().put(newer) } }
    runCatching { repository.loadMetadata("movie|heat|1995") }
    assertEquals(newer, library.db.metadata().get("movie|heat|1995"))
  }

  @Test
  fun anAnswerNeverUndoesACorrectionMadeMeanwhile() = runBlocking<Unit> {
    scan("Dune.2021.mkv")
    repository.setToken("read-token")
    var corrected: String? = null
    onRequest = {
      if (it.startsWith("/3/movie/1") && corrected == null) {
        corrected = runBlocking { repository.correctMatch("movie|dune|2021", "Dune", "2021", Kind.MOVIE, 5) }
      }
    }
    repository.loadMetadata("movie|dune|2021")
    assertEquals("movie|dune|2021", corrected)
    assertNull(library.db.metadata().get("movie|dune|2021"))
    assertNull(library.discovery.discovery().get("movie|dune|2021"))
  }
}
