package com.mehedee.myra.tv.core.recommend

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.home.TitleRecord

/** The sort keys of Discovery v2, each with its default direction. */
enum class DiscoverySort(val id: String) {
  RECOMMENDED("recommended"),
  MATCH("match"),
  YOUR_RATING("yourRating"),
  TMDB_RATING("tmdbRating"),
  RECENTLY_ADDED("recentlyAdded"),
  RELEASE_DATE("releaseDate"),
  RUNTIME("runtime"),
  TITLE("title");

  companion object {
    fun fromId(id: String): DiscoverySort? = entries.firstOrNull { it.id == id }
  }
}

/** Facets combine with AND, the values within one with OR. An empty facet does not filter. */
data class DiscoveryFilter(
  val kinds: Set<Kind> = emptySet(),
  /** TMDB genre names, any case. */
  val genres: Set<String> = emptySet(),
  /** ISO 639-1 codes. */
  val languages: Set<String> = emptySet(),
  val yearFrom: Int? = null,
  val yearTo: Int? = null,
  /** "2160p", "1080p", "720p" or "SD". */
  val qualities: Set<String> = emptySet(),
  /** Source names. */
  val sources: Set<String> = emptySet(),
  val runtimeMin: Int? = null,
  val runtimeMax: Int? = null,
  /** The TMDB vote average, unweighted. */
  val minRating: Double? = null,
  val unwatchedOnly: Boolean = false,
)

/** The records that pass [filter], in the order given. */
fun Discovery.filtered(filter: DiscoveryFilter, records: List<TitleRecord> = this.records): List<TitleRecord> {
  val genres = filter.genres.mapTo(HashSet()) { it.lowercase() }
  // Records name their standard definition releases 480p.
  val qualities = filter.qualities.mapTo(HashSet()) { if (it == "SD") "480p" else it }
  return records.filter { record ->
    val year = record.releaseDate?.take(4)?.toIntOrNull()
    val runtime = effectiveRuntime(record)
    (filter.kinds.isEmpty() || record.kind in filter.kinds) &&
      (genres.isEmpty() || record.genres.any { it in genres }) &&
      (filter.languages.isEmpty() || record.hasMetadata && record.metadataLanguage in filter.languages) &&
      (filter.yearFrom == null || year != null && year >= filter.yearFrom) &&
      (filter.yearTo == null || year != null && year <= filter.yearTo) &&
      (qualities.isEmpty() || record.traits.qualities.any { it in qualities }) &&
      (filter.sources.isEmpty() || record.traits.sources.any { it in filter.sources }) &&
      (filter.runtimeMin == null || runtime >= filter.runtimeMin) &&
      (filter.runtimeMax == null || runtime <= filter.runtimeMax) &&
      (filter.minRating == null || record.metadataRating.let { it != null && it >= filter.minRating }) &&
      !(filter.unwatchedOnly && record.id in watched)
  }
}

/**
 * The order of one sort key. [reverse] flips the primary key only; missing values stay last and
 * the tie-breaks keep their direction. [stars] are the viewer's own ratings.
 */
fun Discovery.comparator(
  sort: DiscoverySort,
  reverse: Boolean = false,
  stars: Map<String, Int> = emptyMap(),
): Comparator<TitleRecord> {
  fun <T : Comparable<T>> by(descending: Boolean, value: (TitleRecord) -> T?): Comparator<TitleRecord> =
    Comparator { a, b ->
      val x = value(a)
      val y = value(b)
      when {
        x == null -> if (y == null) 0 else 1
        y == null -> -1
        descending != reverse -> y.compareTo(x)
        else -> x.compareTo(y)
      }
    }
  return when (sort) {
    DiscoverySort.RECOMMENDED -> by(true) { favouriteOf(it) != null }.then(by(true, ::personalScore)).then(standardOrder)
    DiscoverySort.MATCH ->
      by(true, ::match).thenByDescending(::personalScore).then(standardOrder)
    DiscoverySort.YOUR_RATING -> by(true) { stars[it.id] }.then(standardOrder)
    DiscoverySort.TMDB_RATING ->
      by(true, Discovery::weightedRating).thenByDescending { if (it.hasMetadata) it.voteCount else 0 }
        .thenBy(Discovery::titleKey).thenBy { it.id }
    DiscoverySort.RECENTLY_ADDED -> by(true) { it.latestDiscovered }.then(standardOrder)
    DiscoverySort.RELEASE_DATE -> by(true) { it.releaseDate }.then(standardOrder)
    DiscoverySort.RUNTIME -> by(false, ::effectiveRuntime).then(standardOrder)
    DiscoverySort.TITLE -> by(false, Discovery::titleKey).thenBy { it.id }
  }
}
