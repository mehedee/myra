package com.mehedee.myra.tv.data

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FolderCheckTest {
  private val test = TestLibrary()
  private val library = test.library
  private val server = MockWebServer()
  /** Path to its rows: name, folder or not, date. */
  private val pages = HashMap<String, List<Pair<String, String?>>>()
  private val broken = HashSet<String>()
  private val asked = Collections.synchronizedList(ArrayList<String>())
  private val root: String

  init {
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path!!.removePrefix("/Films/")
        asked += path
        val rows = pages[path]
        if (path in broken || rows == null) return MockResponse().setResponseCode(503)
        val body = rows.joinToString("", "<table><tr><td><a href=\"../\">Parent Directory</a></td></tr>", "</table>") { (name, date) ->
          "<tr><td><a href=\"$name\">$name</a></td><td>${date.orEmpty()}</td><td>${if (name.endsWith("/")) "" else "1.0 GB"}</td></tr>"
        }
        return MockResponse().setBody(body)
      }
    }
    server.start()
    root = server.url("/Films/").toString()
  }

  @After fun close() = server.shutdown()

  private fun date(text: String) =
    LocalDateTime.parse(text, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)).atZone(ZoneId.of("Asia/Dhaka")).toInstant().toEpochMilli()

  private suspend fun finished(start: () -> Unit) = withTimeout(10_000) {
    library.checkSeen()
    asked.clear()
    start()
    while (library.checkProgress.value?.running != false) delay(5)
    library.checkProgress.value!!
  }

  private val old = "2026-12-01 10:00"
  private val new = "2026-12-27 18:30"

  private suspend fun installFilms() {
    test.install(
      listOf(Film("2025/A%20(2025)/", "A.2025.mkv"), Film("2026/B%20(2026)/", "B.2026.mkv")),
      mapOf("2025/" to date(old), "2026/" to date(old), "2025/A%20(2025)/" to date(old), "2026/B%20(2026)/" to date(old)),
      listOf(root),
    )
    pages[""] = listOf("2025/" to old, "2026/" to new)
    pages["2026/"] = listOf("B%20(2026)/" to old, "C%20(2026)/" to new)
    pages["2026/C%20(2026)/"] = listOf("C.2026.1080p.mkv" to new)
  }

  /** 27 December: seven new films changed the date of their year's folder. */
  @Test fun aChannelOpensOnlyWhatChanged() = runBlocking {
    installFilms()
    val result = finished { library.checkChannel(1) }
    assertEquals(listOf("", "2026/", "2026/C%20(2026)/"), asked.toList())
    assertEquals(1 to 0, result.added to result.failed)
    assertEquals("C", library.newest(1).single().name)
    finished { library.checkChannel(1) }
    assertEquals("The second check finds nothing to open.", listOf(""), asked.toList())
  }

  @Test fun aFolderThatFailsIsReadAgainNextTime() = runBlocking {
    installFilms()
    broken += "2026/C%20(2026)/"
    assertEquals(1, finished { library.checkChannel(1) }.failed)
    assertNotNull(library.title("movie|b|2026"))
    broken.clear()
    assertEquals(1, finished { library.checkChannel(1) }.added)
    assertNotNull(library.title("movie|c|2026"))
  }

  @Test fun aServerWithoutDatesIsReadInFull() = runBlocking {
    installFilms()
    pages[""] = listOf("2025/" to null, "2026/" to null)
    pages["2025/"] = listOf("A%20(2025)/" to null)
    pages["2025/A%20(2025)/"] = listOf("A.2025.mkv" to null, "A.2025.2160p.mkv" to null)
    assertEquals(2, finished { library.checkChannel(1) }.added)
    assertEquals(2, library.title("movie|a|2025")!!.versions.size)
  }

  /** 27 December: the new episode changed the season's date and not the show's. */
  @Test fun aSeriesReadsEverySeason() = runBlocking {
    val show = "TV/Dexter%20(TV%20Series%202006)/"
    test.install(listOf(Film("${show}Season%201/", "Dexter.S01E01.mkv"), Film("${show}Season%202/", "Dexter.S02E01.mkv")), roots = listOf(root))
    pages[show] = listOf("Season%201/" to old, "Season%202/" to new)
    pages["${show}Season%201/"] = listOf("Dexter.S01E01.mkv" to old)
    pages["${show}Season%202/"] = listOf("Dexter.S02E01.mkv" to old, "Dexter.S02E02.mkv" to new)
    val result = finished { library.checkTitle("series|dexter|2006") }
    assertEquals(listOf(show, "${show}Season%201/", "${show}Season%202/"), asked.toList())
    assertEquals(1, result.added)
    assertEquals(3, library.title("series|dexter|2006")!!.versions.size)
  }

  @Test fun anEmptyFolderRemovesNothing() = runBlocking {
    installFilms()
    pages[""] = emptyList()
    assertEquals(1, finished { library.checkChannel(1) }.failed)
    assertEquals(2, library.newest(9).size)
  }

  @Test fun aFilmStopsTheCheck() = runBlocking {
    installFilms()
    test.gate.player(true)
    assertTrue(finished { library.checkChannel(1) }.interrupted)
    assertEquals(emptyList<String>(), asked.toList())
  }

  @Test fun serversAreAskedOnceAndNeverDuringAFilm() = runBlocking {
    installFilms()
    test.gate.player(true)
    library.checkServers()
    assertEquals(0, asked.size)
    test.gate.player(false)
    library.checkServers()
    library.checkServers(olderThan = 60_000)
    assertEquals(1, asked.size)
    assertNull(library.checkProgress.value)
  }
}
