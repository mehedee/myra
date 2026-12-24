package com.mehedee.myra.tv.core.recommend

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.home.HomeGenre
import com.mehedee.myra.tv.core.home.HomeShelves
import com.mehedee.myra.tv.core.home.TitleRecord

/** A genre of a kind, with all its titles on the servers and the one whose picture stands for it. */
data class GenreShelf(val genre: String, val count: Int, val leadId: String)

/** What the Movies or Series page suggests for one evening. */
data class KindSuggestions(
  /** The titles of the hero, one at a time and the best first. */
  val picks: List<DiscoveryItem>,
  /** Rows of at least [KindDiscovery.MINIMUM] titles. A title is in one row only, and the first pick is in none. */
  val rows: List<DiscoveryRow>,
  val genres: List<GenreShelf>,
)

/**
 * Ranks the films or the series for their own page: the picks of the hero, rows by reason, and the genres.
 * It takes scores, matches and reasons from [Discovery], and what may be suggested from [HomeShelves].
 */
object KindDiscovery {
  const val MINIMUM = 6
  const val GENRE_ROWS = 4
  const val BECAUSE_ROWS = 2
  /** The running time under which a film counts as short. */
  const val SHORT_MINUTES = 100
  const val GEM_RATING = 7.3
  val GEM_VOTES = 50..1_500

  const val TOP_PICKS = "topPicks"
  const val BECAUSE = "because:"
  const val RATED = "rated"
  const val NEW = "new"
  const val SHORT = "short"
  const val GEMS = "gems"
  const val GENRE = "genre:"

  /** Seeds that are tried until two of them have enough titles. */
  private const val SEEDS = 8

  /** The genres of a title under their film names, each once. */
  fun genres(record: TitleRecord): List<String> {
    val own = record.traits.genres
    return if (own.all { HomeGenre.canonical(it) == it }) own else own.map(HomeGenre::canonical).distinct()
  }

  fun build(
    kind: Kind,
    discovery: Discovery,
    shelves: HomeShelves,
    personal: EntertainmentPersonalData,
    context: MyraViewingContext,
    /** Titles that are half watched. Continue Watching has them. */
    started: Set<String> = emptySet(),
  ): KindSuggestions {
    val turnedDown = discovery.excludedFilms()
    val pool = shelves.suggestible.filter {
      it.kind == kind && it.id !in started && !discovery.isExcluded(it) && Discovery.filmKey(it) !in turnedDown
    }
    val picks = picks(kind, pool, discovery, shelves, personal, context)
    val first = picks.firstOrNull()?.id
    return KindSuggestions(
      picks.map { discovery.item(it) },
      rows(kind, pool.filter { it.id != first }, discovery),
      genreShelves(kind, discovery.records, shelves.suggestible),
    )
  }

  private fun Discovery.item(record: TitleRecord) = DiscoveryItem(record.id, match(record), reason(record))

  /** Those with a picture and a good rating first. The others follow, so that a small library has picks too. */
  private fun picks(
    kind: Kind, pool: List<TitleRecord>, discovery: Discovery, shelves: HomeShelves,
    personal: EntertainmentPersonalData, context: MyraViewingContext,
  ): List<TitleRecord> {
    val (good, others) = pool.partition(shelves::suitsHero)
    fun ranked(from: List<TitleRecord>, limit: Int): List<TitleRecord> {
      if (from.isEmpty() || limit <= 0) return emptyList()
      val ids = from.mapTo(HashSet()) { it.id }
      fun ranked(context: MyraViewingContext) =
        MyraRecommender.recommend(discovery.records, personal, context.copy(kind = kind), limit, discovery.checkCancelled) { it.id in ids }.map { it.record }
      // The evening's length orders the picks, and must not end them.
      val fitting = ranked(context)
      if (fitting.size >= limit) return fitting
      return (fitting + ranked(context.copy(availableMinutes = TitleRecord.MAXIMUM_MINUTES))).distinctBy { it.id }.take(limit)
    }
    val best = ranked(good, PickSession.LIMIT)
    return best + if (best.size >= MINIMUM) emptyList() else ranked(others, PickSession.LIMIT - best.size)
  }

