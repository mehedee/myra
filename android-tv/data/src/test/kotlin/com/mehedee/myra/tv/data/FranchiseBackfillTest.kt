package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.core.franchise.FranchiseCatalogue
import com.mehedee.myra.tv.core.franchise.FranchiseDef
import com.mehedee.myra.tv.core.franchise.FranchiseDefKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FranchiseBackfillTest {
  private var time = 1_000_000_000_000L
  private val requests = ArrayList<String>()
  private var onRequest: (String) -> Unit = {}
  private var failCollections = 0
  /** Path prefix to the answer that replaces the normal one; tests set and clear it. */
  private val faults = HashMap<String, () -> MockResponse>()
  private val tmdb = MockWebServer().apply {
    dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path!!
        requests.add(path)
        onRequest(path)
        faults.entries.firstOrNull { path.startsWith(it.key) }?.let { return it.value() }
        val body = when {
          path.startsWith("/3/search/movie?query=Dune") ->
            """{"results":[{"id":1,"title":"Dune","release_date":"2021-09-15"}]}"""
          path.startsWith("/3/search/movie?query=Heat") ->
            """{"results":[{"id":2,"title":"Heat","release_date":"1995-12-15"}]}"""
          path.startsWith("/3/movie/1") ->
            """{"id":1,"title":"Dune","overview":"Sand","release_date":"2021-09-15","runtime":155,"original_language":"en",
              "belongs_to_collection":{"id":10,"name":"Dune Collection","poster_path":"/cp.jpg","backdrop_path":"/cb.jpg"},
              "production_companies":[{"id":923},{"id":5}],"keywords":{"keywords":[{"id":11,"name":"desert"},{"id":12,"name":"x"}]}}"""
          path.startsWith("/3/movie/2") ->
            """{"id":2,"title":"Heat","overview":"","release_date":"1995-12-15","runtime":170,"production_companies":[],"keywords":{"keywords":[]}}"""
          path.startsWith("/3/collection/10") ->
            if (failCollections > 0) { failCollections--; MockResponse().setResponseCode(404).let { return it } }
            else """{"id":10,"name":"Dune Collection","overview":"Spice","poster_path":"/cp.jpg","backdrop_path":"/cb.jpg",
              "parts":[{"id":1,"title":"Dune","release_date":"2021-09-15","original_language":"en","poster_path":"/d1.jpg"},
                       {"id":3,"title":"Dune: Part Two","release_date":"2024-02-27","original_language":"en"},
                       {"id":4,"title":"Dune: Part Three","release_date":"","original_language":"en"}]}"""
          path.startsWith("/3/search/tv") -> """{"results":[{"id":9,"name":"Show"}]}"""
          path.startsWith("/3/tv/9/season/1") -> """{"episodes":[{"episode_number":1,"name":"Pilot","air_date":"2020-01-01"}]}"""
          path.startsWith("/3/tv/9") ->
            """{"id":9,"name":"Show","seasons":[{"season_number":1,"episode_count":1}],"production_companies":[{"id":77}],"keywords":{"results":[{"id":55,"name":"k"}]}}"""
          else -> return MockResponse().setResponseCode(404)
        }
        return MockResponse().setBody(body)
      }
    }
    start()
  }
  private val files = FixtureServer()
  private val library = Library(tmdb) { time }
  private val repository = library.repository.also { it.franchiseSettle = 0 }
  private val catalogue = FranchiseCatalogue(
    1, listOf(FranchiseDef("dune", "Dune", FranchiseDefKind.SERIES, collections = listOf(10))),
  )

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

  /** Two films with TMDB details but no franchise facts, as a library from before the migration. */
  private suspend fun matchedWithoutFacts() {
    scan("Dune.2021.mkv", "Heat.1995.mkv")
    repository.setToken("read-token")
    repository.enrichPending()
    library.db.openHelper.writableDatabase.execSQL(
      "UPDATE metadata SET collectionId = NULL, collectionName = NULL, collectionPoster = NULL, collectionBackdrop = NULL, " +
        "companyIds = NULL, keywordIds = NULL, franchiseAt = NULL",
    )
    requests.clear()
  }

  @Test
  fun aNewLookupStoresFranchiseFactsAtNoExtraRequest() = runBlocking<Unit> {
    scan("Dune.2021.mkv")
    repository.setToken("read-token")
    val metadata = repository.loadMetadata("movie|dune|2021")!!
    // The movie request carries keywords with the rest.
    assertTrue(requests.any { it.startsWith("/3/movie/1?append_to_response=videos%2Ccredits%2Ckeywords") })
    assertEquals(2, requests.size)
    val row = library.db.metadata().get("movie|dune|2021")!!
    assertEquals(10, row.collectionId)
    assertEquals("Dune Collection", row.collectionName)
    assertEquals("/cp.jpg", row.collectionPoster)
    assertEquals("/cb.jpg", row.collectionBackdrop)
    assertEquals("923,5", row.companyIds)
    assertEquals("11,12", row.keywordIds)
    assertNotNull(row.franchiseAt)
    assertEquals(10, metadata.franchise!!.collection!!.id)
    // Cached reads give the same value back.
    assertEquals(metadata, repository.loadMetadata("movie|dune|2021"))
    assertEquals(2, requests.size)
    assertEquals(0, repository.franchiseBackfillRemaining())
  }

  @Test
  fun aSeriesStoresItsKeywordsFromTheResultsList() = runBlocking<Unit> {
    scan("Show/Season 1/Show.S01E01.mkv")
    repository.setToken("read-token")
    assertEquals(1, repository.enrichPending())
    val row = library.db.metadata().get("series|show|")!!
    assertEquals("55", row.keywordIds)
    assertEquals("77", row.companyIds)
    assertNull(row.collectionId)
    // Series are never part of the backfill: only explicit catalogue ids matter for them.
    assertEquals(0, repository.franchiseBackfillRemaining())
  }

  @Test
  fun noTokenMeansNoRequests() = runBlocking<Unit> {
    matchedWithoutFacts()
    repository.clearToken()
    assertEquals(0, repository.backfillFranchises(catalogue))
    assertTrue(requests.isEmpty())
    assertEquals(2, repository.franchiseBackfillRemaining())
  }

  @Test
  fun backfillFillsFactsCollectionsFirstAndIsResumable() = runBlocking<Unit> {
    matchedWithoutFacts()
    // One request per step here: a small step stops early and the database remembers where it was.
    assertEquals(1, repository.backfillFranchises(catalogue, limit = 1))
    assertEquals(1, requests.size)
    assertTrue(requests.single().startsWith("/3/movie/"))
    assertEquals(1, repository.franchiseBackfillRemaining())
    requests.clear()
    // Dune (newest) was read first, and a catalogue franchise claims it: its collection now comes before more titles.
    assertEquals(1, repository.backfillFranchises(catalogue, limit = 1))
    assertEquals(listOf("/3/collection/10"), requests)
    assertEquals(1, repository.franchiseBackfillRemaining())
    assertEquals(1, repository.backfillFranchises(catalogue, limit = 5))
    assertEquals(0, repository.franchiseBackfillRemaining())
    val row = library.db.metadata().get("movie|dune|2021")!!
    assertEquals(10, row.collectionId)
    assertEquals("923,5", row.companyIds)
    // Heat has no collection and no keywords: facts are stored as empty and it is never due again.
    val heat = library.db.metadata().get("movie|heat|1995")!!
    assertNull(heat.collectionId)
    assertNull(heat.keywordIds)
    assertNotNull(heat.franchiseAt)
    assertEquals(listOf("Dune", "Dune: Part Two", "Dune: Part Three"), library.db.franchises().parts().map { it.title })
    assertNull(library.db.franchises().parts().last().releaseDate)
    // Nothing is due any more: no more requests, however often it runs.
    requests.clear()
    assertEquals(0, repository.backfillFranchises(catalogue))
    assertTrue(requests.isEmpty())
    // A fetched part list is read again after thirty days.
    time += 31 * 86_400_000L
    assertEquals(1, repository.backfillFranchises(catalogue))
    assertEquals(listOf("/3/collection/10"), requests)
  }

  @Test
  fun playbackStopsTheBackfillBeforeAnyRequest() = runBlocking<Unit> {
    matchedWithoutFacts()
    repository.playback.player(true)
    assertEquals(0, repository.backfillFranchises(catalogue))
    assertTrue(requests.isEmpty())
    repository.playback.player(false)
    // Playback that starts while a request is answered stops the next one.
    onRequest = { repository.playback.player(true) }
    assertEquals(1, repository.backfillFranchises(catalogue, limit = 10))
    assertEquals(1, requests.size)
    assertEquals(1, repository.franchiseBackfillRemaining())
    onRequest = {}
    repository.playback.player(false)
    assertTrue(repository.backfillFranchises(catalogue, limit = 10) >= 1)
    assertEquals(0, repository.franchiseBackfillRemaining())
  }

  @Test
  fun indexingStopsTheBackfillToo() = runBlocking<Unit> {
    matchedWithoutFacts()
    val source = repository.addSource("Other", files.url("/other/"))
    repository.refresh(source.id)
    library.db.sources().get(source.id)
    // A queued scan makes the library busy.
    assertTrue(repository.progress.value.isRunning)
    assertEquals(0, repository.backfillFranchises(catalogue))
    assertTrue(requests.isEmpty())
  }

  @Test
  fun aTokenProblemStopsWithoutMarkingAnything() = runBlocking<Unit> {
    matchedWithoutFacts()
    repository.setToken("bad\u0001token")
    assertEquals(0, repository.backfillFranchises(catalogue))
    assertEquals(2, repository.franchiseBackfillRemaining())
  }

  @Test
  fun aCollectionThatFailsIsRetriedAfterADay() = runBlocking<Unit> {
    matchedWithoutFacts()
    repository.backfillFranchises(catalogue, limit = 5)
    failCollections = 1
    requests.clear()
    // The failed request stored no part list: it is not counted, but it was sent once and got a retry time.
    assertEquals(0, repository.backfillFranchises(catalogue, limit = 5))
    assertEquals(1, requests.size)
    assertTrue(library.db.franchises().parts().isEmpty())
    requests.clear()
    assertEquals(0, repository.backfillFranchises(catalogue, limit = 5))
    assertTrue(requests.isEmpty())
    time += 2 * 86_400_000L
    assertEquals(1, repository.backfillFranchises(catalogue, limit = 5))
    assertEquals(3, library.db.franchises().parts().size)
  }

  @Test
  fun franchisesAreDerivedFromTheDatabase() = runBlocking<Unit> {
    scan("Dune.2021.mkv", "Heat.1995.mkv")
    repository.setToken("read-token")
    repository.enrichPending()
    repository.backfillFranchises(catalogue, limit = 10)
    val set = repository.franchises(catalogue).first()
    val dune = set.get("dune")!!
    // Dune is one title on the servers; its part list adds the sequels as missing and upcoming.
    assertEquals(1, dune.onServer)
    assertFalse(dune.listed)
    assertEquals(listOf("Dune", "Dune: Part Two", "Dune: Part Three"), dune.entries.map { it.title })
    assertEquals(listOf("movie|dune|2021", null, null), dune.entries.map { it.titleId })
  }

  private suspend fun step(limit: Int = 5) = repository.backfillFranchises(catalogue, limit)

  /** After the first failure a title waits 1 hour, then 6 hours, 1 day and 7 days; the last holds. */
  private suspend fun assertMovieBackoff(fault: () -> MockResponse) {
    matchedWithoutFacts()
    faults["/3/movie/1"] = fault
    // Dune fails, Heat behind it is read: the failure does not block the queue.
    assertEquals(1, step())
    assertNotNull(library.db.metadata().get("movie|heat|1995")!!.franchiseAt)
    suspend fun dune() = library.db.metadata().get("movie|dune|2021")!!
    assertNull(dune().franchiseAt)
    assertEquals(1, dune().franchiseFailures)
    assertEquals(time + 3_600_000L, dune().franchiseRetryAt)
    // Not asked again before its time.
    requests.clear()
    assertEquals(0, step())
    assertTrue(requests.isEmpty())
    val hour = 3_600_000L
    for ((failures, wait) in listOf(1 to hour, 2 to 6 * hour, 3 to 24 * hour, 4 to 7 * 24 * hour, 5 to 7 * 24 * hour)) {
      time = dune().franchiseRetryAt!! + 1
      requests.clear()
      assertEquals(0, step())
      assertEquals(1, requests.size)
      assertEquals(failures + 1, dune().franchiseFailures)
      assertEquals(time + listOf(6 * hour, 24 * hour, 7 * 24 * hour, 7 * 24 * hour, 7 * 24 * hour)[failures - 1], dune().franchiseRetryAt)
      assertTrue(wait > 0)
    }
    // When TMDB answers again the title is read and the failure state is cleared.
    faults.clear()
    time = dune().franchiseRetryAt!! + 1
    assertEquals(1, step())
    assertNotNull(dune().franchiseAt)
    assertEquals(0, dune().franchiseFailures)
    assertNull(dune().franchiseRetryAt)
    assertEquals(10, dune().collectionId)
  }

  @Test
  fun aMovieThatKeepsReturningAServerErrorBacksOffAndDoesNotBlockTheQueue() = runBlocking<Unit> {
    assertMovieBackoff { MockResponse().setResponseCode(500) }
  }

  @Test
  fun aMovieAnswerThatCannotBeReadBacksOffAndDoesNotBlockTheQueue() = runBlocking<Unit> {
    assertMovieBackoff { MockResponse().setBody("not json") }
  }

  private suspend fun assertCollectionBackoff(fault: () -> MockResponse) {
    matchedWithoutFacts()
    // Dune's facts first, so that its collection becomes due.
    assertEquals(1, step(limit = 1))
    faults["/3/collection/10"] = fault
    requests.clear()
    // The collection fails; Heat behind it is still read.
    assertEquals(1, step())
    assertEquals(0, repository.franchiseBackfillRemaining())
    suspend fun row() = library.db.franchises().collections(listOf(10)).single()
    assertEquals(1, row().failures)
    assertEquals(time + 3_600_000L, row().retryAt)
    assertTrue(library.db.franchises().parts().isEmpty())
    requests.clear()
    assertEquals(0, step())
    assertTrue(requests.isEmpty())
    time = row().retryAt!! + 1
    assertEquals(0, step())
    assertEquals(listOf("/3/collection/10"), requests)
    assertEquals(2, row().failures)
    assertEquals(time + 6 * 3_600_000L, row().retryAt)
    faults.clear()
    time = row().retryAt!! + 1
    assertEquals(1, step())
    assertEquals(3, library.db.franchises().parts().size)
    assertEquals(0, row().failures)
    assertNull(row().retryAt)
  }

  @Test
  fun aCollectionThatReturnsAServerErrorBacksOffAndDoesNotBlockTheMovies() = runBlocking<Unit> {
    assertCollectionBackoff { MockResponse().setResponseCode(500) }
  }

  @Test
  fun aCollectionAnswerThatCannotBeReadBacksOffAndDoesNotBlockTheMovies() = runBlocking<Unit> {
    assertCollectionBackoff { MockResponse().setBody("{") }
  }

  @Test
  fun threeFailuresInARowEndTheStepSoADownServerIsNotHammered() = runBlocking<Unit> {
    matchedWithoutFacts()
    assertEquals(1, step(limit = 1))
    // Three more films without facts, behind Heat.
    for (n in 3..5) {
      library.db.titles().upsert(listOf(com.mehedee.myra.tv.data.db.TitleEntity("movie|x$n|2000", "X$n", "2000", "movie", "x$n", 0)))
      library.db.metadata().put(com.mehedee.myra.tv.data.db.MetadataEntity("movie|x$n|2000", providerId = n, cacheKey = "k", fetchedAt = 0))
    }
    faults["/3/"] = { MockResponse().setResponseCode(503) }
    requests.clear()
    assertEquals(0, step(limit = 20))
    // The collection, Heat and one more: the third failure ended the step.
    assertEquals(3, requests.size)
  }

  @Test
  fun factsReadForAMatchThatWasCorrectedMeanwhileAreNotStored() = runBlocking<Unit> {
    matchedWithoutFacts()
    onRequest = { path ->
      if (path.startsWith("/3/movie/1")) {
        onRequest = {}
        // The user corrects the match while the answer is on its way.
        library.db.openHelper.writableDatabase.execSQL(
          "UPDATE metadata SET providerId = 99, collectionId = 555, collectionName = 'Corrected' WHERE titleId = 'movie|dune|2021'",
        )
      }
    }
    assertEquals(0, step(limit = 1))
    val row = library.db.metadata().get("movie|dune|2021")!!
    assertEquals(99, row.providerId)
    assertEquals(555, row.collectionId)
    assertEquals("Corrected", row.collectionName)
    assertNull(row.franchiseAt)
    assertNull(row.companyIds)
  }

  @Test
  fun tooManyRequestsPausesTheBackfillAndTheLookupsUntilRetryAfter() = runBlocking<Unit> {
    matchedWithoutFacts()
    faults["/3/movie/1"] = { MockResponse().setResponseCode(429).setHeader("Retry-After", "120") }
    assertEquals(0, step())
    // It stopped at once: Heat was not tried, and nothing was marked as failed.
    assertEquals(1, requests.size)
    assertEquals(0, library.db.metadata().get("movie|dune|2021")!!.franchiseFailures)
    assertEquals(120_000L, repository.tmdbPausedForMillis())
    // New titles to look up wait too: backfill and enrichment share the pause.
    files.publish("/m/", listOf("Dune.2021.mkv", "Heat.1995.mkv", "Brand.New.2024.mkv"))
    repository.scanNow(library.db.sources().all().first().id)
    requests.clear()
    assertEquals(0, step())
    assertEquals(0, repository.enrichPending())
    assertTrue(requests.isEmpty())
    time += 119_000
    assertEquals(0, step())
    assertTrue(requests.isEmpty())
    // Retry-After passed: the films are read.
    faults.clear()
    time += 2_000
    assertEquals(0L, repository.tmdbPausedForMillis())
    assertEquals(2, step())
    assertEquals(0, repository.franchiseBackfillRemaining())
  }

  @Test
  fun tooManyRequestsDuringALookupStopsTheLookups() = runBlocking<Unit> {
    scan("Dune.2021.mkv", "Heat.1995.mkv")
    repository.setToken("read-token")
    faults["/3/search/"] = { MockResponse().setResponseCode(429).setHeader("Retry-After", "60") }
    assertEquals(0, repository.enrichPending())
    assertEquals(1, requests.size)
    assertEquals(60_000L, repository.tmdbPausedForMillis())
    faults.clear()
    requests.clear()
    assertEquals(0, repository.enrichPending())
    assertTrue(requests.isEmpty())
    time += 61_000
    assertEquals(2, repository.enrichPending())
  }
}
