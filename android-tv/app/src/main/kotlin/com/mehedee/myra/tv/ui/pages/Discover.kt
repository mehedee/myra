package com.mehedee.myra.tv.ui.pages

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import com.mehedee.myra.tv.ui.components.EmptyState
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.home.FRANCHISES_ROW
import com.mehedee.myra.tv.ui.home.HERO_KEY
import com.mehedee.myra.tv.ui.home.LoadingHome
import com.mehedee.myra.tv.ui.home.ShelfPage
import com.mehedee.myra.tv.ui.model.FranchiseCard
import com.mehedee.myra.tv.ui.model.HeroItem
import com.mehedee.myra.tv.ui.model.HomeFeed
import com.mehedee.myra.tv.ui.model.HomeRow
import com.mehedee.myra.tv.ui.model.KindFeed
import com.mehedee.myra.tv.ui.model.RowStyle
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.shell.FocusMemory
import com.mehedee.myra.tv.ui.shell.Load
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.PageFocus
import com.mehedee.myra.tv.ui.shell.leftOpensRail
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.rememberLoad
import com.mehedee.myra.tv.ui.shell.remembersFocus

/** Fewer franchises than this get no row on Movies. Title pages and Home still lead to them. */
private const val FRANCHISES_FROM = 6

/**
 * Movies or Series: one suggestion to play, to swap or to read about, over rows by reason. The whole list and
 * the genres are tiles under the first row. The filters are on the pages that those tiles open.
 */
@Composable
fun DiscoverScreen(kind: TitleKind) {
  val shell = LocalShell.current
  val (load, retry) = rememberLoad("discover:${kind.name}") { shell.source.discover(kind) }
  when (load) {
    Load.Loading -> LoadingHome()
    is Load.Failed -> {
      val memory = rememberFocusMemory("retry")
      ErrorState(load.message, retry, buttonModifier = Modifier.leftOpensRail().remembersFocus(memory, "retry"))
      PageFocus(memory)
    }
    is Load.Ready -> if (load.value.picks.isEmpty() && load.value.rows.isEmpty()) {
      val memory = rememberFocusMemory("action")
      EmptyState(
        if (kind == TitleKind.Movie) MyraIcons.movie else MyraIcons.series,
        if (kind == TitleKind.Movie) "No movies yet" else "No series yet",
        "Myra shows them here once it has read your servers.",
        "Open Settings", { shell.showSettings() },
        buttonModifier = Modifier.leftOpensRail().remembersFocus(memory, "action").testTag("discover:empty"),
      )
      PageFocus(memory)
    } else Suggestions(kind, load.value)
  }
}

@Composable
private fun Suggestions(kind: TitleKind, found: KindFeed) {
  val shell = LocalShell.current
  val franchises = if (kind == TitleKind.Movie) franchiseRow() else null
  var shown by rememberSaveable { mutableStateOf<String?>(null) }
  var seen by rememberSaveable { mutableStateOf(listOf<String>()) }
  // True after every pick was shown and the first one came back.
  var again by rememberSaveable { mutableStateOf(false) }
  val picks = found.picks
  val pick = picks.firstOrNull { it.id == shown } ?: picks.firstOrNull { it.id !in seen } ?: picks.firstOrNull()
  // Every suggestion that was on screen counts as shown, and stays while it may be suggested: one that a rebuild takes
  // away and brings back must not return to the hero.
  LaunchedEffect(pick?.id) {
    val now = pick?.id ?: return@LaunchedEffect
    shown = now
    if (now !in seen) seen = seen + now
  }
  fun another() {
    val now = pick?.id ?: return
    val next = picks.firstOrNull { it.id != now && it.id !in seen }
    if (next == null) again = true
    if (next == null) seen = listOf(now)
    shown = (next ?: picks.firstOrNull { it.id != now } ?: return).id
  }
  val feed = remember(pick, found.rows, franchises) {
    HomeFeed(pick?.let { HeroItem(it, "") }, found.rows + listOfNotNull(franchises))
  }
  ShelfPage(
    feed,
    {
      when {
        it.card.resume != null -> "Pick up where you left off"
        again -> "You have seen every suggestion, so from the start"
        kind == TitleKind.Movie -> "A film for tonight"
        else -> "A series for tonight"
      }
    },
  ) { hero, memory, play -> PickButtons(hero.card, memory, play, if (picks.size > 1) ::another else null) }
}

/** The hidden franchises count too: "See all" is the way back to them. */
@Composable
private fun franchiseRow(): HomeRow? {
  val shell = LocalShell.current
  val listed = rememberLoad("homeFranchises") { shell.source.homeFranchises() }.first
  val hidden = rememberLoad("hiddenFranchises") { shell.source.hiddenFranchises() }.first
  return remember(listed, hidden) {
    fun cards(load: Load<List<FranchiseCard>>) = (load as? Load.Ready)?.value.orEmpty()
    HomeRow(FRANCHISES_ROW, "Franchises", RowStyle.Franchises, franchises = cards(listed).take(20))
      .takeIf { cards(listed).size + cards(hidden).size >= FRANCHISES_FROM }
  }
}

/** Play, another title in its place, and the title's page. Everything else is in the menu of a long OK. */
@Composable
private fun PickButtons(card: TitleCard, memory: FocusMemory, play: FocusRequester, another: (() -> Unit)?) {
  val shell = LocalShell.current
  val menu = { shell.showCardMenu(card) }
  PillButton(
    if (card.resume != null) "Resume" else "Play",
    // A series starts with its next episode.
    onClick = { shell.play.onPlay(card.id, card.resume?.versionId) },
    icon = MyraIcons.play, prominent = true, onLongClick = menu,
    modifier = Modifier.leftOpensRail().focusRequester(play).remembersFocus(memory, HERO_KEY).testTag("hero:play"),
  )
  if (another != null) PillButton(
    "Suggest another", another, Modifier.remembersFocus(memory, ANOTHER).testTag(ANOTHER), onLongClick = menu,
  )
  PillButton("Details", { shell.open(card) }, Modifier.remembersFocus(memory, "hero:details").testTag("hero:details"), onLongClick = menu)
  // The last other pick left while its button had the focus.
  LaunchedEffect(another == null) {
    if (another == null && memory.key == ANOTHER) {
      memory.key = HERO_KEY
      if (shell.menu == null && !shell.railFocused) memory.restore()
    }
  }
}

private const val ANOTHER = "hero:another"
