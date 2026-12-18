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
import com.mehedee.myra.tv.ui.components.HeroBackdrop
import com.mehedee.myra.tv.ui.components.MetadataLine
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.PageSkeleton
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.ProgressBar
import com.mehedee.myra.tv.ui.components.ReturnLabel
import com.mehedee.myra.tv.ui.components.films
import com.mehedee.myra.tv.ui.components.greyed
import com.mehedee.myra.tv.ui.components.tag
import com.mehedee.myra.tv.ui.model.EntryStatus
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
  val card = detail.card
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
  val missing = order.count { it.status == EntryStatus.NOT_ON_SERVERS }
  val upcoming = order.count { it.status == EntryStatus.UPCOMING }
  val inWatchlist = detail.entries.mapNotNull { it.card }.let { cards -> cards.isNotEmpty() && cards.all { it.watchlisted } }

  Box(Modifier.fillMaxSize()) {
    HeroBackdrop(card.art)
    Column(Modifier.fillMaxSize().padding(top = 26.dp)) {
      Column(Modifier.padding(horizontal = 52.dp)) {
        ReturnLabel("Franchises")
        Spacer(Modifier.height(26.dp))
        Text(
          "${card.kind.tag} · ${if (detail.entries.any { it.isSeries }) "${detail.entries.size} TITLES" else films(detail.entries.size).uppercase()} · ${card.onServer} ON YOUR SERVERS",
          style = MyraType.section, color = MyraColors.currentIcon, maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Text(card.name, Modifier.widthIn(max = 660.dp), style = MyraType.display, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        MetadataLine(listOfNotNull(detail.years, card.languageLabel))
        Spacer(Modifier.height(14.dp))
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
          Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
              if (card.onServer > 0 && card.watched >= card.onServer) "All ${card.onServer} watched" else "${card.watched} of ${card.onServer} watched",
              Modifier.weight(1f), style = MyraType.label.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
            )
            if (next != null) Text("Up next: #${next.number(story)} ${next.title}", style = MyraType.caption, color = MyraColors.text3, maxLines = 1)
          }
          Spacer(Modifier.height(7.dp))
          ProgressBar(if (card.onServer > 0) card.watched.toFloat() / card.onServer else 0f, Modifier.fillMaxWidth().testTag("franchise:progress"), height = 5)
        }
        detail.overview?.let {
          Spacer(Modifier.height(11.dp))
          Text(it, Modifier.widthIn(max = 470.dp), style = MyraType.body, color = MyraColors.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
      }
      Spacer(Modifier.height(14.dp))
      Row(
        Modifier.padding(horizontal = Layout.safeX).padding(6.dp)
          .focusProperties { enter = { if (it == FocusDirection.Enter) FocusRequester.Default else play } }
          .focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
      ) {
        PillButton(
          if (next == null && target != null) "Watch again from #${target.number(story)}" else "Play next unwatched",
          { target?.let { shell.playEntry(it) } },
          Modifier.focusRequester(play).remembersFocus(memory, PLAY).testTag(PLAY),
          MyraIcons.play,
        )
        if (detail.hasStoryOrder) {
          OrderToggle(story, { storySaved = !storySaved }, Modifier.remembersFocus(memory, ORDER).testTag(ORDER))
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
      Spacer(Modifier.height(14.dp))
      Row(Modifier.padding(horizontal = 52.dp), verticalAlignment = Alignment.Bottom) {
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
      Pivot(52.dp) {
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
          contentPadding = PaddingValues(start = 52.dp, end = 52.dp, top = 12.dp, bottom = Layout.safeY),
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
  val state = if (entry.status == EntryStatus.UPCOMING) "Upcoming" else "Not on your servers"
  showMenu(MenuSpec(entry.title, listOfNotNull(entry.year?.toString(), state).joinToString(" · "), listOf(
    MenuItem("Close") { close(false, scope) },
  )))
}

/** One control with two choices; OK flips it. */
@Composable
private fun OrderToggle(story: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
  FocusSurface(
    onToggle, if (story) "Story order, press OK for release order" else "Release order, press OK for story order",
    MyraShapes.pill, modifier.height(38.dp),
    containerColor = MyraColors.surfaceRaised, focusedContainerColor = MyraColors.focusFill,
    contentColor = MyraColors.text2, focusedContentColor = MyraColors.ink,
  ) {
    Row(Modifier.align(Alignment.Center).padding(horizontal = 5.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
      Segment("Release order", !story)
      Segment("Story order", story)
    }
  }
}

@Composable
private fun Segment(label: String, on: Boolean) {
  Box(
    Modifier.height(28.dp).then(if (on) Modifier.background(MyraColors.selected, MyraShapes.pill) else Modifier).padding(horizontal = 11.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      label, style = MyraType.action.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
      color = if (on) MyraColors.selectedText else androidx.compose.ui.graphics.Color.Unspecified, maxLines = 1,
    )
  }
}
