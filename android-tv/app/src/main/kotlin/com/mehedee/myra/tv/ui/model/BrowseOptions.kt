package com.mehedee.myra.tv.ui.model

import androidx.compose.runtime.Immutable

/** One value of a filter, ready to show, and how many titles have it. */
@Immutable
data class FacetValue(val label: String, val count: Int)

/**
 * The size and the filter values of a browse page. Each facet counts what the other active filters
 * leave visible. A chosen value that the other filters empty stays listed with 0, so it can be taken off.
 */
@Immutable
data class BrowseOptions(
  /** Titles that pass the filters. */
  val shown: Int,
  /** Titles of the page without them. */
  val total: Int,
  val values: Map<Facet, List<FacetValue>>,
)

fun FacetValue.isChosen(facet: Facet, filter: BrowseFilter) = label in filter.values[facet].orEmpty()

/** The filter with [value] of [facet] switched on or off. In a facet with one value it replaces the other. */
fun BrowseFilter.toggling(facet: Facet, value: String): BrowseFilter {
  val chosen = values[facet].orEmpty()
  return choosing(facet, if (value in chosen) chosen - value else if (facet.single) setOf(value) else chosen + value)
}

/** The filter with exactly [chosen] of [facet]; empty lifts it. */
fun BrowseFilter.choosing(facet: Facet, chosen: Set<String>): BrowseFilter =
  copy(values = if (chosen.isEmpty()) values - facet else values + (facet to chosen))
