package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.core.home.SourceLibraries
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PresetSourcesTest {
  private val server = FixtureServer()
  private val down = FixtureServer()
  private val library = Library()
  private val repository = library.repository
  private val presets = listOf(
    PresetSource("Down", down.url("/gone/")),
    PresetSource("Films", server.url("/films/")),
    PresetSource("Series", server.url("/series/")),
  )

  @After
  fun close() {
    library.close()
    server.close()
    down.close()
  }

  private suspend fun add(limit: Long = 10_000) = repository.addPresetSources(presets, limit)
  private suspend fun names() = repository.sources.first().map { it.name }

  @Test
  fun oneAnsweringServerAddsAndQueuesTheWholeListOnce() = runBlocking<Unit> {
    server.publish("/films/", listOf("Heat (1995)/Heat.mkv"))
    assertTrue(add())
    assertEquals(listOf("Down", "Films", "Series"), names())
    assertEquals(repository.sources.first().map { it.id }, library.scheduler.queued)
    assertFalse(add())
    assertEquals(3, names().size)
  }

  @Test
  fun anUnreachableOrEmptyServerAddsNothingAndALaterTryStillCan() = runBlocking<Unit> {
    server.pages["/films/"] = "<html><body>Router login</body></html>"
    assertFalse(add())
    assertTrue(names().isEmpty())
    server.publish("/films/", listOf("Heat (1995)/Heat.mkv"))
    assertTrue(add())
  }

  @Test
  fun aSlowServerDoesNotHoldTheLaunch() = runBlocking<Unit> {
    server.publish("/films/", listOf("Heat (1995)/Heat.mkv"))
    server.onRequest = { Thread.sleep(3_000) }
    val started = System.nanoTime()
    assertFalse(add(limit = 200))
    assertTrue((System.nanoTime() - started) / 1_000_000 < 2_500)
  }

  @Test
  fun aListTheUserMadeOrEmptiedStaysAsItIs() = runBlocking<Unit> {
    server.publish("/films/", listOf("Heat (1995)/Heat.mkv"))
    val own = repository.addSource("Mine", server.url("/mine/"))
    assertFalse(add())
    assertEquals(listOf("Mine"), names())
    repository.removeSource(own.id)
    assertFalse(add())
    assertTrue(names().isEmpty())
  }

  @Test
  fun samOnlineAddressesAreInStoredFormAndDoNotOverlap() {
    val urls = SamOnline.sources.map { it.url }
    assertEquals(urls, urls.map(SourceAddress::normalize))
    for (a in urls) for (b in urls) assertFalse(a != b && b.startsWith(a))
    assertEquals(urls.size, urls.toSet().size)
    assertEquals(
      listOf(
        SourceLibraries.ENGLISH, SourceLibraries.ENGLISH, "TV Series", SourceLibraries.IMDB, SourceLibraries.HINDI,
        SourceLibraries.SOUTH_INDIAN, SourceLibraries.BANGLA, SourceLibraries.KOREAN, SourceLibraries.ANIMATION,
        SourceLibraries.ANIMATION, SourceLibraries.ANIMATION, "Foreign Language Movies", "Documentaries",
        SourceLibraries.THREE_D,
      ),
      SamOnline.sources.map { SourceLibraries.defaultFor(it.name, it.url) },
    )
  }
}
