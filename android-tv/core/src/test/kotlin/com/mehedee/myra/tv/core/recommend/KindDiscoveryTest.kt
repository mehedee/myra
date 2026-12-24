package com.mehedee.myra.tv.core.recommend

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.home.HomeFilters
import com.mehedee.myra.tv.core.home.HomeShelves
import com.mehedee.myra.tv.core.home.TitleRecord
import com.mehedee.myra.tv.core.home.TitleRecordFactory
import com.mehedee.myra.tv.core.home.title
import com.mehedee.myra.tv.core.home.version
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The picks, rows and genres of the Movies and Series pages. */
class KindDiscoveryTest {
  private val now = 1_700_000_000_000
  private val zone = ZoneId.of("UTC")
  private val base = TitleRecordFactory().record(title("x", id = "x", versions = listOf(version("x.1080p.mkv"))))

  private fun film(
    n: Int, genre: String = "Drama", rating: Double = 7.1, votes: Int = 5_000, minutes: Int? = 120, kind: Kind = Kind.MOVIE,
    language: String = "en",
  ): TitleRecord = base.copy(
    id = "${kind.id}$n", kind = kind, displayName = "Title $n", providerId = n, metadataRating = rating, voteCount = votes,
    metadataRuntime = minutes, genres = listOf(genre.lowercase()), genreNames = listOf(genre), hasPoster = true, hasBackdrop = true,
    height = 1080, traits = base.traits.copy(genres = listOf(genre), language = language, years = listOf("2020")),
  )

  private fun build(
    records: List<TitleRecord>, personal: EntertainmentPersonalData = EntertainmentPersonalData(), kind: Kind = Kind.MOVIE,
    started: Set<String> = emptySet(),
  ): KindSuggestions = KindDiscovery.build(
    kind, Discovery(records, personal, now, 1, zone), HomeShelves(records, personal, HomeFilters(), 2026), personal,
    MyraViewingContext.of(personal, now, zone), started,
  )

  private fun KindSuggestions.row(id: String) = rows.firstOrNull { it.id == id }

  @Test fun aTitleIsInOneRowAndTheFirstPickInNone() {
    val found = build((1..200).map { film(it, listOf("Drama", "Comedy", "Action")[it % 3], minutes = 80 + it % 60) })
    val ids = found.rows.flatMap { row -> row.items.map { it.id } }
    assertEquals(ids.size, ids.toSet().size)
    assertFalse(found.picks.first().id in ids)
    assertTrue(found.rows.all { it.items.size in KindDiscovery.MINIMUM..Discovery.ROW_LENGTH })
    assertEquals("Top picks for you", found.rows.first().title)
  }

  @Test fun rowsUnderSixAreLeftOut() {
    val plain = (1..40).map { film(it) }
    assertEquals(null, build(plain + (41..45).map { film(it, minutes = 90) }).row(KindDiscovery.SHORT))
    val short = build(plain + (41..90).map { film(it, minutes = 90) }).row(KindDiscovery.SHORT)
    assertTrue(short!!.items.all { it.id.removePrefix("movie").toInt() > 40 })
  }

  @Test fun highlyRatedAndHiddenGemsKeepTheirRules() {
    val found = build(
      (1..60).map { film(it) } + (61..85).map { film(it, rating = 8.4) } + (100..130).map { film(it, rating = 7.6, votes = 200) } +
        (200..210).map { film(it, rating = 9.9, votes = 3) },
    )
    val number = { item: DiscoveryItem -> item.id.removePrefix("movie").toInt() }
    found.row(KindDiscovery.RATED)?.let { row -> assertTrue(row.items.all { number(it) in 61..85 }) }
    found.row(KindDiscovery.GEMS)?.let { row -> assertTrue(row.items.all { number(it) in 100..130 }) }
    assertTrue(found.row(KindDiscovery.RATED) != null || found.row(KindDiscovery.GEMS) != null)
  }

  @Test fun watchedStartedWorldAndOtherKindsAreNotSuggested() {
    val records = (1..30).map { film(it) } + (31..40).map { film(it, language = "hi") } + (41..60).map { film(it, kind = Kind.SERIES) }
    val found = build(records, EntertainmentPersonalData(watched = setOf("movie1")), started = setOf("movie2"))
    val shown = (found.picks + found.rows.flatMap { it.items }).map { it.id }.toSet()
    assertEquals((3..30).map { "movie$it" }.toSet(), shown + found.picks.map { it.id })
    // The genre tile counts everything of its page, World titles too.
    assertEquals(listOf(GenreShelf("Drama", 40, found.genres.single().leadId)), found.genres)
    assertTrue(build(records, kind = Kind.SERIES).picks.all { it.id.startsWith("series") })
  }

  @Test fun becauseRowsComeFromTitlesOfThatKindAndAreAtMostTwo() {
    val records = (1..200).map { film(it, listOf("Drama", "Comedy", "Action", "Horror")[it % 4]) } + film(500, kind = Kind.SERIES)
    val personal = EntertainmentPersonalData(watched = setOf("movie1", "movie2", "movie3", "series500"))
    val because = build(records, personal).rows.filter { it.id.startsWith(KindDiscovery.BECAUSE) }
    assertEquals(2, because.size)
    assertTrue(because.none { it.id.endsWith("series500") })
    assertTrue(because.all { it.title.startsWith("Because you watched Title ") })
  }

  @Test fun aSeriesGenreCountsUnderItsFilmName() {
    val found = build((1..12).map { film(it, "Action & Adventure", kind = Kind.SERIES) }, kind = Kind.SERIES)
    assertEquals(listOf("Action"), found.genres.map { it.genre })
  }

  @Test fun aSmallLibraryStillHasPicks() {
    val found = build((1..3).map { film(it, rating = 5.0) })
    assertEquals(3, found.picks.size)
    assertTrue(found.rows.isEmpty())
  }

  /** The size of the real library. The bound is loose. */
  @Test fun aLargeLibraryIsRankedInSeconds() {
    val genres = listOf("Drama", "Comedy", "Action", "Horror", "Thriller")
    val records = (1..31_502).map { film(it, genres[it % 5], rating = 5 + it % 40 / 10.0, votes = it % 6_000, kind = if (it % 4 == 0) Kind.SERIES else Kind.MOVIE) }
    val personal = EntertainmentPersonalData(watched = (1..300).map { "movie${it * 7}" }.toSet())
    val start = System.nanoTime()
    val found = build(records, personal)
    val millis = (System.nanoTime() - start) / 1_000_000
    println("KIND PAGE 31502 titles: $millis ms")
    assertEquals(PickSession.LIMIT, found.picks.size)
    assertTrue("$millis ms", millis < 20_000)
  }
}
