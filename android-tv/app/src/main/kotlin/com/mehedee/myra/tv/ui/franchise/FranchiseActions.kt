package com.mehedee.myra.tv.ui.franchise

import com.mehedee.myra.tv.ui.model.FranchiseStatus
import com.mehedee.myra.tv.ui.model.FranchiseCard
import com.mehedee.myra.tv.ui.model.FranchiseDetail
import com.mehedee.myra.tv.ui.model.FranchiseEntry
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.components.films
import com.mehedee.myra.tv.ui.shell.MenuItem
import com.mehedee.myra.tv.ui.shell.MenuSpec
import com.mehedee.myra.tv.ui.shell.Shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

/** Title ids start with their kind, as in `series|the apiary|`. */
internal fun isSeriesId(titleId: String) = titleId.startsWith("series|")

/** Plays a film, or opens the page of a series. */
internal fun Shell.playTitle(titleId: String) {
  if (isSeriesId(titleId)) openTitle(titleId, TitleKind.Series, false) else play.onPlay(titleId, null)
}

/** An entry that can be opened: it is on the servers. */
internal val FranchiseEntry.onServers: Boolean get() = titleId != null && !greyedOut
private val FranchiseEntry.greyedOut: Boolean get() = status == FranchiseStatus.NOT_ON_SERVERS || status == FranchiseStatus.UPCOMING

/**
 * The entry "Play next unwatched" starts: the first in [order] that is on the servers, not watched and not
 * turned down (the card's "next" skips those too). A part-way entry counts, so it resumes. Missing and
 * upcoming entries are skipped.
 */
internal fun nextEntry(order: List<FranchiseEntry>): FranchiseEntry? =
  order.firstOrNull { it.onServers && it.status != FranchiseStatus.WATCHED && !it.declined }

/** What the main button of a franchise page starts: the next entry, or the first one again when all are watched. */
internal fun playTarget(order: List<FranchiseEntry>): FranchiseEntry? =
  nextEntry(order) ?: order.firstOrNull { it.onServers }

/** Starts a franchise entry: its card resumes or plays, a series opens its page. */
internal fun Shell.playEntry(entry: FranchiseEntry) {
  val id = entry.titleId ?: return
  val card = entry.card
  if (card != null) playCard(card) else playTitle(id)
}

/** Starts the next unwatched title of a franchise, from a card. A franchise that is complete starts again from #1. */
internal suspend fun Shell.playFranchise(card: FranchiseCard) {
  val next = card.nextTitleId
  if (next != null) {
    playTitle(next)
    return
  }
  source.franchise(card.id).first()?.entries?.let(::playTarget)?.let { playEntry(it) }
}

/** Marks every title of the franchise that is on the servers as watched. */
internal suspend fun LibraryUiSource.markFranchiseWatched(id: String) {
  val detail: FranchiseDetail = franchise(id).first() ?: return
  detail.entries.filter { it.titleId != null && it.status != FranchiseStatus.WATCHED }
    .forEach { setWatched(it.titleId!!, true) }
}

/** The panel of hidden franchises: OK on one shows it again. */
internal fun Shell.showHiddenFranchises(hidden: List<FranchiseCard>, scope: CoroutineScope) {
  showMenu(MenuSpec(
    "Hidden franchises", "OK shows a franchise again",
    hidden.map { card ->
      MenuItem(card.name, detail = films(card.total)) {
        close(false, scope)
        scope.launch { source.hideFranchise(card.id, false) }
      }
    },
    section = "FRANCHISE",
  ))
}
