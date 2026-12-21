package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.home.HomeGenre
import com.mehedee.myra.tv.core.home.HomeLayout
import com.mehedee.myra.tv.ui.model.*

/** What "See All" of a Home row opens; null for Continue Watching, the Watchlist and collections. */
internal fun seeAll(rowId: String, title: String, libraries: Map<String, String>): BrowseRequest? {
  fun all(filter: BrowseFilter) = BrowseRequest(title, null, filter.copy(allKinds = true))
  val suggested = BrowseFilter(sort = BrowseSort.RECOMMENDED, unwatchedOnly = true, suggested = true)
  val row = rowId.removePrefix("${HomeLayout.RECOMMENDED}:")
  return when {
    row == HomeLayout.RECOMMENDED -> all(suggested)
    row.startsWith("because:") -> all(suggested.copy(similarTo = row.removePrefix("because:")))
    row.startsWith("genre:") ->
      all(suggested.copy(values = mapOf(Facet.Genre to setOf(HomeGenre.canonical(title.removeSuffix(" for You"))))))
    row == "shortOnTime" -> all(suggested.copy(runtime = RuntimeRange.UP_TO_100))
    row == HomeLayout.NEW -> all(BrowseFilter())
    row == HomeLayout.TOP_RATED -> all(BrowseFilter(sort = BrowseSort.TMDB_RATING))
    row in libraries -> all(BrowseFilter(values = mapOf(Facet.Library to setOf(libraries.getValue(row)))))
    else -> HomeGenre.entries.firstOrNull { it.id == row }
      ?.let { all(BrowseFilter(values = mapOf(Facet.Genre to setOf(it.label)))) }
  }
}
