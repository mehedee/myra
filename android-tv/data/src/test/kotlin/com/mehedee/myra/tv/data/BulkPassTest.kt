package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.data.tmdb.BulkPass
import com.mehedee.myra.tv.data.tmdb.BulkStep
import com.mehedee.myra.tv.data.tmdb.isSummary
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import javax.net.ServerSocketFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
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

/** Matching the library with TMDB's lists on the device. */
@RunWith(RobolectricTestRunner::class)
class BulkPassTest {
  private var time = 1_700_000_000_000L
  private val requests = ArrayList<String>()
  private var onRequest: (String) -> Unit = {}
  private var status = 200
  /** Entries by "movie", "tv" or "movie:ko", then by page. */
  private val lists = HashMap<Pair<String, Int>, List<String>>()
  private var totalPages = 500

  private val tmdb = MockWebServer().apply {
    dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val url = request.requestUrl!!
        synchronized(requests) { requests.add(request.path!!) }
        onRequest(request.path!!)
        if (status != 200) return MockResponse().setResponseCode(status)
        val path = url.encodedPath
        val body = when {
          path == "/3/genre/movie/list" -> """{"genres":[{"id":18,"name":"Drama"},{"id":16,"name":"Animation"}]}"""
          path == "/3/genre/tv/list" -> """{"genres":[{"id":10762,"name":"Kids"}]}"""
          path.startsWith("/3/discover/") -> {
            val name = path.substringAfterLast('/') + url.queryParameter("with_original_language")?.let { ":$it" }.orEmpty()
            val page = url.queryParameter("page")!!.toInt()
            """{"page":$page,"total_pages":$totalPages,"results":[${lists[name to page].orEmpty().joinToString(",")}]}"""
          }
          path == "/3/movie/1" ->
            """{"id":1,"title":"Dune","overview":"Sand","release_date":"2021-09-15","vote_average":7.8,"vote_count":9000,"runtime":155,
              "credits":{"cast":[{"id":7,"name":"A","character":"Paul"}],"crew":[]},"genres":[{"name":"Drama"}]}"""
          path == "/3/search/movie" -> """{"results":[{"id":1,"title":"Dune","release_date":"2021-09-15"}]}"""
          else -> return MockResponse().setResponseCode(404)
        }
        return MockResponse().setBody(body)
      }
    }
    // Without this every small answer waits 40 ms for the acknowledgement of its headers.
    serverSocketFactory = object : ServerSocketFactory() {
      private fun socket() = object : ServerSocket() {
        override fun accept(): Socket = super.accept().apply { tcpNoDelay = true }
      }
      override fun createServerSocket() = socket()
      override fun createServerSocket(port: Int) = socket().apply { bind(InetSocketAddress(port)) }
      override fun createServerSocket(port: Int, backlog: Int) = socket().apply { bind(InetSocketAddress(port), backlog) }
      override fun createServerSocket(port: Int, backlog: Int, address: InetAddress?) = socket().apply { bind(InetSocketAddress(address, port), backlog) }
    }
    start()
  }
  private val files = FixtureServer()
  private val library = Library(tmdb, OkHttpClient()) { time }
  private val repository = library.repository

  @After fun close() {
    library.close()
    files.close()
    tmdb.shutdown()
  }

  private fun film(id: Int, title: String, date: String, votes: Int, original: String = title, more: String = "") =
    """{"id":$id,"title":"$title","original_title":"$original","release_date":"$date","vote_count":$votes,"vote_average":7.5,
      "original_language":"en","genre_ids":[18,16,999],"poster_path":"/p$id.jpg","backdrop_path":"/b$id.jpg","overview":"About $title"$more}"""

  private fun series(id: Int, name: String, date: String, votes: Int) =
    """{"id":$id,"name":"$name","original_name":"$name","first_air_date":"$date","vote_count":$votes,"original_language":"en","genre_ids":[10762]}"""

  private fun scan(vararg names: String) = runBlocking {
    files.publish("/m/", names.toList())
    val source = repository.sources.first().firstOrNull() ?: repository.addSource("M", files.url("/m/"))
    repository.scanNow(source.id)
    repository.setToken("read-token")
  }

  private fun row(id: String) = runBlocking { library.db.metadata().get(id) }
  private fun step(pages: Int = 1_000) = runBlocking { repository.bulkMatch(pages) }

  @Test fun filmsAndSeriesAreMatchedByNameAndYearAndKeepTheirSummary() {
    scan("Dune.2021.mkv", "Parasite.2019.mkv", "Dark/Season 1/Dark.S01E01.mkv")
    lists["movie" to 1] = listOf(film(1, "Dune!", "2021-09-15", 9000), film(2, "Gisaengchung", "2019-05-30", 8000, original = "Parasite"))
    lists["tv" to 2] = listOf(series(9, "Dark", "2017-12-01", 5000))
    assertEquals(BulkStep.NONE, step())
    val dune = row("movie|dune|2021")!!
    assertEquals(1, dune.providerId)
    assertTrue(dune.isSummary)
    assertNull(dune.runtimeMinutes)
    assertEquals(2, row("movie|parasite|2019")!!.providerId)
    assertEquals(9, row("series|dark|")!!.providerId)
    val metadata = runBlocking { repository.title("movie|dune|2021")!!.title.metadata!! }
    assertEquals(listOf("Drama", "Animation"), metadata.genres)
    assertEquals("en", metadata.language)
    assertEquals(7.5, metadata.rating, 0.0)
    assertEquals(9000, metadata.voteCount)
    assertEquals("https://image.tmdb.org/t/p/w342/p1.jpg", metadata.posterUrl)
    assertEquals("https://image.tmdb.org/t/p/w1280/b1.jpg", metadata.backdropUrl)
    assertEquals(listOf("Kids"), runBlocking { repository.title("series|dark|")!!.title.metadata!!.genres })
  }

  @Test fun theNormalLookupFetchesTheDetailsByTheKnownId() = runBlocking<Unit> {
    scan("Dune.2021.mkv")
    lists["movie" to 1] = listOf(film(1, "Dune", "2021-09-15", 9000))
    step()
    assertEquals(0, repository.franchiseBackfillRemaining())
    assertTrue(repository.anyNeedingMetadata(listOf("movie|dune|2021")))
    requests.clear()
    assertEquals(1, repository.enrichPending())
    assertTrue(requests.single(), requests.single().startsWith("/3/movie/1?"))
    assertEquals(155, row("movie|dune|2021")!!.runtimeMinutes)
    assertFalse(row("movie|dune|2021")!!.isSummary)
    assertFalse(repository.anyNeedingMetadata(listOf("movie|dune|2021")))
    assertEquals(0, repository.enrichPending())
  }

  @Test fun openingATitleFetchesItsDetailsAtOnce() = runBlocking<Unit> {
    scan("Dune.2021.mkv")
    lists["movie" to 1] = listOf(film(1, "Dune", "2021-09-15", 9000))
    step()
    assertEquals(155, repository.loadMetadata("movie|dune|2021")!!.runtimeMinutes)
    assertTrue(requests.none { "search" in it })
  }

  @Test fun anotherYearOrNoYearIsNoMatchForAFilm() {
    scan("Dune.2021.mkv", "Heat.mkv")
    lists["movie" to 1] = listOf(film(3, "Dune", "1984-12-14", 9000), film(4, "Heat", "1995-12-15", 8000), film(5, "Dune World", "2021-01-01", 10))
    step()
    assertNull(row("movie|dune|2021"))
    assertNull(row("movie|heat|"))
  }

  @Test fun aFilmIsNeverMatchedWithASeriesOfThatName() {
    scan("Fargo.2014.mkv")
    lists["tv" to 1] = listOf(series(1, "Fargo", "2014-04-15", 9000))
    step()
    assertNull(row("movie|fargo|2014"))
  }

  @Test fun aRivalWithATenthOfTheVotesTakesTheMatchBack() {
    scan("Dune.2021.mkv", "Heat.1995.mkv")
    lists["movie" to 1] = listOf(film(1, "Dune", "2021-09-15", 9000), film(4, "Heat", "1995-12-15", 8000))
    // Far apart, so the first match was written before the rival came.
    lists["movie" to 14] = listOf(film(5, "Dune", "2021-03-01", 900), film(6, "Heat", "1995-02-01", 799))
    lists["movie" to 15] = listOf(film(7, "Dune", "2021-05-01", 3))
    step()
    val dune = row("movie|dune|2021")!!
    assertNull(dune.providerId)
    assertEquals(time + 7 * 86_400_000L, dune.retryAt)
    assertEquals(4, row("movie|heat|1995")!!.providerId)
  }

  @Test fun aRivalIsStillKnownAfterARestart() = runBlocking<Unit> {
    scan("Dune.2021.mkv")
    lists["movie" to 1] = listOf(film(1, "Dune", "2021-09-15", 9000))
    lists["movie" to 14] = listOf(film(5, "Dune", "2021-03-01", 900))
    step(20)
    assertNull("not settled: the other lists are not read yet", row("movie|dune|2021"))
    requests.clear()
    library.restarted().bulkMatch(1_000)
    assertEquals("21", requests.first { "discover" in it }.substringAfterLast('='))
    assertNull(row("movie|dune|2021")!!.providerId)
    assertNotNull(row("movie|dune|2021")!!.retryAt)
  }

  @Test fun aSeriesWithoutAYearNeedsAUniqueNameAndTwoHundredVotes() {
    scan("Dark/Season 1/Dark.S01E01.mkv", "Office/Season 1/Office.S01E01.mkv", "Small/Season 1/Small.S01E01.mkv")
    lists["tv" to 1] = listOf(series(1, "Dark", "2017-12-01", 200), series(2, "Office", "2005-03-24", 5000), series(3, "Small", "2001-01-01", 199))
    lists["tv" to 2] = listOf(series(4, "Office", "2001-07-09", 5))
    step()
    assertEquals(1, row("series|dark|")!!.providerId)
    assertNull(row("series|office|")!!.providerId)
    assertNull(row("series|small|"))
  }

  @Test fun twoLibraryTitlesOfOneNameAndYearAreLeftAlone() {
    scan("Fast & Furious.2009.mkv", "Fast and Furious.2009.mkv")
    val ids = runBlocking { ArrayList<String>().also { list -> repository.forEachTitleBatch { batch -> list += batch.map { it.id } } } }
    assertEquals(2, ids.size)
    lists["movie" to 1] = listOf(film(1, "Fast & Furious", "2009-04-02", 9000))
    step()
    ids.forEach { assertNull(row(it)) }
  }

  @Test fun detailsCorrectionsAndAmbiguousLookupsStay() = runBlocking<Unit> {
    scan("Dune.2021.mkv", "Heat.1995.mkv", "Ronin.1998.mkv")
    repository.enrichPending(1, listOf("movie|dune|2021"))
    val details = row("movie|dune|2021")!!
    assertEquals(155, details.runtimeMinutes)
    // The search finds only Dune, so Heat is recorded as ambiguous.
    repository.enrichPending(1, listOf("movie|heat|1995"))
    val ambiguous = row("movie|heat|1995")!!
    assertNull(ambiguous.providerId)
    val corrected = repository.correctMatch("movie|ronin|1998", "Ronin", "1998", Kind.MOVIE, null)!!
    lists["movie" to 1] = listOf(film(11, "Dune", "2021-09-15", 9000), film(12, "Heat", "1995-12-15", 8000), film(13, "Ronin", "1998-09-25", 7000))
    step()
    assertEquals(details, row("movie|dune|2021"))
    assertEquals(ambiguous, row("movie|heat|1995"))
    assertNull(row(corrected))
  }

  @Test fun requestsNameOnlyListsAndPages() {
    scan("Dune.2021.mkv", "Family Secrets/Season 1/Family.Secrets.S01E01.mkv")
    lists["movie" to 1] = listOf(film(1, "Dune", "2021-09-15", 9000))
    step()
    val allowed = Regex("""/3/(genre/(movie|tv)/list|discover/(movie|tv)\?sort_by=vote_count\.desc&include_adult=false(&with_original_language=(hi|ta|te|ml|bn|ko|ja))?&page=\d+)""")
    for (request in requests) assertTrue(request, allowed.matches(request))
    assertEquals(requests.size, requests.toSet().size)
  }

  @Test fun aListEndsAfterPagesWithoutALibraryName() {
    scan("Dune.2021.mkv", "Heat.mkv")
    lists["movie" to 1] = listOf(film(1, "Dune", "2021-09-15", 9000))
    lists["movie:ko" to 1] = listOf(film(2, "Other", "2021-09-15", 9))
    step()
    // Two genre lists, then 16 lists that end after 15 misses; the first page of films was a hit.
    assertEquals(2 + 16 * BulkPass.MISSES + 1, requests.size)
  }

  @Test fun aShortListEndsAtItsLastPage() {
    totalPages = 2
    scan("Dune.2021.mkv", "Heat.1995.mkv")
    step()
    assertEquals(2 + 16 * 2, requests.size)
  }

  @Test fun nothingIsAskedWhenEveryTitleIsKnown() = runBlocking<Unit> {
    scan("Dune.2021.mkv")
    repository.enrichPending()
    requests.clear()
    assertEquals(BulkStep.NONE, step())
    assertTrue(requests.isEmpty())
  }

  @Test fun itGoesOnWhereItStopped() {
    scan("Dune.2021.mkv", "Heat.1995.mkv")
    lists["movie" to 12] = listOf(film(4, "Heat", "1995-12-15", 8000))
    assertEquals(BulkStep.POPULAR, step(10))
    assertEquals(12, requests.size)
    requests.clear()
    assertEquals(BulkStep.POPULAR, step(2))
    assertEquals(listOf("11", "12"), requests.map { it.substringAfterLast('=') })
    assertNull(row("movie|heat|1995"))
    // Films end at page 27, series after 15 more.
    assertEquals(BulkStep.LANGUAGES, step(30))
    assertEquals(BulkStep.NONE, step())
    assertEquals(4, row("movie|heat|1995")!!.providerId)
  }

  @Test fun nothingIsSentWhileSomethingPlays() {
    scan("Dune.2021.mkv")
    repository.playback.player(true)
    assertEquals(BulkStep.NONE, step())
    assertTrue(requests.isEmpty())
    repository.playback.player(false)
    // Playback that starts during a step ends it before the next request.
    onRequest = { if (requests.size == 5) repository.playback.player(true) }
    step()
    assertEquals(5, requests.size)
    assertEquals(BulkStep.NONE, step())
    assertEquals(5, requests.size)
    assertFalse(repository.enrichingBatch.value)
  }

  @Test fun itRunsAgainAfterThirtyDaysOrManyNewTitles() {
    scan("Dune.2021.mkv", "Heat.1995.mkv")
    step()
    requests.clear()
    time += 30 * 86_400_000L - 1
    step()
    assertTrue(requests.isEmpty())
    time += 1
    step()
    assertTrue(requests.isNotEmpty())
    requests.clear()
    step()
    assertTrue(requests.isEmpty())
    scan(*(listOf("Dune.2021.mkv", "Heat.1995.mkv") + (1..BulkPass.NEW_TITLES).map { "Film$it.2001.mkv" }).toTypedArray())
    step()
    assertTrue(requests.isNotEmpty())
  }

  @Test fun aServerProblemWaitsAndLosesNothing() {
    scan("Dune.2021.mkv")
    step(10)
    requests.clear()
    status = 500
    assertEquals(BulkStep.NONE, step())
    assertEquals(BulkStep.NONE, step())
    assertEquals(1, requests.size)
    status = 200
    time += 10 * 60_000L
    requests.clear()
    step(1)
    assertEquals("11", requests.last().substringAfterLast('='))
  }

  @Test fun aRefusedTokenAndAPauseStopIt() {
    scan("Dune.2021.mkv")
    status = 429
    step()
    step()
    assertEquals(1, requests.size)
    time += 3_600_000L
    status = 401
    step()
    step()
    assertEquals(2, requests.size)
    assertTrue(repository.tokenRefused.value)
  }

  @Test fun lookupsTakeShownTitlesFirstThenNewestAndMostVotedByTurns() = runBlocking<Unit> {
    val names = (1..6).map { "Film$it.2001.mkv" }
    scan(*names.toTypedArray())
    // 5 and 6 are known from a list; 6 has more votes. All were found at one time, so names decide "newest".
    lists["movie" to 1] = listOf(film(60, "Film6", "2001-01-01", 900), film(50, "Film5", "2001-01-01", 800))
    step()
    requests.clear()
    repository.enrichPending(4, listOf("movie|film3|2001"))
    val asked = requests.map { it.substringAfter("/3/").substringBefore("&").substringBefore("?append") }
    assertEquals(listOf("search/movie?query=Film3", "search/movie?query=Film1", "movie/60", "search/movie?query=Film2"), asked)
    assertNotNull(row("movie|film5|2001"))
  }

  @Test fun anEntryWhoseTwoNamesFitTwoTitlesMatchesNeither() {
    scan("Parasite.2019.mkv", "Gisaengchung.2019.mkv")
    lists["movie" to 1] = listOf(film(2, "Parasite", "2019-05-30", 8000, original = "Gisaengchung"))
    step()
    assertNull(row("movie|parasite|2019"))
    assertNull(row("movie|gisaengchung|2019"))
  }

  @Test fun aMatchAppearsAsSoonAsNoRivalCanCome() {
    scan("Dune.2021.mkv", "Heat.1995.mkv")
    lists["movie" to 1] = listOf(film(1, "Dune", "2021-09-15", 9000), film(4, "Heat", "1995-12-15", 8990))
    lists["movie" to 2] = listOf(film(90, "Filler", "2000-01-01", 900))
    lists["movie" to 11] = listOf(film(91, "Filler", "2000-01-01", 899))
    assertEquals(BulkStep.POPULAR, step(10))
    assertNull(row("movie|dune|2021"))
    assertEquals(BulkStep.POPULAR, step(1))
    assertEquals(1, row("movie|dune|2021")!!.providerId)
    // An unseen film may still have exactly a tenth of these votes.
    assertNull(row("movie|heat|1995"))
  }

  @Test fun theLanguageListWithTheMostVotesIsReadNext() {
    scan("Dune.2021.mkv", "Heat.1995.mkv")
    totalPages = 3
    lists["movie" to 1] = listOf(film(1, "Dune", "2021-09-15", 500))
    for ((language, votes) in listOf("hi" to 40, "ta" to 90)) for (page in 1..3) {
      lists["movie:$language" to page] = listOf(film(100 + page, "Other", "2000-01-01", votes / page))
    }
    step()
    val pages = requests.filter { "movie?" in it && "language=" in it }.map { it.substringAfter("language=").replace("&page=", "") }
    // Every list is opened first, since its votes are unknown; 90, 45 and 40 votes then decide.
    assertTrue(pages.indexOf("ta2") < pages.indexOf("hi2"))
  }

  @Test fun aBulkMatchNeverReplacesDetailsOrACorrectionThatCameMeanwhile() = runBlocking<Unit> {
    scan("Dune.2021.mkv", "Heat.1995.mkv")
    lists["movie" to 1] = listOf(film(11, "Dune", "2021-09-15", 9000), film(4, "Heat", "1995-12-15", 8000))
    lists["movie" to 14] = listOf(film(12, "Dune", "2021-03-01", 900))
    step(10)
    assertEquals(155, repository.loadMetadata("movie|dune|2021")!!.runtimeMinutes)
    val details = row("movie|dune|2021")!!
    val corrected = repository.correctMatch("movie|heat|1995", "Heat", "1995", Kind.MOVIE, 77)!!
    step()
    assertEquals(details, row("movie|dune|2021"))
    assertNull(row(corrected))
  }

  @Test fun aCutOffLineOfTheJournalIsReadAgain() = runBlocking<Unit> {
    scan("Dune.2021.mkv")
    lists["movie" to 1] = listOf(film(1, "Dune", "2021-09-15", 9000))
    step(1)
    val journal = java.io.File(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().noBackupFilesDir, "bulk-pass.jsonl")
    assertTrue(journal.exists())
    journal.appendText("{\"cursors\":[{\"page\":9")
    requests.clear()
    val next = library.restarted()
    next.bulkMatch(1)
    assertEquals("2", requests.last().substringAfterLast('='))
    assertEquals(BulkStep.NONE, library.restarted().bulkMatch(1_000))
    assertEquals(1, row("movie|dune|2021")!!.providerId)
    assertFalse("a complete pass keeps no journal", journal.exists())
  }

  @Test fun aSummaryWhoseDetailsFailStaysASummaryAndWaits() = runBlocking<Unit> {
    scan("Dune.2021.mkv")
    lists["movie" to 1] = listOf(film(1, "Dune", "2021-09-15", 9000))
    step()
    status = 500
    requests.clear()
    assertEquals(0, repository.enrichPending())
    assertEquals(1, requests.size)
    val failed = row("movie|dune|2021")!!
    assertTrue(failed.isSummary)
    assertEquals(time + 86_400_000L, failed.retryAt)
    status = 200
    assertEquals(0, repository.enrichPending())
    assertFalse(repository.anyNeedingMetadata(listOf("movie|dune|2021")))
    assertEquals(1, repository.loadMetadata("movie|dune|2021")!!.providerId)
    assertEquals(1, requests.size)
    assertEquals(0, repository.franchiseBackfillRemaining())
    time += 86_400_000L
    assertEquals(1, repository.enrichPending())
    assertEquals(155, row("movie|dune|2021")!!.runtimeMinutes)
    assertFalse(row("movie|dune|2021")!!.isSummary)
  }
}
