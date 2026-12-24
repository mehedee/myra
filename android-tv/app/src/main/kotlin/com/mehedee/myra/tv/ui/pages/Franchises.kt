@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.Chip
import com.mehedee.myra.tv.ui.components.EmptyState
import com.mehedee.myra.tv.ui.components.FranchiseTile
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.complete
import com.mehedee.myra.tv.ui.franchise.playFranchise
import com.mehedee.myra.tv.ui.franchise.showHiddenFranchises
import com.mehedee.myra.tv.ui.model.FranchiseCard
import com.mehedee.myra.tv.ui.model.FranchiseKind
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.shell.FocusMemory
import com.mehedee.myra.tv.ui.shell.Load
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.MenuItem
import com.mehedee.myra.tv.ui.shell.MenuSpec
import com.mehedee.myra.tv.ui.shell.PageFocus
import com.mehedee.myra.tv.ui.shell.Pivot
import com.mehedee.myra.tv.ui.shell.leftOpensRail
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.rememberLoad
import com.mehedee.myra.tv.ui.shell.remembersFocus
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraType
import kotlinx.coroutines.launch

private const val FILMS = "films"
private const val FRANCHISES = "franchises"
private const val ALL_REGIONS = "All regions"
private const val COLUMNS = 4

/** The order of the Franchises page. */
internal enum class FranchiseSort(val label: String) {
  RECENT("Most recent"), TITLES("Most titles"), YEAR("Release year"), NAME("Name");

  fun order(cards: List<FranchiseCard>): List<FranchiseCard> = when (this) {
    // The source lists the franchise watched last first.
    RECENT -> cards
    TITLES -> cards.sortedWith(compareByDescending<FranchiseCard> { it.onServer }.thenBy { it.name.lowercase() })
    // Newest first by the year of the first film; a franchise without a date goes last.
    YEAR -> cards.sortedWith(compareByDescending<FranchiseCard> { it.firstYear ?: Int.MIN_VALUE }.thenByDescending { it.lastYear ?: Int.MIN_VALUE }.thenBy { it.name.lowercase() })
    NAME -> cards.sortedBy { it.name.lowercase() }
  }
}

/** The region chip a franchise language belongs to. Chips are the World page's set, plus Anime. */
internal fun regionOf(label: String?): String? = when (label?.trim()?.lowercase()) {
  null, "" -> null
  "bengali", "bangla" -> "Bangla"
  "tamil", "telugu", "malayalam", "kannada", "south indian" -> "South Indian"
  "japanese", "anime" -> "Anime"
  else -> label.trim().replaceFirstChar { it.uppercase() }
}

private val regionOrder = listOf("English", "Hindi", "Bangla", "South Indian", "Korean", "Anime")

/**
 * Movies. With franchises on the servers, hidden ones included, it has two tabs, All films and Franchises;
 * without any it is the plain Movies page. Hiding every franchise keeps the tabs: the Franchises tab is the way
 * back to the hidden ones. A tab changes on OK, and focus stays on its chip.
 */
