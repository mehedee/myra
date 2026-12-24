@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.franchise

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.EntryTile
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.FocusSurface
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import com.mehedee.myra.tv.ui.components.HeroHeight
import com.mehedee.myra.tv.ui.components.HeroPlane
import com.mehedee.myra.tv.ui.components.OnPlane
import com.mehedee.myra.tv.ui.components.PlaneTitle
import com.mehedee.myra.tv.ui.components.rememberPlane
import com.mehedee.myra.tv.ui.theme.Quiet
import com.mehedee.myra.tv.ui.components.MetadataLine
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.PageSkeleton
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.ProgressBar
import com.mehedee.myra.tv.ui.components.ReturnLabel
import com.mehedee.myra.tv.ui.components.films
import com.mehedee.myra.tv.ui.components.greyed
import com.mehedee.myra.tv.ui.components.tag
import com.mehedee.myra.tv.ui.model.FranchiseStatus
import com.mehedee.myra.tv.ui.model.FranchiseDetail
import com.mehedee.myra.tv.ui.model.FranchiseEntry
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.shell.Load
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.MenuItem
import com.mehedee.myra.tv.ui.shell.MenuSpec
import com.mehedee.myra.tv.ui.shell.PageFocus
import com.mehedee.myra.tv.ui.shell.Pivot
import com.mehedee.myra.tv.ui.shell.Shell
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.rememberLoad
import com.mehedee.myra.tv.ui.shell.remembersFocus
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import kotlinx.coroutines.launch

private const val PLAY = "btn:play"
private const val ORDER = "btn:order"
private const val WATCHLIST = "btn:watchlist"

private fun entryKey(entry: FranchiseEntry) = "entry:${entry.tmdbId}"

/** The page of one franchise: its progress, the main button and every entry in order. */
@Composable
fun FranchiseScreen(id: String, focusTitleId: String?) {
  val shell = LocalShell.current
  val (load, retry) = rememberLoad("franchise:$id") { shell.source.franchise(id) }
  when (load) {
    Load.Loading -> PageSkeleton(Layout.safeX)
    is Load.Failed -> {
      val memory = rememberFocusMemory("retry")
      ErrorState(load.message, retry, buttonModifier = Modifier.remembersFocus(memory, "retry"))
      PageFocus(memory)
    }
    is Load.Ready -> {
      val detail = load.value
      if (detail == null) {
        val memory = rememberFocusMemory("retry")
        ErrorState("This franchise is no longer in the library.", retry, buttonModifier = Modifier.remembersFocus(memory, "retry"))
        PageFocus(memory)
      } else {
        Content(detail, focusTitleId)
      }
    }
  }
}

/** Entries in the chosen order. Story order lists only the entries that have a story place. */
internal fun FranchiseDetail.ordered(story: Boolean): List<FranchiseEntry> {
  if (!story || !hasStoryOrder) return entries
  val placed = entries.filter { it.storyPosition != null }.sortedBy { it.storyPosition }
  return placed.ifEmpty { entries }
}

internal fun FranchiseEntry.number(story: Boolean) = if (story) storyPosition ?: position else position

