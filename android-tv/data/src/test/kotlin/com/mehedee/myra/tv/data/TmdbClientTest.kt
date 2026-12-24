package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.data.tmdb.NotIdleException
import com.mehedee.myra.tv.data.tmdb.SearchResponse
import com.mehedee.myra.tv.data.tmdb.TmdbClient
import com.mehedee.myra.tv.data.tmdb.TmdbException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The client alone: pacing, the idle check before sending, and HTTP 429. */
class TmdbClientTest {
  private var now = 1_800_000_000_000L
  private val server = MockWebServer().apply { start() }

  @After
  fun close() = server.shutdown()

  private fun client(interval: Long) = TmdbClient(server.url("/3/"), OkHttpClient(), interval) { now }

  private suspend fun TmdbClient.search(idle: () -> Boolean = { true }) =
    get("search/movie", "token", SearchResponse.serializer(), mapOf("query" to "x"), idle)

  @Test
  fun anApiKeyAndATokenAreSentTheirOwnWay() = runBlocking<Unit> {
    val client = client(interval = 0)
    val key = "0123456789abcdef0123456789abcdef"
    repeat(2) { server.enqueue(MockResponse().setBody("{}")) }
    assertEquals(true, client.accepts(key))
    server.takeRequest().let {
      assertEquals(key, it.requestUrl!!.queryParameter("api_key"))
      assertEquals(null, it.getHeader("Authorization"))
    }
    assertEquals(true, client.accepts("long.token"))
    server.takeRequest().let {
      assertEquals(null, it.requestUrl!!.queryParameter("api_key"))
      assertEquals("Bearer long.token", it.getHeader("Authorization"))
    }
  }

  @Test
  fun aRefusedTokenIsKnownUntilTmdbAcceptsOne() = runBlocking<Unit> {
    val client = client(interval = 0)
    server.enqueue(MockResponse().setResponseCode(401))
    assertEquals(false, client.accepts("typed"))
    assertFalse("a typed token says nothing about the saved one", client.tokenRefused.value)
    server.enqueue(MockResponse().setResponseCode(401))
    runCatching { client.search() }
    assertTrue(client.tokenRefused.value)
    server.enqueue(MockResponse().setResponseCode(503))
    assertEquals("an outage says nothing about the token", null, client.accepts("old"))
    server.enqueue(ok())
    client.search()
    assertFalse(client.tokenRefused.value)
  }

  private fun ok() = MockResponse().setBody("""{"results":[]}""")

  @Test
  fun playbackThatStartsDuringThePacingWaitStopsTheRequest() = runBlocking<Unit> {
    server.enqueue(ok())
    server.enqueue(ok())
    val client = client(interval = 600)
    var idle = true
    client.search { idle }
    assertEquals(1, server.requestCount)
    // The second request waits out the pacing gap; playback starts during it.
    launch {
      delay(150)
      idle = false
    }
    try {
      client.search { idle }
      fail("sent while playing")
    } catch (_: NotIdleException) {
    }
    assertEquals("nothing was sent after playback started", 1, server.requestCount)
    // When playback ends, requests go on.
    idle = true
    client.search { idle }
    assertEquals(2, server.requestCount)
  }

  @Test
  fun anIdleCheckThatSaysNoSendsNothingAtAll() = runBlocking<Unit> {
    try {
      client(0).search { false }
      fail("sent while not idle")
    } catch (_: NotIdleException) {
    }
    assertEquals(0, server.requestCount)
  }

  @Test
  fun retryAfterInSecondsPausesEveryRequestUntilItEnds() = runBlocking<Unit> {
    server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "120"))
    server.enqueue(ok())
    val client = client(0)
    try {
      client.search()
      fail("429 expected")
    } catch (error: TmdbException) {
      assertEquals(429, error.status)
      assertEquals(120_000L, error.retryAfterMillis)
    }
    assertEquals(120_000L, client.pausedForMillis())
    // While paused every request fails at once and nothing is sent, whichever caller asks.
    for (i in 1..3) {
      try {
        client.search()
        fail("sent during the pause")
      } catch (error: TmdbException) {
        assertEquals(429, error.status)
      }
    }
    assertEquals(1, server.requestCount)
    now += 119_000
    assertTrue(client.pausedForMillis() in 1..1_000)
    now += 2_000
    assertEquals(0L, client.pausedForMillis())
    client.search()
    assertEquals(2, server.requestCount)
  }

  @Test
  fun retryAfterAsAnHttpDateIsHonoured() = runBlocking<Unit> {
    now = 1_800_000_000_000L - 1_800_000_000_000L % 1000
    val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply { timeZone = TimeZone.getTimeZone("GMT") }
    server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", format.format(Date(now + 90_000))))
    val client = client(0)
    try {
      client.search()
      fail("429 expected")
    } catch (error: TmdbException) {
      assertEquals(90_000L, error.retryAfterMillis)
    }
    assertEquals(90_000L, client.pausedForMillis())
  }

  @Test
  fun withoutAUsableRetryAfterTheClientWaitsThirtySeconds() = runBlocking<Unit> {
    server.enqueue(MockResponse().setResponseCode(429))
    server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "soon"))
    val client = client(0)
    try {
      client.search()
    } catch (error: TmdbException) {
      assertEquals(30_000L, error.retryAfterMillis)
    }
    now += 31_000
    assertFalse(client.pausedForMillis() > 0)
    try {
      client.search()
    } catch (error: TmdbException) {
      assertEquals(30_000L, error.retryAfterMillis)
    }
    assertEquals(2, server.requestCount)
  }

  @Test
  fun aHugeRetryAfterIsCappedAtOneHour() = runBlocking<Unit> {
    server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "999999"))
    val client = client(0)
    try {
      client.search()
    } catch (_: TmdbException) {
    }
    assertEquals(3_600_000L, client.pausedForMillis())
  }

  @Test
  fun anAutomaticRequestThatWaitsBehindARefusalIsNotSent() = runBlocking<Unit> {
    val client = client(interval = 300)
    repeat(2) { server.enqueue(MockResponse().setResponseCode(401)) }
    val errors = (1..2).map {
      async { runCatching { client.get("search/movie", "token", SearchResponse.serializer(), automatic = true) }.exceptionOrNull() }
    }.awaitAll()
    assertEquals(listOf(401, 401), errors.map { (it as TmdbException).status })
    assertEquals(1, server.requestCount)
  }
}