@Composable
fun MoviesScreen() {
  val shell = LocalShell.current
  val (load) = rememberLoad("franchises") { shell.source.franchises() }
  val cards = (load as? Load.Ready)?.value.orEmpty()
  val hidden = (rememberLoad("hiddenFranchises") { shell.source.hiddenFranchises() }.first as? Load.Ready)?.value.orEmpty()
  var tab by rememberSaveable { mutableStateOf(shell.moviesTab ?: FILMS) }
  // Set when focus must land on the tab chip, after OK or Back, and not on the page's first element.
  var onTab by rememberSaveable { mutableStateOf(false) }
  // "See all Franchises" asks for the tab, also when this page comes back from the back stack.
  val requested = shell.moviesTab
  LaunchedEffect(requested) {
    if (requested != null) {
      tab = requested
      shell.moviesTab = null
    }
  }
  if (cards.isEmpty() && hidden.isEmpty()) {
    BrowseScreen(TitleKind.Movie)
    return
  }
  val tabs: @Composable (FocusMemory) -> Unit = { memory ->
    Chip(
      "All films", tab == FILMS, { tab = FILMS; onTab = true },
      Modifier.leftOpensRail().remembersFocus(memory, "tab:$FILMS").testTag("tab:$FILMS"),
    )
    Chip(
      "Franchises", tab == FRANCHISES, { tab = FRANCHISES; onTab = true },
      Modifier.remembersFocus(memory, "tab:$FRANCHISES").testTag("tab:$FRANCHISES"),
    )
  }
  if (tab == FRANCHISES) {
    FranchisesPage(cards, hidden, tabs, firstTab = onTab, backToFilms = { tab = FILMS; onTab = true })
  } else {
    BrowseContent(TitleKind.Movie, null, "Movies", tabs, initialFocus = if (onTab) "tab:$FILMS" else FIRST_FILTER)
  }
}

