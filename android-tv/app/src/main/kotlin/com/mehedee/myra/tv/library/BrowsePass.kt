package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.home.*
import com.mehedee.myra.tv.core.recommend.Discovery
import com.mehedee.myra.tv.core.recommend.KindDiscovery.genres
import com.mehedee.myra.tv.core.recommend.comparator
import com.mehedee.myra.tv.ui.model.*

/** What one walk over the library gives a browse page: the ordered titles, and the filter values with counts. */
internal class BrowseResult(val ids: List<String>, val options: BrowseOptions)

/**
 * Filters, counts and orders the titles of one grid page. The page itself (kind, World language, the row, genre
 * or category it was opened on) sets the total; what the viewer chose on it sets the rest.
 */
internal fun browsePass(
  index: HomeCatalogueIndex, kind: TitleKind, filter: BrowseFilter, marks: Marks, discovery: Discovery,
  checkCancelled: () -> Unit = {},
): BrowseResult {
  val world = filter.world
  val pageKind = if (world != null || filter.allKinds) null else kind.core
  val shelf = filter.shelf?.let(HomeCategoryKind::fromId)
  // As the row: nothing that exists only in 3D, and by film too, so that another release of one does not come back.
  val out = if (filter.suggested) discovery.excludedFilms() else emptySet()
  var page = index.records.filterIndexed { i, record ->
    if (i % CHECK == 0) checkCancelled()
    (pageKind == null || record.kind == pageKind) &&
      (world == null || WorldLanguage.has(record.worldMask, world)) &&
      (!filter.withoutWorld || !record.isWorld) &&
      (filter.shelf == null || shelf != null && shelf in record.categories) &&
      filter.rule.holds(record) &&
      (!filter.suggested || !record.isOnly3D && !discovery.isExcluded(record) && Discovery.filmKey(record) !in out)
  }
  val seed = filter.similarTo?.let(index::record)
  if (seed != null) {
    val byId = page.associateBy { it.id }
    page = discovery.moreLikeThis(seed, Int.MAX_VALUE).mapNotNull(byId::get)
  }
  checkCancelled()

  val tally = tally(filter)
  page.forEachIndexed { i, record ->
    if (i % CHECK == 0) checkCancelled()
    if (!filter.unwatchedOnly || record.id !in discovery.watched) tally.add(record)
  }
  var found = tally.passed
  checkCancelled()
  // The closest titles stay first while the sort is Recommended.
  if (seed == null || filter.sort != BrowseSort.RECOMMENDED || filter.reverse) {
    found = found.sortedWith(discovery.comparator(filter.sort.key, filter.reverse, marks.personal.ratings.orEmpty()))
  }
  val values = Facet.entries.associateWith { facet -> values(facet, tally, filter.values[facet].orEmpty()) }
  return BrowseResult(found.map { it.id }, BrowseOptions(found.size, page.size, values))
}

/** Titles between two looks at whether a newer filter has replaced this one. */
private const val CHECK = 1024

internal val TitleKind.core get() = if (this == TitleKind.Movie) Kind.MOVIE else Kind.SERIES

private fun PageRule.holds(record: TitleRecord): Boolean =
  (genre == null || genre in genres(record)) &&
    (library == null || library in record.libraries) &&
    (maxMinutes == null || record.metadataRuntime.let { it != null && it in 1..maxMinutes }) &&
    (minRating == null || record.shelfRating >= minRating) &&
    (votes == null || record.voteCount in votes)

/** The facets of [filter] over their display values, so that a chosen value and a counted one are the same text. */
private fun tally(filter: BrowseFilter): FacetTally<TitleRecord, Facet> {
  // Looking up a language name is slow, and there are only a few dozen.
  val languages = HashMap<String, List<String>>()
  val years = HashMap<String, List<String>>()
  val qualities = HashMap<List<String>, List<String>>()
  val categories = HashMap<HomeCategoryAssignment, List<String>>()
  val kinds = Kind.entries.associateWith { listOf(if (it == Kind.MOVIE) MOVIES else SERIES) }
  val runtimes = RuntimeRange.entries.associateWith { listOf(it.label) }
  val ratings = (0..RatingStep.entries.size).map { count -> RatingStep.entries.take(count).map { it.label } }
  fun values(record: TitleRecord, facet: Facet): List<String> = when (facet) {
    Facet.Kind -> kinds.getValue(record.kind)
    Facet.Category -> categories.getOrPut(record.categories) {
      (listOfNotNull(record.categories.primary) + record.categories.genreShelves).map { it.displayName }
    }
    Facet.Library -> record.libraries
    Facet.Genre -> genres(record)
    Facet.Language -> languages.getOrPut(record.traits.language.orEmpty()) {
      listOf(TitleFacetDerivation.languageLabel(record.traits.language.orEmpty()))
    }
    // The year on the card. A number in a name ("Blade Runner 2049") is no year to filter by.
    Facet.Year -> record.traits.years.firstOrNull()?.let { years.getOrPut(it) { listOf(decadeOf(it), it) } }.orEmpty()
    Facet.Quality -> qualities.getOrPut(record.traits.qualities) { record.traits.qualities.map(::qualityLabel) }
    Facet.Source -> record.traits.sources
    Facet.Runtime -> runtimes.getValue(RuntimeRange.of(Discovery.effectiveRuntime(record)))
    Facet.Rating -> ratings[record.shelfRating.let { rating -> RatingStep.entries.count { rating >= it.least } }]
  }
  return FacetTally(
    Facet.entries,
    passes = { record, facet -> filter.values[facet].let { chosen -> chosen.isNullOrEmpty() || values(record, facet).any(chosen::contains) } },
    values = ::values,
  )
}

internal const val MOVIES = "Movies"
internal const val SERIES = "Series"

/** "2020s" for "2024". */
internal fun decadeOf(year: String): String = year.dropLast(1) + "0s"

/** Newest first, each decade right before its years: 2020s, 2024, 2023, 2010s, 2019. */
internal val newestYearFirst: Comparator<String> =
  compareByDescending<String> { it.take(3) }.thenByDescending { it.endsWith("s") }.thenByDescending { it }

private fun values(facet: Facet, tally: FacetTally<TitleRecord, Facet>, chosen: Set<String>): List<FacetValue> {
  val counts = tally.counts(facet)
  val all = (counts.keys + chosen).map { FilterOption(it, counts[it] ?: 0) }
  fun inOrder(labels: List<String>) = all.sortedBy { labels.indexOf(it.value) }
  val sorted = when (facet) {
    Facet.Library -> inOrder(SourceLibraries.sorted(all.mapTo(HashSet()) { it.value }))
    Facet.Year -> all.sortedWith(compareBy(newestYearFirst) { it.value })
    Facet.Quality -> inOrder(resolutionOrder.map(::qualityLabel))
    Facet.Kind -> inOrder(listOf(MOVIES, SERIES))
    Facet.Runtime -> inOrder(RuntimeRange.entries.map { it.label })
    Facet.Rating -> inOrder(RatingStep.entries.map { it.label })
    else -> all.sortedWith(FacetTally.mostFirst)
  }
  return sorted.map { FacetValue(it.value, it.count) }
}
