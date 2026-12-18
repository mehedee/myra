package com.mehedee.myra.tv.ui.home

import com.mehedee.myra.tv.ui.model.FranchiseCard
import com.mehedee.myra.tv.ui.model.HomeChoices
import com.mehedee.myra.tv.ui.model.HomeFeed
import com.mehedee.myra.tv.ui.model.HomeRow
import com.mehedee.myra.tv.ui.model.RowStyle

/** The id Customise Home stores for the row. */
internal const val FRANCHISES_ROW = "franchises"

/** The key of the last card of the row, which opens the whole page. */
internal const val SEE_ALL = "all"

/**
 * Adds the Franchises row to [this] Home. Where it goes follows Customise Home: [choices] lists the rows
 * in the viewer's order, and the row is left out when it is hidden there. Without choices it follows
 * "New on your servers". With no franchise there is no row.
 */
internal fun HomeFeed.withFranchises(franchises: List<FranchiseCard>, choices: HomeChoices?): HomeFeed {
  if (franchises.isEmpty()) return this
  val mine = choices?.categories?.firstOrNull { it.id == FRANCHISES_ROW }
  if (mine != null && !mine.shown) return this
  val row = HomeRow(FRANCHISES_ROW, "Franchises", RowStyle.Franchises, franchises = franchises)
  val order = choices?.categories?.map { it.id }.orEmpty()
  val rank = order.indexOf(FRANCHISES_ROW)
  val at = if (rank < 0) {
    val after = rows.indexOfFirst { it.id == "recent" }.takeIf { it >= 0 } ?: rows.indexOfFirst { it.id == "upnext" }
    after + 1
  } else {
    fun rankOf(other: HomeRow): Int? = when {
      other.id == "upnext" -> order.indexOf("continueWatching")
      other.id.startsWith("collection-") -> order.indexOf("collections")
      else -> order.indexOf(other.id)
    }.takeIf { it >= 0 }
    rows.indexOfFirst { other -> rankOf(other)?.let { it > rank } == true }.takeIf { it >= 0 } ?: rows.size
  }
  return copy(rows = rows.toMutableList().apply { add(at.coerceIn(0, size), row) })
}
