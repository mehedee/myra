package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.core.home.HomeCatalogueIndex
import com.mehedee.myra.tv.core.home.TitleRecord
import com.mehedee.myra.tv.core.home.TitleRecordFactory
import com.mehedee.myra.tv.core.search.FuzzySearchIndex
import com.mehedee.myra.tv.core.search.SearchDocument

/** The compact, immutable view of the whole library. No [Title] is kept. */
internal class Catalogue(
  val index: HomeCatalogueIndex,
  val search: FuzzySearchIndex,
  /** Season counts of series. */
  val seasons: Map<String, Int>,
) {
  /** A copy with fresh records for [changed] titles, after playback changes. Search is unchanged. */
  fun patched(changed: Map<String, TitleRecord>): Catalogue =
    if (changed.isEmpty()) this
    else Catalogue(HomeCatalogueIndex(index.records.map { changed[it.id] ?: it }), search, seasons)

  class Builder {
    private val factory = TitleRecordFactory()
    private val records = ArrayList<TitleRecord>()
    private val documents = ArrayList<SearchDocument?>()
    private val seasons = HashMap<String, Int>()

    fun add(title: Title) {
      records.add(factory.record(title))
      val document = SearchDocument.of(title)
      documents.add(
        // A long series would otherwise hold hundreds of near-identical file names.
        if (document.names.size <= SEARCH_NAMES) document else document.copy(names = document.names.take(SEARCH_NAMES))
      )
      if (title.kind == Kind.SERIES) {
        seasons[title.id] = title.versions.mapNotNullTo(HashSet()) { v -> v.season?.takeIf { it > 0 } }.size
      }
    }

    /** Call once: the raw names are released as the search keys are made. */
    fun build() = Catalogue(HomeCatalogueIndex(records), FuzzySearchIndex(consumed()), seasons)

    private fun consumed() = Iterable {
      iterator {
        for (i in documents.indices) {
          yield(documents[i]!!)
          documents[i] = null
        }
      }
    }
  }

  companion object {
    /** Display name, parsed names and about two dozen file names per title. */
    const val SEARCH_NAMES = 27
  }
}
