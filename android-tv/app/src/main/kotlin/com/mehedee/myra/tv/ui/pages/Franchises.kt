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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.mehedee.myra.tv.ui.components.PageSkeleton
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.complete
import com.mehedee.myra.tv.ui.franchise.playFranchise
import com.mehedee.myra.tv.ui.franchise.showHiddenFranchises
import com.mehedee.myra.tv.ui.model.FranchiseCard
import com.mehedee.myra.tv.ui.model.FranchiseKind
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

/** Every franchise on the servers: universes first, then film series, under region chips. */
@Composable
fun FranchisesScreen() {
  val shell = LocalShell.current
  val listed = rememberLoad("franchises") { shell.source.franchises() }.first
  val hidden = (rememberLoad("hiddenFranchises") { shell.source.hiddenFranchises() }.first as? Load.Ready)?.value.orEmpty()
  if (listed is Load.Loading) PageSkeleton() else FranchisesPage((listed as? Load.Ready)?.value.orEmpty(), hidden)
}

@Composable
private fun FranchisesPage(all: List<FranchiseCard>, hidden: List<FranchiseCard>) {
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

  val memory = rememberFocusMemory(shown.firstOrNull()?.let { "f:${it.id}" } ?: "reset")
  // Down from the chips returns to the last card, or to the first one of another region.
  val inGrid = rememberFocusMemory(shown.firstOrNull()?.let { "f:${it.id}" }.orEmpty())
  val grid = rememberLazyGridState()
  val keys = remember(shown) { shown.map { "f:${it.id}" }.toSet() }
  // Focus is never lost: a card that leaves the page (hidden, filtered) hands focus to the first one.
  LaunchedEffect(keys) {
    val key = memory.key
    if (inGrid.key !in keys) inGrid.key = keys.firstOrNull().orEmpty()
    if (key.startsWith("f:") && key !in keys || key == "reset" && keys.isNotEmpty()) {
      memory.key = keys.firstOrNull() ?: "reset"
      if (shell.menu == null) memory.restore()
    }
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
      Text("Franchises", Modifier.weight(1f), style = MyraType.headline)
      PillButton("Sort: ${sort.label}", ::sorts, Modifier.remembersFocus(memory, "sort").testTag("sort"))
      Spacer(Modifier.width(9.dp))
      PillButton("Filters", ::filters, Modifier.remembersFocus(memory, "filters").testTag("filters"), MyraIcons.settings)
    }
    ChipRow(Modifier.padding(top = 9.dp)) {
      regions.forEach { name ->
        val key = "region:$name"
        Chip(
          name, chosen == name, {
            if (chosen != name) inGrid.key = ""
            region = name
            scope.launch { grid.scrollToItem(0) }
          },
          Modifier.leftOpensRail(name == ALL_REGIONS).focusProperties { down = if (shown.isEmpty()) emptyButton else inGrid.entry }
            .remembersFocus(memory, key).testTag(key),
        )
      }
    }
    if (all.isEmpty()) {
      // Every franchise is hidden: the button brings the list of hidden ones up.
      EmptyState(
        MyraIcons.franchise, if (hidden.isEmpty()) "No franchises" else "All franchises are hidden",
        if (hidden.isEmpty()) "No film series on your servers has two films." else "OK on a hidden franchise shows it again.",
        if (hidden.isEmpty()) "Go to Home" else "Hidden franchises",
        { if (hidden.isEmpty()) shell.openHome() else shell.showHiddenFranchises(hidden, scope) },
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
          group("Universes", universes, shell, memory, inGrid)
          group("Film series", series, shell, memory, inGrid)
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
  inGrid: FocusMemory,
) {
  if (cards.isEmpty()) return
  item(key = "group:$title", span = { GridItemSpan(maxLineSpan) }) {
    Text("$title · ${cards.size}", Modifier.padding(top = 10.dp), style = MyraType.section, color = MyraColors.text2)
  }
  items(cards.size, key = { cards[it].id }) { index ->
    val card = cards[index]
    val scope = rememberCoroutineScope()
    FranchiseTile(
      card,
      onClick = { shell.openFranchise(card.id, null) },
      modifier = Modifier.leftOpensRail(index % COLUMNS == 0).testTag("grid:${card.id}")
        .remembersFocus(memory, "f:${card.id}").remembersFocus(inGrid, "f:${card.id}"),
      onLongClick = { shell.showFranchiseMenu(card) },
      onPlayKey = { scope.launch { shell.playFranchise(card) } },
    )
  }
}
