package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.home.HomeCategoryKind
import com.mehedee.myra.tv.core.home.HomeGenre
import com.mehedee.myra.tv.core.home.HomeLayout
import com.mehedee.myra.tv.core.home.SourceLibraries
import com.mehedee.myra.tv.core.home.isWorld
import com.mehedee.myra.tv.ui.model.*

/** The page of a category from Home: films and series together, and like Home without World titles. */
internal fun categoryPage(id: String, name: String) =
  BrowseRequest(name, null, BrowseFilter(sort = BrowseSort.RECOMMENDED, allKinds = true, shelf = id, withoutWorld = HomeCategoryKind.fromId(id)?.isWorld != true))

/** Every title of the library, World titles too, with all the filters. */
internal val allTitlesPage = BrowseRequest("All titles", null, BrowseFilter(allKinds = true), choosesKind = true)

/** What "See All" of a Home row opens; null for Continue Watching, the Watchlist and collections. */
internal fun seeAll(rowId: String, title: String): BrowseRequest? {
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
    row == HomeLayout.LATEST -> all(BrowseFilter(sort = BrowseSort.RELEASE_DATE))
    row == HomeLayout.TOP_250 -> all(BrowseFilter(sort = BrowseSort.TMDB_RATING, values = mapOf(Facet.Library to setOf(SourceLibraries.IMDB))))
    else -> HomeCategoryKind.fromId(row)?.let { categoryPage(it.id, title) }
  }
}
