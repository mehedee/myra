package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.data.tmdb.MetadataService
import com.mehedee.myra.tv.data.tmdb.TmdbException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
  private val requests = ArrayList<String>()
  private var onRequest: (String) -> Unit = {}
  private val tmdb = MockWebServer().apply {
    dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path!!
        requests.add(path)
        onRequest(path)
        assertEquals("Bearer read-token", request.getHeader("Authorization"))
        if (status != 200) return MockResponse().setResponseCode(status)
        val body = when {
          path.startsWith("/3/search/movie?query=Dune") ->
            """{"results":[{"id":1,"title":"Dune!","release_date":"2021-09-01"},{"id":2,"title":"Dune World","release_date":"2021-01-01"}]}"""
          path.startsWith("/3/movie/1") ->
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
  private val library = Library(tmdb) { time }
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
    val error = runCatching { repository.loadMetadata("movie|dune|2021") }.exceptionOrNull()
    assertTrue(error is TmdbException)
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
  fun namesCompareWithoutPunctuation() {
    assertEquals(
      MetadataService.comparable("Spider-Man: Homecoming"), MetadataService.comparable("spider man homecoming"),
    )
    assertEquals("fast and furious", MetadataService.comparable("Fast & Furious"))
    assertEquals("amelie", MetadataService.comparable("Amélie"))
  }
}
