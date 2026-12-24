package com.mehedee.myra.tv.core.recommend

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.home.HomeGenre
import com.mehedee.myra.tv.core.home.IdSet
import com.mehedee.myra.tv.core.home.TitleRecord
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/** One card of a discovery row. */
data class DiscoveryItem(val id: String, val match: Int, val reason: String)

/** [id] is "topPicks", "because:<title id>", "genre:<genre>" or "shortOnTime". */
data class DiscoveryRow(val id: String, val title: String, val items: List<DiscoveryItem>)

/**
 * Discovery v2: taste profile, personal score, similarity and rows, as `docs/discovery-v2/spec.md`
 * defines them. Sums are evaluated in the order written there, so that every platform gets the same
 * numbers. Holds one moment of the library and the personal data: build a new one after a change.
 * Not thread-safe. Nothing here leaves the device.
 */
class Discovery(
  records: Iterable<TitleRecord>,
  private val personal: EntertainmentPersonalData,
  /** Epoch milliseconds. */
  val now: Long,
  /** The local evening's epoch day; null leaves the jitter term out. */
  private val jitterSeed: Long? = null,
  /** Where 5 in the morning is, for "Not tonight". */
  zone: ZoneId = ZoneId.systemDefault(),
  /** Genres the viewer named as favourites, as [HomeGenre] writes them. They come first, whatever was watched. */
  val favourites: Set<String> = emptySet(),
  /** The moment that ages count from. Pages that share it, the library, the favourites and the personal data show one [match]. */
  private val scoredAt: Long = now,
  /** Called inside the long loops; throws to give up, as `Job.ensureActive` does. */
  internal val checkCancelled: () -> Unit = {},
) {
  /** In catalogue order. */
  val records: List<TitleRecord> = records as? List<TitleRecord> ?: records.toList()

  private val byId: Map<String, TitleRecord> by lazy {
    HashMap<String, TitleRecord>(this.records.size * 2).also { map -> for (r in this.records) map.putIfAbsent(r.id, r) }
  }
  private val thumbs: Map<String, Thumb> = personal.effectiveThumbs()

  /** Marked watched, or played to the end. */
  val watched: Set<String> =
    HashSet(personal.watched).also { set -> for (r in this.records) if (r.completed) set.add(r.id) }

  /** "Not tonight" titles: for 18 hours, and at least until the next 5 in the morning. */
  val dismissed: Set<String> = personal.recommendationFeedback?.activeDismissals(now, zone).orEmpty()

  fun thumb(id: String): Thumb? = thumbs[id]

  private val favouriteKeys: Map<String, String> = favourites.flatMap { name ->
    HomeGenre.namesOf(name).map { it.lowercase() to name }
  }.toMap()

  /**
   * How well [record] fits the favourite genres: 2 for one that is mainly that, 1 for one that has it among
   * others, 0 for none. TMDB also calls many comedies and dramas thrillers; those come after the real ones.
   */
  fun favouriteRank(record: TitleRecord): Int {
    val key = record.genres.firstOrNull(favouriteKeys::containsKey) ?: return 0
    if (key !in DARK) return 2
    val genres = record.genres
    if (genres.any { it in LIGHT && it !in favouriteKeys }) return 1
    val leansToDrama = "drama" in genres && "drama" !in favouriteKeys && genres.indexOf("drama") < genres.indexOf(key)
    return if (leansToDrama && genres.none { it != key && it in TENSE }) 1 else 2
  }

  /** The favourite genre that [record] has, as the viewer chose it; null for none. */
  fun favouriteOf(record: TitleRecord): String? =
    if (favouriteKeys.isEmpty()) null else record.genres.firstNotNullOfOrNull(favouriteKeys::get)

  fun isExcluded(record: TitleRecord): Boolean =
    record.id in watched || thumbs[record.id] == Thumb.DOWN || record.id in dismissed

  /** [filmKey]s with an excluded release: another release of that film is that film too. */
  fun excludedFilms(): Set<String> = records.filter(::isExcluded).mapNotNullTo(HashSet(), ::filmKey)

  /** [filmKey]s with a release thumbed down or dismissed; watched alone does not count. */
  fun turnedDownFilms(): Set<String> =
    records.filter { thumbs[it.id] == Thumb.DOWN || it.id in dismissed }.mapNotNullTo(HashSet(), ::filmKey)

  fun effectiveRuntime(record: TitleRecord): Int = Companion.effectiveRuntime(record)

  /** Weighted rating, then title, then id: breaks every tie. */
  val standardOrder: Comparator<TitleRecord> = Comparator { a, b ->
    var result = weightedRating(b).compareTo(weightedRating(a))
    if (result == 0) result = sortTitle(a).compareTo(sortTitle(b))
    if (result == 0) result = a.id.compareTo(b.id)
    result
  }

  private val titleKeys = HashMap<String, String>()
  private fun sortTitle(record: TitleRecord) = titleKeys.getOrPut(record.id) { titleKey(record) }

  // Taste profile

  private class Profile(
    val genres: Map<String, Double>,
    val keywords: Map<Int, Double>,
    val cast: Map<Int, Double>,
    val directors: Map<Int, Double>,
    /** How many titles of each genre were really watched. */
    val seen: Map<String, Int>,
  )

  private val profile: Profile by lazy {
    val genres = HashMap<String, Double>()
    val keywords = HashMap<Int, Double>()
    val cast = HashMap<Int, Double>()
    val directors = HashMap<Int, Double>()
    val seen = HashMap<String, Int>()
    fun <K> MutableMap<K, Double>.add(key: K, weight: Double) { this[key] = (this[key] ?: 0.0) + weight }
    for (record in this.records) {
      checkCancelled()
      var weight = 0.0
      if (record.id in watched) weight += 1.0
      val played = record.playedAt != null && !isOnlyTried(record)
      if (played) weight += 0.5
      if (played || record.id in watched) for (genre in record.genres) seen.merge(genre, 1, Int::plus)
      weight += when (thumbs[record.id]) {
        Thumb.LOVE -> 3.0
        Thumb.UP -> 2.0
        Thumb.DOWN -> -2.0
        null -> 0.0
      }
      if (weight == 0.0) continue
      for (genre in record.genres) genres.add(genre, weight)
      val facts = record.facts
      for (i in 0 until facts.keywords.size) keywords.add(facts.keywords[i], weight)
      for (i in 0 until facts.cast.size) cast.add(facts.cast[i], weight)
      for (i in 0 until facts.directors.size) directors.add(facts.directors[i], weight)
    }
    fun <K> normalised(raw: Map<K, Double>): Map<K, Double> {
      val maximum = raw.values.maxOfOrNull { abs(it) } ?: 0.0
      return if (maximum == 0.0) emptyMap() else raw.mapValues { it.value / maximum }
    }
    Profile(normalised(genres), normalised(keywords), normalised(cast), normalised(directors), seen)
  }

  /** A favourite genre is liked fully, whatever was watched. */
  fun genreAffinity(genre: String): Double = if (genre in favouriteKeys) 1.0 else profile.genres[genre] ?: 0.0

  /** The affinity is relative, so one film makes its genres the top ones. "Often" needs [OFTEN] titles. */
  internal fun isOftenWatched(genre: String): Boolean = (profile.seen[genre] ?: 0) >= OFTEN && (profile.genres[genre] ?: 0.0) >= 0.5

  /** Every affinity, keyed "family:feature". */
  fun affinities(): Map<String, Double> = buildMap {
    for ((key, value) in profile.genres) put("genre:$key", value)
    for ((key, value) in profile.keywords) put("keyword:$key", value)
    for ((key, value) in profile.cast) put("cast:$key", value)
    for ((key, value) in profile.directors) put("director:$key", value)
  }

  /** The mean of the three highest affinities among the features. */
  private fun familyAffinity(values: DoubleArray): Double {
    if (values.isEmpty()) return 0.0
    values.sort()
    val count = minOf(TOP, values.size)
    var sum = 0.0
    for (i in 0 until count) sum += values[values.size - 1 - i]
    return sum / count
  }

  private fun familyAffinity(ids: IdSet, affinity: Map<Int, Double>): Double =
    familyAffinity(DoubleArray(ids.size) { affinity[ids[it]] ?: 0.0 })

  /** -1 to 1. */
  fun taste(record: TitleRecord): Double {
    val facts = record.facts
    var sum = 0.45 * familyAffinity(DoubleArray(record.genres.size) { genreAffinity(record.genres[it]) })
    sum += 0.25 * familyAffinity(facts.keywords, profile.keywords)
    sum += 0.15 * familyAffinity(facts.cast, profile.cast)
    sum += 0.15 * familyAffinity(facts.directors, profile.directors)
    return sum
  }

  // Similarity and score

  /** Watched or thumbed up or loved, and not thumbed down. In id order. */
  private val positives: List<TitleRecord> by lazy {
    byId.values.filter { thumbs[it.id] != Thumb.DOWN && (it.id in watched || thumbs[it.id]?.isPositive == true) }
      .sortedBy { it.id }
  }

  private val index: SimilarityIndex by lazy { SimilarityIndex(positives, checkCancelled) }
  private val closestMatches = HashMap<String, Closest>()

  /** The positive title most like [record], other than itself; ties go to the smaller id. */
  internal fun closest(record: TitleRecord): Closest =
    closestMatches.getOrPut(record.id) {
      checkCancelled()
      index.closest(record)
    }

  private val scores = HashMap<String, Double>()

  fun personalScore(record: TitleRecord): Double = scores.getOrPut(record.id) {
    val age = (scoredAt - record.latestDiscovered) / 1000.0 / DAY_SECONDS
    var score = 0.40 * ((taste(record) + 1.0) / 2.0)
    score += 0.30 * closest(record).similarity
    score += 0.20 * (weightedRating(record) / 10.0)
    score += 0.10 * (1.0 - age / RECENCY_DAYS).coerceIn(0.0, 1.0)
    if (jitterSeed != null) score += 0.05 * (jitter(record.id, jitterSeed) / 1000.0)
    score
  }

  /** 50 to 99. */
  fun match(record: TitleRecord): Int {
    val x = ((personalScore(record) - 0.25) / 0.5).coerceIn(0.0, 1.0)
    return floor(50.0 + 49.0 * x + 0.5).toInt()
  }

  /** The one line under a card. */
  fun reason(record: TitleRecord): String {
    val (positive, similar) = closest(record)

    if (positive != null && similar >= REASON_SIMILARITY) {
      val verb = if (thumbs[positive.id]?.isPositive == true) "liked" else "watched"
      return "Because you $verb ${positive.displayName}"
    }
    favouriteOf(record)?.let { return favouriteReason(it) }
    val often = record.genres.filter(::isOftenWatched).minWithOrNull(compareByDescending<String>(::genreAffinity).thenBy { it })
    if (often != null) return "You often watch $often"
    val rating = record.metadataRating
    if (rating != null && weightedRating(record) >= 7.5) {
      val tenths = floor(rating * 10 + 0.5).toLong()
      return "Rated ${tenths / 10}.${tenths % 10} on TMDB"
    }
    if (now - record.latestDiscovered < NEW_MILLIS) return "New in your library"
    return "Unwatched in your library"
  }

  internal fun byPersonalScore(records: List<TitleRecord>): List<TitleRecord> =
    records.sortedWith(
      compareByDescending(::favouriteRank).thenByDescending(::personalScore).then(standardOrder),
    )

  internal fun bySimilarity(to: TitleRecord, candidates: Sequence<TitleRecord>, minimum: Double): List<TitleRecord> =
    candidates.map { checkCancelled(); it to similarity(to, it) }.filter { it.second >= minimum }
      .sortedWith { a, b ->
        val result = b.second.compareTo(a.second)
        if (result != 0) result else standardOrder.compare(a.first, b.first)
      }
      .map { it.first }.toList()

  // Rows

  /** The titles that start a "Because you" row: the latest watched or loved, at most [limit]. */
  fun seeds(limit: Int = SEEDS, eligible: (TitleRecord) -> Boolean = { true }): List<String> =
    byId.values.filter { thumbs[it.id] != Thumb.DOWN && (it.id in watched || thumbs[it.id] == Thumb.LOVE) && eligible(it) }
      .sortedWith(compareByDescending<TitleRecord> { it.playedAt ?: Long.MIN_VALUE }.thenBy { it.id })
      .take(limit).map { it.id }

  /**
   * The Home rows in order. A title appears in one row only. [eligible] narrows the pool, for what
   * a platform keeps off Home; taste and seeds still come from every record.
   */
  fun rows(
    rowLength: Int = ROW_LENGTH,
    minimumItems: Int = MINIMUM_ROW_ITEMS,
    eligible: (TitleRecord) -> Boolean = { true },
  ): List<DiscoveryRow> {
    val used = HashSet<String>()
    val rows = ArrayList<DiscoveryRow>()
    val pool = byId.let { records.filter { !isExcluded(it) && eligible(it) } }

    fun emit(id: String, title: String, ordered: List<TitleRecord>): Boolean {
      val picked = ordered.asSequence().filter { it.id !in used }.take(rowLength).toList()
      if (picked.size < minimumItems) return false
      picked.forEach { used.add(it.id) }
      rows.add(DiscoveryRow(id, title, picked.map { DiscoveryItem(it.id, match(it), reason(it)) }))
      return true
    }

    emit("topPicks", "Top Picks for You", byPersonalScore(pool))
    for (id in seeds()) {
      val seed = byId.getValue(id)
      val verb = if (thumbs[id] == Thumb.LOVE) "loved" else "watched"
      emit(
        "because:$id", "Because you $verb ${seed.displayName}",
        bySimilarity(seed, pool.asSequence().filter { it.id != id }, SEED_SIMILARITY),
      )
    }
    var shown = 0
    val genres = (profile.genres.filterValues { it > 0 }.keys + favouriteKeys.keys)
      .sortedWith(compareByDescending<String> { it in favouriteKeys }.thenByDescending(::genreAffinity).thenBy { it })
    for (genre in genres) {
      if (shown == GENRE_ROWS) break
      val candidates = byPersonalScore(pool.filter { genre in it.genres })
      if (emit("genre:$genre", "${genreName(genre)} for You", candidates)) shown++
    }
    emit("shortOnTime", "Short on Time", byPersonalScore(pool.filter { effectiveRuntime(it) <= SHORT_MINUTES }))
    return rows
  }

  /** The TMDB name as the first title of the library writes it. */
  private fun genreName(key: String): String =
    records.firstNotNullOfOrNull { r -> r.genreNames.firstOrNull { it.lowercase() == key } } ?: key

  /** The detail page's row: watched titles may appear, thumbed down and dismissed ones not. */
  fun moreLikeThis(
    record: TitleRecord,
    limit: Int = ROW_LENGTH,
    eligible: (TitleRecord) -> Boolean = { true },
  ): List<String> =
    bySimilarity(
      record,
      records.asSequence().filter {
        it.id != record.id && thumbs[it.id] != Thumb.DOWN && it.id !in dismissed && eligible(it)
      },
      MORE_LIKE_THIS_SIMILARITY,
    ).take(limit).map { it.id }

  companion object {
    const val ROW_LENGTH = 20
    const val MINIMUM_ROW_ITEMS = 4
    const val GENRE_ROWS = 5
    const val SHORT_MINUTES = 100
    private const val SEEDS = 3
    private const val OFTEN = 3
    private val DARK = setOf("thriller", "horror", "crime", "mystery")
    private val TENSE = DARK + setOf("action", "science fiction", "war")
    private val LIGHT = setOf("comedy", "family", "animation", "romance", "music")
    /** A film stopped before this share of it was only tried, and says nothing about taste. */
    private const val TRIED = 0.2
    private const val TOP = 3
    internal const val SEED_SIMILARITY = 0.20
    private const val MORE_LIKE_THIS_SIMILARITY = 0.10
    private const val REASON_SIMILARITY = 0.30
    private const val TMDB_BONUS = 0.10
    private const val MOVIE_ESTIMATE = 110
    private const val EPISODE_ESTIMATE = 45
    private const val DAY_SECONDS = 86_400.0
    private const val RECENCY_DAYS = 180.0
    private const val NEW_MILLIS = 14 * 86_400_000L

    /** The TMDB film or show of a record, which its other releases share; null without a match. */
    fun filmKey(record: TitleRecord): String? =
      record.providerId.takeIf { it > 0 }?.let { "${record.kind.id}|$it" }

    fun favouriteReason(genre: String) = "$genre, your favourite"

    private fun isOnlyTried(record: TitleRecord): Boolean {
      if (record.kind != Kind.MOVIE || record.completed || record.resumePlayed == null) return false
      val length = record.runtimeMinutes ?: return false
      val left = record.minutesNeeded ?: return false
      return length > 0 && 1 - left.toDouble() / length < TRIED
    }

    fun titleKey(record: TitleRecord): String = record.displayName.lowercase(Locale.ROOT)

    /** The TMDB runtime, else an estimate, so that no title is dropped for an unknown one. */
    fun effectiveRuntime(record: TitleRecord): Int =
      record.metadataRuntime ?: if (record.kind == Kind.MOVIE) MOVIE_ESTIMATE else EPISODE_ESTIMATE

    /** TMDB rating weighted by its votes; 0 without metadata. */
    fun weightedRating(record: TitleRecord): Double {
      val rating = record.metadataRating ?: return 0.0
      val votes = record.voteCount.toDouble()
      return (votes * rating + 50 * 6.5) / (votes + 50)
    }

    private fun jaccard(shared: Int, a: Int, b: Int): Double {
      val union = a + b - shared
      return if (union == 0) 0.0 else shared.toDouble() / union
    }

    private fun overlap(shared: Int, a: Int, b: Int): Double =
      if (a == 0 || b == 0) 0.0 else shared.toDouble() / minOf(a, b)

    /** 0 to 1. The TMDB bonus reads [a]'s lists, so the order matters. */
    fun similarity(a: TitleRecord, b: TitleRecord): Double {
      val x = a.facts
      val y = b.facts
      return similarity(
        a, b, x.keywords.shared(y.keywords), x.cast.shared(y.cast), x.directors.shared(y.directors),
        b.providerId in x.related,
      )
    }

    /** [similarity] with the shared counts already known; [related] is whether [a] lists [b]. */
    internal fun similarity(
      a: TitleRecord, b: TitleRecord, keywords: Int, cast: Int, directors: Int, related: Boolean,
    ): Double {
      if (a.id == b.id) return 1.0
      var genres = 0
      for (genre in a.genres) if (genre in b.genres) genres++
      val x = a.facts
      val y = b.facts
      var score = 0.35 * jaccard(genres, a.genres.size, b.genres.size)
      score += 0.30 * jaccard(keywords, x.keywords.size, y.keywords.size)
      score += 0.15 * overlap(cast, x.cast.size, y.cast.size)
      score += 0.10 * overlap(directors, x.directors.size, y.directors.size)
      // TMDB ids are only unique within a kind.
      if (related && a.hasMetadata && b.hasMetadata && a.kind == b.kind) score += TMDB_BONUS
      return minOf(score, 1.0)
    }

    /** FNV-1a of the id, so ordering is reproducible for a seed. 0 to 999. */
    fun jitter(id: String, seed: Long): Long {
      var hash = -3750763034362895579L xor seed // 0xcbf29ce484222325
      for (byte in id.toByteArray()) {
        hash = hash xor (byte.toLong() and 0xFF)
        hash *= 0x100000001b3L
      }
      return java.lang.Long.remainderUnsigned(hash, 1000)
    }
  }
}