@Composable
private fun Content(detail: FranchiseDetail, focusTitleId: String?) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val card = detail
  var storySaved by rememberSaveable(card.id) { mutableStateOf(false) }
  val story = storySaved && detail.hasStoryOrder
  val order = remember(detail, story) { detail.ordered(story) }
  val next = remember(order) { nextEntry(order) }
  val target = remember(order) { playTarget(order) }
  val focusEntry = remember(order, focusTitleId) { focusTitleId?.let { id -> order.firstOrNull { it.titleId == id } } }
  val memory = rememberFocusMemory(focusEntry?.let(::entryKey) ?: PLAY)
  val row = rememberFocusMemory((focusEntry ?: next ?: order.firstOrNull())?.let(::entryKey).orEmpty())
  val play = remember { FocusRequester() }
  // A new order starts at its first entry; the list would otherwise stay on the entry it showed first.
  val list = androidx.compose.runtime.key(story) { rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, order.indexOf(focusEntry) - 1)) }
  val missing = order.count { it.status == FranchiseStatus.NOT_ON_SERVERS }
  val upcoming = order.count { it.status == FranchiseStatus.UPCOMING }
  val inWatchlist = detail.entries.mapNotNull { it.card }.let { cards -> cards.isNotEmpty() && cards.all { it.watchlisted } }

  val plane = rememberPlane(card.art)
  Column(Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxWidth().heightIn(min = HeroHeight)) {
      HeroPlane(plane, Modifier.matchParentSize())
      OnPlane(plane) {
        Column(Modifier.padding(start = Layout.titleStart, top = 34.dp, bottom = 20.dp)) {
          ReturnLabel("Franchises")
          Spacer(Modifier.height(14.dp))
          PlaneTitle(card.name, 372.dp)
          Spacer(Modifier.height(6.dp))
          Text(
            listOfNotNull(
              card.kind.tag, if (detail.entries.any { it.isSeries }) "${detail.total} titles" else films(detail.total), detail.years, card.languageLabel,
            ).joinToString(" · "),
            style = MyraType.menu, maxLines = 1,
          )
          detail.overview?.let {
            Text(
              it, Modifier.padding(top = 8.dp).widthIn(max = 372.dp), style = MyraType.body, color = Quiet.text2,
              maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
          }
          Spacer(Modifier.height(12.dp))
          ProgressBar(if (card.onServer > 0) card.watched.toFloat() / card.onServer else 0f, Modifier.width(250.dp).testTag("franchise:progress"))
          Text(
            listOfNotNull(
              if (card.onServer > 0 && card.watched >= card.onServer) "All ${card.onServer} watched" else "${card.watched} of ${card.onServer} watched",
              next?.let { "next is #${it.number(story)} ${it.title}" },
            ).joinToString(", "),
            Modifier.padding(top = 7.dp).widthIn(max = 372.dp), style = MyraType.detail, color = Quiet.text2, maxLines = 1, overflow = TextOverflow.Ellipsis,
          )
          Spacer(Modifier.height(14.dp))
          Row(
            Modifier
              .focusProperties { enter = { if (it == FocusDirection.Enter) FocusRequester.Default else play } }
              .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
          ) {
            PillButton(
              if (next == null && target != null) "Watch again from #${target.number(story)}" else "Play next",
              { target?.let { shell.playEntry(it) } },
              Modifier.focusRequester(play).remembersFocus(memory, PLAY).testTag(PLAY),
              MyraIcons.play, prominent = true,
            )
            if (detail.hasStoryOrder) {
              PillButton(if (story) "Story order" else "Release order", { storySaved = !storySaved }, Modifier.remembersFocus(memory, ORDER).testTag(ORDER))
            }
            PillButton(
              if (inWatchlist) "In Watchlist" else "Watchlist",
              {
                val cards = detail.entries.mapNotNull { it.card }
                scope.launch { cards.filter { it.watchlisted == inWatchlist }.forEach { shell.source.toggleWatchlist(it.id) } }
              },
              Modifier.remembersFocus(memory, WATCHLIST).testTag(WATCHLIST),
              if (inWatchlist) MyraIcons.bookmarkFilled else MyraIcons.plus,
            )
          }
        }
      }
    }
    Spacer(Modifier.height(14.dp))
    Row(Modifier.padding(horizontal = Layout.titleStart), verticalAlignment = Alignment.Bottom) {
      Text("Entries", style = MyraType.title)
      Text(
        listOfNotNull(
          if (story) "story order" else "release order",
          "$missing not on your servers".takeIf { missing > 0 },
          "$upcoming upcoming".takeIf { upcoming > 0 },
        ).joinToString(" · "),
        Modifier.padding(start = 8.dp), style = MyraType.caption, color = MyraColors.text3, maxLines = 1,
      )
    }
    Pivot(Layout.titleStart) {
      LazyRow(
        Modifier.fillMaxWidth().testTag("franchise:entries")
          .focusProperties {
            enter = { if (it == FocusDirection.Down) row.entry else FocusRequester.Default }
            exit = {
              when (it) {
                FocusDirection.Up -> play
                FocusDirection.Left, FocusDirection.Right -> FocusRequester.Cancel
                else -> FocusRequester.Default
              }
            }
          }
          .focusGroup(),
        state = list,
        contentPadding = PaddingValues(start = Layout.titleStart, end = Layout.titleStart, top = 12.dp, bottom = Layout.safeY),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        itemsIndexed(order, key = { _, entry -> entry.tmdbId }) { _, entry ->
          val key = entryKey(entry)
          EntryTile(
            entry, entry.number(story), next = entry == next,
            onClick = { shell.openEntry(entry, card.name, scope) },
            modifier = Modifier.remembersFocus(memory, key).remembersFocus(row, key).testTag(key),
            onLongClick = entry.card?.let { c -> { shell.showCardMenu(c) } },
            onPlayKey = { if (!entry.greyed) shell.playEntry(entry) },
          )
        }
      }
    }
  }
  PageFocus(memory)
}

/** Opens the page of an entry. An entry that is not on the servers shows a small panel instead. */
internal fun Shell.openEntry(entry: FranchiseEntry, from: String, scope: kotlinx.coroutines.CoroutineScope) {
  val id = entry.titleId
  if (id == null || entry.greyed) {
    showUnavailable(entry, scope)
    return
  }
  sourceLabel = from
  openTitle(id, if (entry.isSeries || isSeriesId(id)) TitleKind.Series else TitleKind.Movie, false)
}

/** "Iron Dawn · 2008 · Not on your servers". */
internal fun Shell.showUnavailable(entry: FranchiseEntry, scope: kotlinx.coroutines.CoroutineScope) {
  val state = if (entry.status == FranchiseStatus.UPCOMING) "Upcoming" else "Not on your servers"
  showMenu(MenuSpec(entry.title, listOfNotNull(entry.year?.toString(), state).joinToString(" · "), listOf(
    MenuItem("Close") { close(false, scope) },
  )))
}
