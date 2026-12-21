package com.mehedee.myra.tv.core.recommend

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.home.DiscoveryFacts
import com.mehedee.myra.tv.core.home.IdSet
import com.mehedee.myra.tv.core.home.TitleRecord
import com.mehedee.myra.tv.core.home.TitleRecordFactory
import com.mehedee.myra.tv.core.home.title
import com.mehedee.myra.tv.core.home.version
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryScaleTest {
  private val random = Random(1)
  private val genres = listOf("drama", "comedy", "action", "crime", "horror", "romance", "family", "thriller")

  private fun ids(count: Int, range: Int) = IdSet.of(List(count) { 1 + random.nextInt(range) })

  private val records: List<TitleRecord> = run {
    val base = TitleRecordFactory().record(title("x", id = "x", versions = listOf(version("x.mkv"))))
    (1..5_000).map {
      // Every seventh title has genres only, so that the genre stand-ins are used too.
      val bare = it % 7 == 0
      base.copy(
        id = "t$it", displayName = "Title $it", genres = List(1 + random.nextInt(3)) { genres.random(random) }.distinct(),
        metadataRating = 7.0, voteCount = 100, providerId = it,
        facts = if (bare) DiscoveryFacts.NONE else DiscoveryFacts(ids(10, 800), ids(8, 3_000), ids(1, 500), ids(10, 5_000)),
      )
    }
  }
  private val personal = EntertainmentPersonalData(watched = (1..400).map { "t${it * 3}" }.toSet())

  @Test fun theIndexFindsWhatComparingEveryPairFinds() {
    val discovery = Discovery(records, personal, 0)
    val positives = records.filter { it.id in personal.watched }.sortedBy { it.id }
    for (candidate in records) {
      var best: TitleRecord? = null
      var score = 0.0
      for (positive in positives) {
        if (positive.id == candidate.id) continue
        val similar = Discovery.similarity(positive, candidate)
        if (similar > score) {
          best = positive
          score = similar
        }
      }
      val found = discovery.closest(candidate)
      assertEquals(candidate.id, best?.id, found.title?.id)
      assertEquals(candidate.id, score, found.similarity, 0.0)
    }
  }

  @Test fun rowsOfFiveThousandTitlesAreQuick() {
    val start = System.nanoTime()
    val rows = Discovery(records, personal, 0, 1).rows()
    val millis = (System.nanoTime() - start) / 1_000_000
    println("Discovery rows, 5000 titles: $millis ms")
    assertTrue(rows.isNotEmpty())
    // Generous: it guards against a return to quadratic work on a slow machine, not a benchmark.
    assertTrue("$millis ms", millis < 20_000)
  }

  /** The worst case of the index: one keyword on every title, so every posting list is long. */
  @Test fun aKeywordSharedByEveryTitleStaysQuick() {
    val base = records.first()
    val all = (1..17_000).map {
      base.copy(
        id = "s$it", providerId = it, genres = listOf(genres[it % genres.size]),
        facts = DiscoveryFacts(keywords = IdSet.of(listOf(1))),
      )
    }
    val watched = EntertainmentPersonalData(watched = (1..2_000).map { "s$it" }.toSet())
    val start = System.nanoTime()
    val discovery = Discovery(all, watched, 0)
    for (record in all) discovery.closest(record)
    val millis = (System.nanoTime() - start) / 1_000_000
    println("Shared keyword, 17000 titles and 2000 positives: $millis ms")
    assertEquals("s1", discovery.closest(all[8]).title?.id)
    assertTrue("$millis ms", millis < 30_000)
  }

  @Test fun aLongPostingListIsCancelledInside() {
    var cancelled = false
    val positives = (1..5_000).map {
      records.first().copy(id = "p$it", facts = DiscoveryFacts(keywords = IdSet.of(listOf(1))))
    }
    var checks = 0
    val index = SimilarityIndex(positives) {
      if (cancelled) {
        checks++
        throw IllegalStateException()
      }
    }
    cancelled = true
    assertThrows(IllegalStateException::class.java) {
      index.closest(records.first().copy(id = "c", facts = DiscoveryFacts(keywords = IdSet.of(listOf(1)))))
    }
    assertEquals(1, checks)
  }

  @Test fun aCancelledPassStops() {
    var calls = 0
    assertThrows(IllegalStateException::class.java) {
      Discovery(records, personal, 0) { check(++calls < 100) }.rows()
    }
    assertEquals(100, calls)
  }
}
