package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.EntertainmentPersonalData
import com.mehedee.myra.tv.core.HomeCategoryPreferences
import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.NaturalOrder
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
  val options: LibraryFilterOptions by lazy { options(null) }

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

  /** Counts over the records [include] accepts: most titles first; years newest first. */
  private fun options(include: BooleanArray?): LibraryFilterOptions {
    val genres = HashMap<String, Int>()
    val languages = HashMap<String, Int>()
    val years = HashMap<String, Int>()
    val qualities = HashMap<String, Int>()
    val sources = HashMap<String, Int>()
    fun MutableMap<String, Int>.add(value: String) { merge(value, 1, Int::plus) }
    records.forEachIndexed { offset, record ->
      if (include != null && !include[offset]) return@forEachIndexed
      val traits = record.traits
      for (value in traits.genres) genres.add(value)
      // The empty value stands for "Language unknown", so those titles stay reachable.
      languages.add(traits.language.orEmpty())
      traits.years.firstOrNull()?.let { years.add(it) }
      for (value in traits.qualities) qualities.add(value)
      for (value in traits.sources) sources.add(value)
    }
    fun list(counts: Map<String, Int>) =
      counts.map { FilterOption(it.key, it.value) }
        .sortedWith(compareByDescending<FilterOption> { it.count }.thenBy(NaturalOrder) { it.value })
    return LibraryFilterOptions(
      genres = list(genres),
      languages = list(languages),
      years = years.map { FilterOption(it.key, it.value) }.sortedByDescending { it.value },
      qualities = resolutionOrder.mapNotNull { name -> qualities[name]?.let { FilterOption(name, it) } },
      sources = list(sources),
    )
  }

  /** Which records pass; [ignoring] leaves one facet out, for that facet's own counts. */
  private fun passes(
    personal: EntertainmentPersonalData,
    filter: HomeFilter,
    ignoring: LibraryFacet? = null,
  ): BooleanArray {
    val query = TitleFacetDerivation.fold(filter.query.trimSpaces())
    val selection = filter.selection
    val result = BooleanArray(records.size) { true }
    if (query.isEmpty() && !selection.isActive) return result
    records.forEachIndexed { offset, record ->
      val traits = record.traits
      fun allows(facet: LibraryFacet, selected: Set<String>, values: List<String>) =
        ignoring == facet || selected.isEmpty() || values.any { it in selected }
      result[offset] =
        (query.isEmpty() || traits.searchText.contains(query)) &&
          when (selection.kind) {
            LibraryKind.ALL -> true
            LibraryKind.MOVIES -> record.kind == Kind.MOVIE
            LibraryKind.SERIES -> record.kind == Kind.SERIES
          } &&
          !(selection.hideWatched && record.id in personal.watched) &&
          allows(LibraryFacet.GENRE, selection.genres, traits.genres) &&
          (ignoring == LibraryFacet.LANGUAGE || selection.languages.isEmpty() ||
            traits.language.orEmpty() in selection.languages) &&
          allows(LibraryFacet.YEAR, selection.years, traits.years) &&
          allows(LibraryFacet.QUALITY, selection.qualities, traits.qualities) &&
          allows(LibraryFacet.SOURCE, selection.sources, traits.sources)
    }
    return result
  }

  /** The records that pass [filter], in catalogue order. */
  fun filtered(personal: EntertainmentPersonalData, filter: HomeFilter): List<TitleRecord> {
    if (filter.isEmpty) return records
    val pass = passes(personal, filter)
    return records.filterIndexed { i, _ -> pass[i] }
  }

  /** With a selection, each list counts what the other active facets leave visible. */
  fun facetOptions(personal: EntertainmentPersonalData, filter: HomeFilter): LibraryFilterOptions {
    if (filter.isEmpty) return options
    fun counted(facet: LibraryFacet) = options(passes(personal, filter, ignoring = facet))
    return LibraryFilterOptions(
      genres = counted(LibraryFacet.GENRE).genres,
      languages = counted(LibraryFacet.LANGUAGE).languages,
      years = counted(LibraryFacet.YEAR).years,
      qualities = counted(LibraryFacet.QUALITY).qualities,
      sources = counted(LibraryFacet.SOURCE).sources,
    )
  }

  fun project(personal: EntertainmentPersonalData, filter: HomeFilter = HomeFilter()): HomeProjection {
    val pass = passes(personal, filter)
    fun ids(order: List<Int>) = order.mapNotNull { if (pass[it]) records[it].id else null }
    val filtered = records.indices.filter { pass[it] }.map { records[it] }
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
