package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.trimSpaces

enum class LibraryKind { ALL, MOVIES, SERIES }

enum class LibraryFacet { GENRE, LANGUAGE, YEAR, QUALITY, SOURCE }

/** A title passes every active facet; within a facet any selected value is enough. */
data class LibraryFilterSelection(
  val kind: LibraryKind = LibraryKind.ALL,
  val genres: Set<String> = emptySet(),
  /** Language codes; "" selects titles of unknown language. */
  val languages: Set<String> = emptySet(),
  val years: Set<String> = emptySet(),
  val qualities: Set<String> = emptySet(),
  val sources: Set<String> = emptySet(),
  val hideWatched: Boolean = false,
) {
  val activeCount: Int
    get() = genres.size + languages.size + years.size + qualities.size + sources.size +
      (if (hideWatched) 1 else 0) + (if (kind == LibraryKind.ALL) 0 else 1)

  val isActive: Boolean get() = activeCount > 0

  fun values(facet: LibraryFacet): Set<String> =
    when (facet) {
      LibraryFacet.GENRE -> genres
      LibraryFacet.LANGUAGE -> languages
      LibraryFacet.YEAR -> years
      LibraryFacet.QUALITY -> qualities
      LibraryFacet.SOURCE -> sources
    }

  fun toggle(value: String, facet: LibraryFacet): LibraryFilterSelection {
    val values = values(facet).let { if (value in it) it - value else it + value }
    return when (facet) {
      LibraryFacet.GENRE -> copy(genres = values)
      LibraryFacet.LANGUAGE -> copy(languages = values)
      LibraryFacet.YEAR -> copy(years = values)
      LibraryFacet.QUALITY -> copy(qualities = values)
      LibraryFacet.SOURCE -> copy(sources = values)
    }
  }
}

data class HomeFilter(
  val query: String = "",
  val selection: LibraryFilterSelection = LibraryFilterSelection(),
) {
  val isEmpty: Boolean get() = query.trimSpaces().isEmpty() && !selection.isActive
}

data class FilterOption(val value: String, val count: Int)

data class LibraryFilterOptions(
  val genres: List<FilterOption> = emptyList(),
  val languages: List<FilterOption> = emptyList(),
  val years: List<FilterOption> = emptyList(),
  val qualities: List<FilterOption> = emptyList(),
  val sources: List<FilterOption> = emptyList(),
)

val resolutionOrder = listOf("2160p", "1080p", "720p", "480p")

data class HomeBrowseTile(val kind: HomeCategoryKind, val count: Int, val leadId: String)

data class HomeShelf(val kind: HomeCategoryKind, val isPinned: Boolean, val titleIds: List<String>)

/** Every Home list in full, as title ids, after one filter. */
data class HomeProjection(
  val filtered: List<String> = emptyList(),
  /** Top rated movies. */
  val movies: List<String> = emptyList(),
  /** Unwatched series by rating. */
  val series: List<String> = emptyList(),
  val latest: List<String> = emptyList(),
  val recent: List<String> = emptyList(),
  val watchlist: List<String> = emptyList(),
  val continueWatching: List<String> = emptyList(),
  val shelves: List<HomeShelf> = emptyList(),
  val browse: List<HomeBrowseTile> = emptyList(),
  val options: LibraryFilterOptions = LibraryFilterOptions(),
)

/**
 * The prepared catalogue: built once per catalogue change, then filtered cheaply. Give records in
 * catalogue order (the order of `EntertainmentGrouping.group`), which breaks every tie. A repeated
 * id keeps its first record. Safe to read from any thread; [replace] is the only change.
 */
class HomeCatalogueIndex(source: Iterable<TitleRecord>) {
  private val list = ArrayList<TitleRecord>()
  val records: List<TitleRecord> get() = list
  private val indexById: HashMap<String, Int>

  init {
    val lookup = HashMap<String, Int>()
    for (record in source) {
      if (lookup.putIfAbsent(record.id, list.size) == null) list.add(record)
    }
    indexById = lookup
  }

  val count: Int get() = records.size

  fun record(id: String): TitleRecord? = indexById[id]?.let(records::get)

