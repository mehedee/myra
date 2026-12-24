package com.mehedee.myra.tv.ui.model

import androidx.compose.runtime.Immutable
import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow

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

/** The titles of a grid page. The same object stands for the same titles, so that the grid need not be read again. */
fun interface GridTitles {
  /** Reads them page by page, at least [first] titles at the start. */
  fun read(first: Int): Flow<PagingData<TitleCard>>
}

/** One pass over the library for a grid page: its counts and its titles belong together. */
class BrowsePage(
  /** Null when the source cannot count. */
  val options: BrowseOptions?,
  val titles: GridTitles,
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
