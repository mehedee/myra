package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.Version
import com.mehedee.myra.tv.core.home.ReleaseTracks
import com.mehedee.myra.tv.core.home.HomeCatalogueIndex
import com.mehedee.myra.tv.core.home.SourceLibraries
import com.mehedee.myra.tv.core.home.TitleRecord
import com.mehedee.myra.tv.core.home.TitleRecordFactory
import com.mehedee.myra.tv.core.search.FuzzySearchIndex
import com.mehedee.myra.tv.core.search.SearchDocument

/** The compact view of the whole library. No [Title] is kept. */
internal class Catalogue private constructor(
  val index: HomeCatalogueIndex,
  private val keys: Keys,
  /** Season counts of series. */
  val seasons: Map<String, Int>,
  /** The library of each source id the records were built with. */
  val libraries: Map<String, String>,
) {
  constructor(
    index: HomeCatalogueIndex, search: FuzzySearchIndex, seasons: Map<String, Int>,
    libraries: Map<String, String> = emptyMap(),
  ) : this(index, Keys(search), seasons, libraries)

  /** A record factory that files titles as this catalogue does. */
  fun factory(tracksOf: (Version) -> ReleaseTracks? = { null }) = factory(libraries, tracksOf)

  /** Shared by every patched copy, so that one release frees the keys for all of them. */
  private class Keys(@Volatile var search: FuzzySearchIndex?)

  /** Null after [releaseSearch], until the next build replaces this catalogue. */
  val search: FuzzySearchIndex? get() = keys.search

  /** Frees the search keys before the next ones are made. */
  fun releaseSearch() {
    keys.search = null
  }

  /**
   * Replaces the records of [changed] titles, after playback changes, in constant time each. The
   * result is a new object over the same index, so that observers look again.
   */
  fun patched(changed: Collection<TitleRecord>): Catalogue {
    var replaced = false
    for (record in changed) replaced = index.replace(record) || replaced
    return if (replaced) Catalogue(index, keys, seasons, libraries) else this
  }

  /**
   * Records that did not change since [previous] are taken from it, so a rebuild holds one copy of
   * them, not two.
   */
  class Builder(
    private var previous: Catalogue? = null,
    private val libraries: Map<String, String> = emptyMap(),
    /** The languages that players found in releases that played; a release without them is read by name. */
    tracksOf: (Version) -> ReleaseTracks? = { null },
  ) {
    private val factory = factory(libraries, tracksOf)
    private val records = ArrayList<TitleRecord>()
    private val search = FuzzySearchIndex.Builder()
    private val seasons = HashMap<String, Int>()

    fun add(title: Title) {
      // The record's own search text serves a query filter that the TV does not use.
      val record = factory.record(title).let { it.copy(traits = it.traits.copy(searchText = "")) }
      val old = previous?.index?.record(title.id)
      records.add(if (old == record) old else record)
      val document = SearchDocument.of(title)
      search.add(document.copy(names = searchNames(document.names)))
      if (title.kind == Kind.SERIES) {
        seasons[title.id] = title.versions.mapNotNullTo(HashSet()) { v -> v.season?.takeIf { it > 0 } }.size
      }
    }

    /**
     * Call once. The search keys are made as titles are added, so the raw names are never held
     * together. [probe] runs when the most memory is held, for measurement.
     */
    fun build(probe: () -> Unit = {}): Catalogue {
      previous = null
      return Catalogue(HomeCatalogueIndex(records), search.build(probe), seasons, libraries)
    }

    /**
     * Episode file names differ only by their numbers, which no one types as a search, so one of
     * each shape is kept. Display and parsed names are first in the list and always stay.
     */
    private fun searchNames(names: List<String>): List<String> {
      val shapes = HashSet<String>()
      val kept = ArrayList<String>()
      for ((position, name) in names.withIndex()) {
        if (kept.size == SEARCH_NAMES) break
        if (position < OWN_NAMES || shapes.add(name.replace(episodeNumber, ""))) kept.add(name)
      }
      return kept
    }
  }

  companion object {
    private fun factory(libraries: Map<String, String>, tracksOf: (Version) -> ReleaseTracks? = { null }) =
      TitleRecordFactory { libraries[it.sourceId] ?: SourceLibraries.of(it) }.also { it.tracksOf = tracksOf }

    /** Display name, parsed names and about two dozen file names per title. */
    const val SEARCH_NAMES = 27
    /** The display name, the parsed name and the name with its year. */
    private const val OWN_NAMES = 3
    private val episodeNumber = Regex("(?i)(?<![a-z])(s\\d{1,3})?e\\d{1,4}(e\\d{1,4})?(?!\\d)")
  }
}