/** The Franchises tab: universes first, then film series, under region chips. */
@Composable
private fun FranchisesPage(
  all: List<FranchiseCard>,
  hidden: List<FranchiseCard>,
  tabs: @Composable (FocusMemory) -> Unit,
  firstTab: Boolean,
  backToFilms: () -> Unit,
) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  var region by rememberSaveable { mutableStateOf(ALL_REGIONS) }
  var sortName by rememberSaveable { mutableStateOf(FranchiseSort.RECENT.name) }
  var unwatchedOnly by rememberSaveable { mutableStateOf(false) }
  val sort = FranchiseSort.valueOf(sortName)
  val regions = remember(all) {
    val present = all.mapNotNull { regionOf(it.languageLabel) }.toSet()
    listOf(ALL_REGIONS) + regionOrder.filter { it in present } + (present - regionOrder.toSet()).sorted()
  }
  // A region whose last franchise went away shows everything again.
  val chosen = region.takeIf { it in regions } ?: ALL_REGIONS
  // The empty-state button sits below the chips, away from them: Down on a chip reaches it.
  val emptyButton = remember { FocusRequester() }
  val shown = remember(all, chosen, sort, unwatchedOnly) {
    sort.order(all.filter { card ->
      (chosen == ALL_REGIONS || regionOf(card.languageLabel) == chosen) && !(unwatchedOnly && card.complete)
    })
  }
  val universes = shown.filter { it.kind == FranchiseKind.UNIVERSE }
  val series = shown.filter { it.kind == FranchiseKind.SERIES }

  val memory = rememberFocusMemory(if (firstTab) "tab:$FRANCHISES" else shown.firstOrNull()?.let { "f:${it.id}" } ?: "tab:$FRANCHISES")
  val grid = rememberLazyGridState()
  val keys = remember(shown) { shown.map { "f:${it.id}" }.toSet() }
  // Focus is never lost: a card that leaves the page (hidden, filtered) hands focus to the first one.
  LaunchedEffect(keys) {
    val key = memory.key
    if (key.startsWith("f:") && key !in keys) {
      memory.key = keys.firstOrNull() ?: "tab:$FRANCHISES"
      if (shell.menu == null) memory.restore()
    }
  }
  // Back goes to All films first, then out of Movies as usual.
  val back by rememberUpdatedState(backToFilms)
  DisposableEffect(memory) {
    val handler: () -> Boolean = {
      back()
      true
    }
    shell.pageBack = handler
    onDispose { if (shell.pageBack === handler) shell.pageBack = null }
  }

  fun sorts() {
    shell.showMenu(MenuSpec("Sort", items = FranchiseSort.entries.map { option ->
      MenuItem(option.label, if (option == sort) MyraIcons.check else null) {
        sortName = option.name
        shell.close(false, scope)
      }
    }))
  }
  fun filters() {
    shell.showMenu(MenuSpec("Filters", items = listOf(
      MenuItem("Unwatched only", detail = if (unwatchedOnly) "On" else "Off") {
        unwatchedOnly = !unwatchedOnly
        shell.close(false, scope)
      },
      MenuItem("Hidden franchises", detail = if (hidden.isEmpty()) "None" else hidden.size.toString()) {
        if (hidden.isEmpty()) shell.close(false, scope) else shell.showHiddenFranchises(hidden, scope)
      },
    )))
  }

  Column(Modifier.fillMaxSize().padding(top = 32.dp, bottom = Layout.safeY)) {
    Row(Modifier.fillMaxWidth().padding(start = Layout.contentStart, end = 140.dp), verticalAlignment = Alignment.CenterVertically) {
      Text("Movies", Modifier.weight(1f), style = MyraType.headline)
      PillButton("Sort: ${sort.label}", ::sorts, Modifier.remembersFocus(memory, "sort").testTag("sort"))
      Spacer(Modifier.width(9.dp))
      PillButton("Filters", ::filters, Modifier.remembersFocus(memory, "filters").testTag("filters"), MyraIcons.settings)
    }
    ChipRow(Modifier.padding(top = 9.dp)) { tabs(memory) }
    ChipRow {
      regions.forEach { name ->
        val key = "region:$name"
        Chip(
          name, chosen == name, { region = name; scope.launch { grid.scrollToItem(0) } },
          Modifier.leftOpensRail(name == ALL_REGIONS).focusProperties { if (shown.isEmpty()) down = emptyButton }
            .remembersFocus(memory, key).testTag(key),
        )
      }
    }
    if (all.isEmpty()) {
      // Every franchise is hidden: the button brings the list of hidden ones up.
      EmptyState(
        MyraIcons.franchise, "All franchises are hidden", "OK on a hidden franchise shows it again.", "Hidden franchises",
        { shell.showHiddenFranchises(hidden, scope) },
        buttonModifier = Modifier.focusRequester(emptyButton).remembersFocus(memory, "reset").testTag("reset"),
      )
    } else if (shown.isEmpty()) {
      EmptyState(
        MyraIcons.franchise, "No franchises", "Try another region, or turn off Unwatched only.", "Reset filters",
        { region = ALL_REGIONS; unwatchedOnly = false },
        buttonModifier = Modifier.focusRequester(emptyButton).remembersFocus(memory, "reset").testTag("reset"),
      )
    } else {
      Pivot(20.dp) {
        LazyVerticalGrid(
          GridCells.Fixed(COLUMNS), Modifier.fillMaxSize().testTag("franchise:grid"), state = grid,
          contentPadding = PaddingValues(start = Layout.contentStart, end = Layout.safeX, top = 12.dp, bottom = 12.dp),
          horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          group("UNIVERSES", universes, shell, memory)
          group("FILM SERIES", series, shell, memory)
        }
      }
    }
  }
  PageFocus(memory)
}

private fun androidx.compose.foundation.lazy.grid.LazyGridScope.group(
  title: String,
  cards: List<FranchiseCard>,
  shell: com.mehedee.myra.tv.ui.shell.Shell,
  memory: FocusMemory,
) {
  if (cards.isEmpty()) return
  item(key = "group:$title", span = { GridItemSpan(maxLineSpan) }) {
    Text("$title · ${cards.size}", Modifier.padding(top = 10.dp), style = MyraType.section, color = MyraColors.section)
  }
  items(cards.size, key = { cards[it].id }) { index ->
    val card = cards[index]
    val scope = rememberCoroutineScope()
    FranchiseTile(
      card,
      onClick = { shell.openFranchise(card.id, null) },
      modifier = Modifier.leftOpensRail(index % COLUMNS == 0).testTag("grid:${card.id}")
        .remembersFocus(memory, "f:${card.id}"),
      onLongClick = { shell.showFranchiseMenu(card) },
      onPlayKey = { scope.launch { shell.playFranchise(card) } },
    )
  }
}
