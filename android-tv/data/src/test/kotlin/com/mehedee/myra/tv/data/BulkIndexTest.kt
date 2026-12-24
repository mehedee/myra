package com.mehedee.myra.tv.data

import com.mehedee.myra.tv.core.Kind
import com.mehedee.myra.tv.core.Title
import com.mehedee.myra.tv.data.tmdb.BulkChange
import com.mehedee.myra.tv.data.tmdb.BulkIndex
import com.mehedee.myra.tv.data.tmdb.ListItem
import org.junit.Assert.assertEquals
import org.junit.Test

/** The rules of a match do not depend on the order in which the lists bring the entries. */
class BulkIndexTest {
  private fun film(id: Int, votes: Int) = ListItem(id, title = "Dune", releaseDate = "2021-01-01", voteCount = votes)
  private fun show(id: Int, votes: Int) = ListItem(id, name = "Dark", firstAirDate = "2017-01-01", voteCount = votes)

  private fun <T> orders(items: List<T>): List<List<T>> =
    if (items.size < 2) listOf(items) else items.flatMap { first -> orders(items - first).map { listOf(first) + it } }

  private fun decide(items: List<ListItem>, kind: Kind): Set<Any?> = orders(items).mapTo(HashSet()) { order ->
    val index = BulkIndex()
    index.add(if (kind == Kind.MOVIE) Title("m", "Dune", "2021", kind, emptyList()) else Title("s", "Dark", null, kind, emptyList()), open = true)
    // TMDB may list one entry twice.
    (order + order.first()).forEach { index.offer(it, kind) }
    index.settle(kind, -1).singleOrNull().let { if (it is BulkChange.Match) it.item.id else it }
  }

  @Test fun theBestTwoOfAnyOrderDecide() {
    assertEquals(setOf(1), decide(listOf(film(1, 9000), film(2, 899), film(3, 30)), Kind.MOVIE))
    assertEquals(setOf(BulkChange.Ambiguous("m")), decide(listOf(film(1, 9000), film(2, 900), film(3, 30)), Kind.MOVIE))
    // Seen from the bottom, 30 and 250 are far apart, and so are 250 and 9000.
    assertEquals(setOf(1), decide(listOf(film(3, 30), film(2, 250), film(1, 9000)), Kind.MOVIE))
  }

  @Test fun aSeriesWithoutAYearNeedsTheOnlyEntryOfItsName() {
    assertEquals(setOf(1), decide(listOf(show(1, 200)), Kind.SERIES))
    assertEquals(setOf<Any?>(null), decide(listOf(show(1, 199)), Kind.SERIES))
    assertEquals(setOf(BulkChange.Ambiguous("s")), decide(listOf(show(1, 9000), show(2, 1)), Kind.SERIES))
  }
}
