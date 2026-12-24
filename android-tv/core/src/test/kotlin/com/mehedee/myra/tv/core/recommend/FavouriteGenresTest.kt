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

/** What counts as watching a genre, and genres the viewer named as favourites. */
class FavouriteGenresTest {
  private val now = 1_700_000_000_000
  private val zone = ZoneId.of("UTC")
  private val base = TitleRecordFactory().record(title("x", id = "x", versions = listOf(version("x.1080p.mkv"))))

  private fun film(n: Int, genre: String, rating: Double = 7.1) = base.copy(
    id = "movie$n", displayName = "Title $n", providerId = n, metadataRating = rating, voteCount = 5_000, metadataRuntime = 100,
    runtimeMinutes = 100, minutesNeeded = 100, genres = listOf(genre.lowercase()), genreNames = listOf(genre), hasPoster = true,
    hasBackdrop = true, height = 1080, traits = base.traits.copy(genres = listOf(genre), language = "en", years = listOf("2020")),
  )

  private fun TitleRecord.stoppedAfter(minutes: Int) = copy(playedAt = now, resumePlayed = now, minutesNeeded = 100 - minutes)

  private fun discovery(records: List<TitleRecord>, watched: Set<String> = emptySet(), favourites: Set<String> = emptySet()) =
    Discovery(records, EntertainmentPersonalData(watched = watched), now, zone = zone, favourites = favourites)

  @Test fun aFilmThatWasOnlyTriedSaysNothingAboutTaste() {
    val tried = discovery((1..5).map { film(it, "Drama").stoppedAfter(4) } + film(9, "Drama"))
    assertEquals(0.0, tried.genreAffinity("drama"), 0.0)
    assertEquals(1.0, discovery(listOf(film(1, "Drama").stoppedAfter(40))).genreAffinity("drama"), 0.0)
  }

  @Test fun oftenNeedsThreeWatchedTitles() {
    val records = (1..9).map { film(it, "Drama") }
    assertFalse(discovery(records, setOf("movie1", "movie2")).isOftenWatched("drama"))
    assertTrue(discovery(records, setOf("movie1", "movie2", "movie3")).isOftenWatched("drama"))
  }

  @Test fun everyPickAndTopRowIsAFavouriteWhateverWasWatched() {
    // The other genre is watched, better rated and more common.
    val records = (1..200).map { film(it, "Drama", 8.9) } + (201..400).map { film(it, "Thriller", 7.2) }
    val personal = EntertainmentPersonalData(watched = (1..20).map { "movie$it" }.toSet())
    val filters = HomeFilters(favourites = setOf("Thriller"))
    val context = MyraViewingContext.of(personal, now, zone).copy(favourites = filters.favourites)
    val shelves = HomeShelves(records, personal, filters, 2026)
    val page = KindDiscovery.build(
      Kind.MOVIE, Discovery(records, personal, now, 1, zone, filters.favourites), shelves, personal, context,
    )
    fun isThriller(id: String) = id.removePrefix("movie").toInt() > 200
    assertTrue(page.picks.all { isThriller(it.id) })
    assertTrue(page.rows.first().items.all { isThriller(it.id) })
    assertEquals("Thriller for you", page.rows.first { it.id.startsWith(KindDiscovery.GENRE) }.title)
    assertTrue(isThriller(shelves.hero(context)!!))
    val home = Discovery(records, personal, now, 1, zone, filters.favourites).rows()
    assertTrue(home.first().items.all { isThriller(it.id) })
    assertEquals("Thriller for You", home.first { it.id.startsWith("genre:") }.title)
    // A mood is a choice for now: the favourites do not go first.
    val calm = context.copy(mood = MyraMood.COSY)
    assertFalse(isThriller(MyraRecommender.recommend(records, personal, calm, 1).single().id))
  }

  @Test fun withoutAFavouriteLeftTheOthersFollow() {
    val records = (1..10).map { film(it, "Drama") } + film(11, "Thriller")
    val found = MyraRecommender.recommend(
      records, EntertainmentPersonalData(), MyraViewingContext(now, zone, favourites = setOf("Thriller")), 5,
    )
    assertEquals("movie11", found.first().id)
    assertEquals(5, found.size)
    assertEquals("Thriller, your favourite", found.first().reasons.first())
  }

  @Test fun aRealThrillerGoesBeforeAComedyOrDramaWithThatLabel() {
    fun of(vararg genres: String) = film(1, "Thriller").copy(genres = genres.map { it.lowercase() }, genreNames = genres.toList())
    val taste = discovery(emptyList(), favourites = setOf("Thriller"))
    // Se7en, North by Northwest, Gone Girl, The Silence of the Lambs.
    assertEquals(2, taste.favouriteRank(of("Crime", "Mystery", "Thriller")))
    assertEquals(2, taste.favouriteRank(of("Adventure", "Thriller")))
    assertEquals(2, taste.favouriteRank(of("Mystery", "Thriller", "Drama")))
    assertEquals(2, taste.favouriteRank(of("Crime", "Drama", "Thriller")))
    // After Hours, The Mauritanian.
    assertEquals(1, taste.favouriteRank(of("Comedy", "Thriller", "Drama")))
    assertEquals(1, taste.favouriteRank(of("Drama", "Thriller")))
    assertEquals(0, taste.favouriteRank(of("Drama")))
    assertEquals(2, discovery(emptyList(), favourites = setOf("Thriller", "Comedy")).favouriteRank(of("Comedy", "Thriller")))
  }

  @Test fun aSeriesHasAFavouriteUnderItsJoinedName() {
    val show = film(1, "Action & Adventure").copy(kind = Kind.SERIES)
    assertEquals("Action", discovery(listOf(show), favourites = setOf("Action")).favouriteOf(show))
  }
}