  private fun rows(kind: Kind, pool: List<TitleRecord>, discovery: Discovery): List<DiscoveryRow> {
    val used = HashSet<String>()
    val rows = ArrayList<DiscoveryRow>()
    fun emit(id: String, title: String, ordered: Sequence<TitleRecord>): Boolean {
      val picked = ordered.filter { it.id !in used }.take(Discovery.ROW_LENGTH).toList()
      if (picked.size < MINIMUM) return false
      picked.forEach { used.add(it.id) }
      rows.add(DiscoveryRow(id, title, picked.map { discovery.item(it) }))
      return true
    }
    val byTaste = discovery.byPersonalScore(pool)

    emit(TOP_PICKS, "Top picks for you", byTaste.asSequence())
    var because = 0
    for (id in discovery.seeds(SEEDS) { it.kind == kind }) {
      if (because == BECAUSE_ROWS) break
      val seed = discovery.records.first { it.id == id }
      val verb = if (discovery.thumb(id) == Thumb.LOVE) "loved" else "watched"
      val similar = discovery.bySimilarity(seed, pool.asSequence(), Discovery.SEED_SIMILARITY)
      if (emit(BECAUSE + id, "Because you $verb ${seed.displayName}", similar.asSequence())) because++
    }
    emit(
      RATED, "Highly rated, not seen yet",
      pool.filter { it.shelfRating >= HomeShelves.TOP_RATING && it.voteCount >= HomeShelves.TOP_VOTES }
        .sortedWith(discovery.comparator(DiscoverySort.TMDB_RATING)).asSequence(),
    )
    emit(
      NEW, "New on your servers",
      pool.sortedWith(
        compareByDescending<TitleRecord> { it.firstDiscovered }.thenByDescending { it.year ?: 0 }.then(discovery.standardOrder),
      ).asSequence(),
    )
    if (kind == Kind.MOVIE) emit(SHORT, "Short, under $SHORT_MINUTES min", byTaste.asSequence().filter(::isShort))
    emit(GEMS, "Hidden gems", byTaste.asSequence().filter { it.shelfRating >= GEM_RATING && it.voteCount in GEM_VOTES })
    var shown = 0
    for (genre in favourites(pool, discovery)) {
      if (shown == GENRE_ROWS) break
      if (emit(GENRE + genre, "$genre for you", byTaste.asSequence().filter { genre in genres(it) })) shown++
    }
    return rows
  }

  /** A film of unknown length is not short. */
  private fun isShort(record: TitleRecord) = record.metadataRuntime?.let { it in 1 until SHORT_MINUTES } == true

  /** The genres of [pool] that the viewer likes, the favourite first; then the largest, for a viewer without a history. */
  private fun favourites(pool: List<TitleRecord>, discovery: Discovery): List<String> {
    val sizes = HashMap<String, Int>()
    val liking = HashMap<String, Double>()
    for (record in pool) {
      for (name in genres(record)) sizes.merge(name, 1, Int::plus)
      for (name in record.genreNames) liking.merge(HomeGenre.canonical(name), discovery.genreAffinity(name.lowercase()), ::maxOf)
    }
    return sizes.keys.filter { (liking[it] ?: 0.0) >= 0 }.sortedWith(
      compareByDescending<String> { it in discovery.favourites }.thenByDescending { liking[it] ?: 0.0 }.thenByDescending { sizes.getValue(it) }.thenBy { it },
    )
  }

  /** The genres with enough titles, the largest first. The counts are of every title, World ones too. */
  private fun genreShelves(kind: Kind, records: List<TitleRecord>, suggestible: List<TitleRecord>): List<GenreShelf> {
    val sizes = HashMap<String, Int>()
    for (record in records) if (record.kind == kind) for (name in genres(record)) sizes.merge(name, 1, Int::plus)
    val members = HashMap<String, ArrayList<TitleRecord>>()
    for (record in suggestible) if (record.kind == kind) for (name in genres(record)) members.getOrPut(name) { ArrayList() }.add(record)
    val used = HashSet<String>()
    // A picture first, then the title that most viewers know.
    val lead = compareByDescending<TitleRecord> { it.hasPoster }.thenByDescending { it.voteCount }.thenBy { it.id }
    return sizes.entries.filter { it.value >= MINIMUM }
      .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
      .mapNotNull { (genre, count) ->
        val all = members[genre] ?: return@mapNotNull null
        // Tiles share a picture only when they must.
        val chosen = all.filter { it.id !in used }.minWithOrNull(lead)?.takeIf { it.hasPoster } ?: all.minWith(lead)
        used.add(chosen.id)
        GenreShelf(genre, count, chosen.id)
      }
  }
}
