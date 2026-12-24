package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.home.HomeCategoryKind
import com.mehedee.myra.tv.core.home.HomeGenre
import com.mehedee.myra.tv.core.home.HomeLayout
import com.mehedee.myra.tv.core.home.HomeShelves
import com.mehedee.myra.tv.core.home.SourceLibraries
import com.mehedee.myra.tv.core.home.isWorld
import com.mehedee.myra.tv.core.recommend.Discovery
import com.mehedee.myra.tv.core.recommend.KindDiscovery
import com.mehedee.myra.tv.ui.model.*

/** The page of a category from Home: films and series together, and like Home without World titles. */
internal fun categoryPage(id: String, name: String) =
  BrowseRequest(name, null, BrowseFilter(sort = BrowseSort.RECOMMENDED, allKinds = true, shelf = id, withoutWorld = HomeCategoryKind.fromId(id)?.isWorld != true))

/** Every title of the library, World titles too. */
internal val allTitlesPage = BrowseRequest("All titles", null, BrowseFilter(allKinds = true))

/** The last Browse tile of Home. */
internal fun allTitlesTile(count: Int) = CategoryCard(
  CategoryCard.ALL, allTitlesPage.title, "Every film and series on your servers, in every language.", count,
  artOf(allTitlesPage.title), artOf(allTitlesPage.title), allTitlesPage,
)

/** Every film or series, World titles too, in the order the viewer chose last. */
internal fun allOf(kind: TitleKind) =
  BrowseRequest(if (kind == TitleKind.Movie) "All movies" else "All series", kind, BrowseFilter(), keepsSort = true)

/** Every film or series of a genre, World titles too, so that it holds as many as its tile says. */
internal fun genrePage(kind: TitleKind, genre: String) =
  BrowseRequest(genre, kind, BrowseFilter(sort = BrowseSort.RECOMMENDED, rule = PageRule(genre = genre)))

/** What "See All" of a row of the Movies or Series page opens: the titles the row was taken from. */
internal fun seeAll(kind: TitleKind, rowId: String, title: String): BrowseRequest {
  val base = BrowseFilter(sort = BrowseSort.RECOMMENDED, suggested = true, withoutWorld = true)
  val filter = when {
    rowId.startsWith(KindDiscovery.BECAUSE) -> base.copy(similarTo = rowId.removePrefix(KindDiscovery.BECAUSE))
    rowId.startsWith(KindDiscovery.GENRE) -> base.copy(rule = PageRule(genre = rowId.removePrefix(KindDiscovery.GENRE)))
    rowId == KindDiscovery.RATED ->
      base.copy(sort = BrowseSort.TMDB_RATING, rule = PageRule(minRating = HomeShelves.TOP_RATING, votes = HomeShelves.TOP_VOTES..Int.MAX_VALUE))
    rowId == KindDiscovery.NEW -> base.copy(sort = BrowseSort.RECENT)
    rowId == KindDiscovery.SHORT -> base.copy(rule = PageRule(maxMinutes = KindDiscovery.SHORT_MINUTES - 1))
    rowId == KindDiscovery.GEMS -> base.copy(rule = PageRule(minRating = KindDiscovery.GEM_RATING, votes = KindDiscovery.GEM_VOTES))
    else -> base
  }
  return BrowseRequest(title, kind, filter)
}

/** What "See All" of a Home row opens; null for Continue Watching, the Watchlist and collections. */
internal fun seeAll(rowId: String, title: String): BrowseRequest? {
  fun all(filter: BrowseFilter) = BrowseRequest(title, null, filter.copy(allKinds = true))
  val suggested = BrowseFilter(sort = BrowseSort.RECOMMENDED, suggested = true)
  val row = rowId.removePrefix("${HomeLayout.RECOMMENDED}:")
  return when {
    row == HomeLayout.RECOMMENDED -> all(suggested)
    row.startsWith("because:") -> all(suggested.copy(similarTo = row.removePrefix("because:")))
    row.startsWith("genre:") ->
      all(suggested.copy(rule = PageRule(genre = HomeGenre.canonical(title.removeSuffix(" for You")))))
    row == "shortOnTime" -> all(suggested.copy(rule = PageRule(maxMinutes = Discovery.SHORT_MINUTES)))
    row == HomeLayout.NEW -> all(BrowseFilter())
    row == HomeLayout.TOP_RATED -> all(BrowseFilter(sort = BrowseSort.TMDB_RATING))
    row == HomeLayout.LATEST -> all(BrowseFilter(sort = BrowseSort.RELEASE_DATE))
    row == HomeLayout.TOP_250 -> all(BrowseFilter(sort = BrowseSort.TMDB_RATING, rule = PageRule(library = SourceLibraries.IMDB)))
    else -> HomeCategoryKind.fromId(row)?.let { categoryPage(it.id, title) }
  }
}