  /**
   * Swaps in a record that differs in playback state only, in constant time: the orders, categories
   * and filter options kept here do not depend on it. Readers see the old or the new record. Call
   * from one writer at a time. False when the id is unknown.
   */
  fun replace(record: TitleRecord): Boolean {
    val position = indexById[record.id] ?: return false
    list[position] = record
    return true
  }

  /** Every category with at least one title, for Browse tiles, category pages and chips. */
  val browseCategories: List<HomeCategory> by lazy {
    HomeCategoryBuilder.categories(
      records.asSequence()
        .map { CategoryCandidate(it.id, it.displayName, it.shelfRating, it.categories) }
        .asIterable(),
      HomeCategoryRules.MINIMUM_BROWSE_COUNT,
    )
  }

  /** How many titles each category has, of one kind or of both. Categories without one are left out. */
  fun categoryCounts(kind: Kind? = null): Map<HomeCategoryKind, Int> = counts.getValue(kind)

  /** The sizes of the categories as Home shows them: World titles count only in the World categories. */
  val homeCounts: Map<HomeCategoryKind, Int> by lazy {
    val found = IntArray(HomeCategoryKind.entries.size)
    for (record in records) {
      val world = record.isWorld
      for (kind in HomeCategoryKind.entries) if (kind in record.categories && (kind.isWorld || !world)) found[kind.ordinal]++
    }
    HomeCategoryKind.entries.filter { found[it.ordinal] > 0 }.associateWith { found[it.ordinal] }
  }

  private val counts: Map<Kind?, Map<HomeCategoryKind, Int>> by lazy {
    fun count(kind: Kind?): Map<HomeCategoryKind, Int> {
      val found = IntArray(HomeCategoryKind.entries.size)
      for (record in records) {
        if (kind != null && record.kind != kind) continue
        record.categories.primary?.let { found[it.ordinal]++ }
        for (shelf in record.categories.genreShelves) found[shelf.ordinal]++
      }
      return HomeCategoryKind.entries.filter { found[it.ordinal] > 0 }.associateWith { found[it.ordinal] }
    }
    (Kind.entries + null).associateWith(::count)
  }

  /** Shelves at least [HomeCategoryRules.MINIMUM_TITLE_COUNT] strong. */
  val categories: List<HomeCategory> get() = browseCategories.filter { it.count >= HomeCategoryRules.MINIMUM_TITLE_COUNT }

  /** Filter option lists over the whole catalogue. */
  val options: LibraryFilterOptions by lazy { options(tally(EntertainmentPersonalData(), HomeFilter())) }

  private val movieOrder: List<Int> by lazy {
    byScore { it.kind == Kind.MOVIE && it.voteCount >= 20 }
  }
  private val seriesOrder: List<Int> by lazy { byScore { it.kind == Kind.SERIES } }
  private val latestOrder: List<Int> by lazy {
    records.indices.filter { records[it].latestReleaseDate != null }
      .sortedByDescending { records[it].latestReleaseDate!! }
  }
  private val recentOrder: List<Int> by lazy { records.indices.sortedByDescending { records[it].latestDiscovered } }

  private fun byScore(include: (TitleRecord) -> Boolean): List<Int> {
    val scores = DoubleArray(records.size) {
      val record = records[it]
      val rating = record.metadataRating ?: return@DoubleArray 0.0
      (record.voteCount * rating + 50 * 6.5) / (record.voteCount + 50)
    }
    return records.indices.filter { include(records[it]) }.sortedByDescending { scores[it] }
  }

