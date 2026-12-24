package com.mehedee.myra.tv.library

import com.mehedee.myra.tv.core.home.TitleRecord
import com.mehedee.myra.tv.core.recommend.Discovery
import com.mehedee.myra.tv.core.recommend.DiscoveryItem
import com.mehedee.myra.tv.core.recommend.KindSuggestions
import com.mehedee.myra.tv.ui.model.*

/** What the ranking of a Movies or Series page depends on. While it stays the same, the page keeps its order. */
internal data class KindKey(val evening: String, val weekend: Set<java.time.DayOfWeek>, val filters: com.mehedee.myra.tv.core.home.HomeFilters)

/** One ranking of a page. [index] is compared by identity: only a rebuilt library is another one. */
internal class RankedKind(val index: Any, val key: KindKey, val suggestions: KindSuggestions)

/**
 * The page without what the viewer watched or turned down since it was ranked. The rest keeps its place, so that
 * the page does not change under the viewer. Match and reason are those of [discovery], as on every other page.
 */
internal fun KindSuggestions.without(discovery: Discovery, record: (String) -> TitleRecord?): KindSuggestions {
  val films = discovery.excludedFilms()
  fun stays(item: DiscoveryItem) = record(item.id)?.let { !discovery.isExcluded(it) && Discovery.filmKey(it) !in films } == true
  fun now(items: List<DiscoveryItem>) = items.filter(::stays).map { item ->
    val title = record(item.id)!!
    DiscoveryItem(item.id, discovery.match(title), discovery.reason(title))
  }
  return copy(picks = now(picks), rows = rows.map { it.copy(items = now(it.items)) }.filter { it.items.isNotEmpty() })
}

/** Every title the page shows, each once. */
internal val KindSuggestions.titleIds: List<String>
  get() = (picks.map { it.id } + rows.flatMap { row -> row.items.map { it.id } } + genres.map { it.leadId }).distinct()

/** The page as the screen draws it. [total] is the number of films or series on the servers. */
internal fun KindSuggestions.feed(kind: TitleKind, total: Int, cards: Map<String, TitleCard>): KindFeed {
  if (total == 0) return KindFeed(emptyList(), emptyList())
  fun cards(items: List<DiscoveryItem>) = items.mapNotNull { item -> cards[item.id]?.copy(match = item.match, reason = item.reason) }
  val rows = rows.map { HomeRow(it.id, it.title, RowStyle.Poster, cards(it.items), seeAll = seeAll(kind, it.id, it.title)) }
    .filter { it.items.isNotEmpty() }
  val tiles = genreTiles(kind, total, genres.mapNotNull { shelf -> cards[shelf.leadId]?.let { Triple(shelf.genre, shelf.count, it) } })
  return KindFeed(cards(picks), withTiles(rows, tiles))
}

/** The tiles stand right under the first row, so that the whole list is never far. */
internal fun withTiles(rows: List<HomeRow>, tiles: HomeRow): List<HomeRow> = rows.take(1) + tiles + rows.drop(1)

/** "Browse by genre": every title first, then the [genres] with their size and leading title. */
internal fun genreTiles(kind: TitleKind, total: Int, genres: List<Triple<String, Int, TitleCard>>): HomeRow {
  val all = allOf(kind)
  val films = kind == TitleKind.Movie
  val everything = CategoryCard(
    CategoryCard.ALL, all.title, if (films) "Every film you have." else "Every series you have.",
    total, artOf(all.title), artOf(all.title), all,
  )
  return HomeRow("genres", "Browse by genre", RowStyle.Browse, categories = listOf(everything) + genres.map { (genre, count, lead) ->
    CategoryCard(
      "genre:$genre", genre, "The best for you first.",
      count, lead.poster, lead.backdrop, genrePage(kind, genre),
    )
  })
}
