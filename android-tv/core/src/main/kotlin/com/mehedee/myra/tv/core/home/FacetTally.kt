package com.mehedee.myra.tv.core.home

import com.mehedee.myra.tv.core.NaturalOrder

/**
 * Filters a list and counts the values of every facet in one walk. Each facet counts what the other
 * facets leave visible: an item that passes them all counts everywhere, one that fails a single facet
 * counts in that facet only, and one that fails two counts nowhere.
 */
class FacetTally<T, F : Any>(
  private val facets: List<F>,
  /** Whether the item has a chosen value of the facet, or the facet has none chosen. */
  private val passes: (T, F) -> Boolean,
  private val values: (T, F) -> List<String>,
) {
  private val counts = facets.associateWith { HashMap<String, Int>() }
  private val found = ArrayList<T>()

  /** The items that pass every facet, in the order they were added. */
  val passed: List<T> get() = found

  fun add(item: T) {
    var failed: F? = null
    for (facet in facets) {
      if (passes(item, facet)) continue
      if (failed != null) return
      failed = facet
    }
    if (failed != null) return count(item, failed)
    found.add(item)
    for (facet in facets) count(item, facet)
  }

  private fun count(item: T, facet: F) {
    val into = counts.getValue(facet)
    for (value in values(item, facet)) into.merge(value, 1, Int::plus)
  }

  fun counts(facet: F): Map<String, Int> = counts.getValue(facet)

  fun options(facet: F): List<FilterOption> = counts(facet).map { FilterOption(it.key, it.value) }

  /** Most titles first, then by name. */
  fun byCount(facet: F): List<FilterOption> = options(facet).sortedWith(mostFirst)

  companion object {
    val mostFirst: Comparator<FilterOption> =
      compareByDescending<FilterOption> { it.count }.thenBy(NaturalOrder) { it.value }
  }
}