  /** Filters the catalogue and counts every facet in one walk. */
  private fun tally(personal: EntertainmentPersonalData, filter: HomeFilter): FacetTally<TitleRecord, LibraryFacet> {
    val query = TitleFacetDerivation.fold(filter.query.trimSpaces())
    val selection = filter.selection
    val tally = FacetTally<TitleRecord, LibraryFacet>(
      LibraryFacet.entries,
      passes = { record, facet ->
        val chosen = selection.values(facet)
        chosen.isEmpty() || when (facet) {
          LibraryFacet.GENRE -> record.traits.genres.any { it in chosen }
          LibraryFacet.LANGUAGE -> record.traits.language.orEmpty() in chosen
          LibraryFacet.YEAR -> record.traits.years.any { it in chosen }
          LibraryFacet.QUALITY -> record.traits.qualities.any { it in chosen }
          LibraryFacet.SOURCE -> record.traits.sources.any { it in chosen }
        }
      },
      values = { record, facet ->
        when (facet) {
          LibraryFacet.GENRE -> record.traits.genres
          // The empty value stands for "Language unknown", so those titles stay reachable.
          LibraryFacet.LANGUAGE -> listOf(record.traits.language.orEmpty())
          LibraryFacet.YEAR -> record.traits.years.take(1)
          LibraryFacet.QUALITY -> record.traits.qualities
          LibraryFacet.SOURCE -> record.traits.sources
        }
      },
    )
    for (record in records) {
      if (query.isNotEmpty() && !record.traits.searchText.contains(query)) continue
      if (selection.kind == LibraryKind.MOVIES && record.kind != Kind.MOVIE) continue
      if (selection.kind == LibraryKind.SERIES && record.kind != Kind.SERIES) continue
      if (selection.hideWatched && record.id in personal.watched) continue
      tally.add(record)
    }
    return tally
  }

  /** Most titles first; years newest first and qualities best first. */
  private fun options(tally: FacetTally<TitleRecord, LibraryFacet>) = LibraryFilterOptions(
    genres = tally.byCount(LibraryFacet.GENRE),
    languages = tally.byCount(LibraryFacet.LANGUAGE),
    years = tally.options(LibraryFacet.YEAR).sortedByDescending { it.value },
    qualities = tally.counts(LibraryFacet.QUALITY).let { found ->
      resolutionOrder.mapNotNull { name -> found[name]?.let { FilterOption(name, it) } }
    },
    sources = tally.byCount(LibraryFacet.SOURCE),
  )

  /** The records that pass [filter], in catalogue order. */
  fun filtered(personal: EntertainmentPersonalData, filter: HomeFilter): List<TitleRecord> =
    if (filter.isEmpty) records else tally(personal, filter).passed

  /** With a selection, each list counts what the other active facets leave visible. */
  fun facetOptions(personal: EntertainmentPersonalData, filter: HomeFilter): LibraryFilterOptions =
    if (filter.isEmpty) options else options(tally(personal, filter))

  fun project(personal: EntertainmentPersonalData, filter: HomeFilter = HomeFilter()): HomeProjection {
    val filtered = filtered(personal, filter)
    val pass = BooleanArray(records.size)
    for (record in filtered) pass[indexById.getValue(record.id)] = true
    fun ids(order: List<Int>) = order.mapNotNull { if (pass[it]) records[it].id else null }
    val preferences = personal.homeCategories ?: HomeCategoryPreferences()
    val shelves = ArrayList<HomeShelf>()
    val browse = ArrayList<HomeBrowseTile>()
    // Shelf membership is classified once; a filter only narrows it.
    for (arranged in preferences.arrange(browseCategories)) {
      if (arranged.isHidden) continue
      val members = arranged.category.titleIds.filter { id -> indexById[id]?.let { pass[it] } == true }
      if (members.isEmpty()) continue
      val lead = members.firstOrNull { record(it)!!.hasPoster } ?: members.first()
      browse.add(HomeBrowseTile(arranged.category.kind, members.size, lead))
      // A pinned category keeps its shelf however small it is; the rest need a full row.
      if (members.size >= if (arranged.isPinned) 1 else HomeCategoryRules.MINIMUM_TITLE_COUNT) {
        shelves.add(HomeShelf(arranged.category.kind, arranged.isPinned, members))
      }
    }
    return HomeProjection(
      filtered = filtered.map { it.id },
      movies = ids(movieOrder),
      series = seriesOrder.mapNotNull {
        if (pass[it] && records[it].id !in personal.watched) records[it].id else null
      },
      latest = ids(latestOrder),
      recent = ids(recentOrder),
      watchlist = ids(personal.watchlist.mapNotNull { indexById[it] }.sorted()),
      continueWatching = filtered.filter { it.isResumable && it.id !in personal.watched }
        .sortedByDescending { it.resumePlayed!! }.map { it.id },
      shelves = shelves,
      browse = browse,
      options = options,
    )
  }

  companion object {
    fun of(titles: Sequence<Title>): HomeCatalogueIndex {
      val factory = TitleRecordFactory()
      return HomeCatalogueIndex(titles.map { factory.record(it) }.asIterable())
    }
  }
}
