package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.home.*
import com.mehedee.myra.tv.core.recommend.Discovery
import com.mehedee.myra.tv.core.recommend.DiscoveryFilter
import com.mehedee.myra.tv.core.recommend.comparator
import com.mehedee.myra.tv.core.recommend.filtered
import com.mehedee.myra.tv.ui.model.*

/** What one walk over the library gives a browse page: the ordered titles, and the filter values with counts. */
internal class BrowseResult(val ids: List<String>, val options: BrowseOptions)

/**
 * Filters, counts and orders the titles of one browse page. The page itself (kind, World language, the row
 * or category it was opened on) sets the total; what the viewer chose on it sets the rest.
 */
internal fun browsePass(
  index: HomeCatalogueIndex, kind: TitleKind, filter: BrowseFilter, marks: Marks, discovery: Discovery,
  checkCancelled: () -> Unit = {},
): BrowseResult {
  val world = filter.world
  val pageKind = if (world != null || filter.allKinds) null else kind.core
  val shelf: (TitleRecord) -> Boolean = when (val id = filter.shelf) {
    null -> { _ -> true }
    HomeCategoryKind.LANGUAGE_UNKNOWN -> { record -> record.categories.primary == null }
    else -> HomeCategoryKind.fromId(id)?.let { wanted -> { record -> wanted in record.categories } } ?: { _ -> false }
  }
  // The category of a Home tile is the page; the category chip of Movies or Series is a choice.
  val shelfIsPage = filter.allKinds
  // As the row: by film too, so that another release of one does not come back.
  val out = if (filter.suggested) discovery.excludedFilms() else emptySet()
  var page = index.records.filterIndexed { i, record ->
    if (i % CHECK == 0) checkCancelled()
    (pageKind == null || record.kind == pageKind) &&
      (world == null || WorldLanguage.has(record.worldMask, world)) &&
      (!filter.withoutWorld || !record.isWorld) &&
      (!shelfIsPage || shelf(record)) &&
      (!filter.suggested || !discovery.isExcluded(record) && Discovery.filmKey(record) !in out)
  }
  val seed = filter.similarTo?.let(index::record)
  if (seed != null) {
    val byId = page.associateBy { it.id }
    page = discovery.moreLikeThis(seed, Int.MAX_VALUE).mapNotNull(byId::get)
  }
  checkCancelled()

  val only = filter.only?.core
  val candidates = discovery.filtered(
    DiscoveryFilter(
      kinds = setOfNotNull(only), runtimeMin = filter.runtime?.min, runtimeMax = filter.runtime?.max,
      minRating = filter.minRating?.toDouble(), unwatchedOnly = filter.unwatchedOnly,
    ),
    page,
  )
  val tally = tally(filter)
  candidates.forEachIndexed { i, record ->
    if (i % CHECK == 0) checkCancelled()
    if (!shelfIsPage && !shelf(record)) return@forEachIndexed
    if (filter.category != "All" && filter.category !in genres(record)) return@forEachIndexed
    tally.add(record)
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

private val TitleKind.core get() = if (this == TitleKind.Movie) Kind.MOVIE else Kind.SERIES

/** The genres of a title under their film names, each once. */
private fun genres(record: TitleRecord): List<String> {
  val own = record.traits.genres
  return if (own.all { HomeGenre.canonical(it) == it }) own else own.map(HomeGenre::canonical).distinct()
}

/** The facets of [filter] over their display values, so that a chosen value and a counted one are the same text. */
private fun tally(filter: BrowseFilter): FacetTally<TitleRecord, Facet> {
  // Looking up a language name is slow, and there are only a few dozen.
  val languages = HashMap<String, List<String>>()
  val years = HashMap<String, List<String>>()
  val qualities = HashMap<List<String>, List<String>>()
  fun values(record: TitleRecord, facet: Facet): List<String> = when (facet) {
    Facet.Library -> record.libraries
    Facet.Genre -> genres(record)
    Facet.Language -> languages.getOrPut(record.traits.language.orEmpty()) {
      listOf(TitleFacetDerivation.languageLabel(record.traits.language.orEmpty()))
    }
    // The year on the card. A number in a name ("Blade Runner 2049") is no year to filter by.
    Facet.Year -> record.traits.years.firstOrNull()?.let { years.getOrPut(it) { listOf(it) } }.orEmpty()
    Facet.Quality -> qualities.getOrPut(record.traits.qualities) { record.traits.qualities.map(::qualityLabel) }
    Facet.Source -> record.traits.sources
  }
  return FacetTally(
    Facet.entries,
    passes = { record, facet -> filter.values[facet].let { chosen -> chosen.isNullOrEmpty() || values(record, facet).any(chosen::contains) } },
    values = ::values,
  )
}

private fun values(facet: Facet, tally: FacetTally<TitleRecord, Facet>, chosen: Set<String>): List<FacetValue> {
  val counts = tally.counts(facet)
  val all = (counts.keys + chosen).map { FilterOption(it, counts[it] ?: 0) }
  val sorted = when (facet) {
    Facet.Library -> SourceLibraries.sorted(all.mapTo(HashSet()) { it.value }).let { order -> all.sortedBy { order.indexOf(it.value) } }
    Facet.Year -> all.sortedByDescending { it.value }
    Facet.Quality -> resolutionOrder.map(::qualityLabel).let { order -> all.sortedBy { order.indexOf(it.value) } }
    else -> all.sortedWith(FacetTally.mostFirst)
  }
  return sorted.map { FacetValue(it.value, it.count) }
}
