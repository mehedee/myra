package com.mehedee.myra.tv.ui.pages

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.LoadState
import androidx.paging.cachedIn
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.*
import com.mehedee.myra.tv.ui.model.*
import com.mehedee.myra.tv.ui.shell.*
import com.mehedee.myra.tv.ui.theme.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

private class BrowseModel(source: LibraryUiSource, kind: TitleKind) : ViewModel() {
  val filter = MutableStateFlow(BrowseFilter())
  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val pages = filter.flatMapLatest { source.browse(kind, it) }.cachedIn(viewModelScope)
}

@Composable
fun BrowseScreen(kind: TitleKind) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val title = if (kind == TitleKind.Movie) "Movies" else "Series"
  val model = viewModel { BrowseModel(shell.source, kind) }
  val filter by model.filter.collectAsState()
  val (facets, retry) = rememberLoad("facets") { shell.source.facets(kind) }
  val options = (facets as? Load.Ready)?.value.orEmpty()
  val cards = model.pages.collectAsLazyPagingItems()
  val refresh = cards.loadState.refresh
  val memory = rememberFocusMemory("All")
  val grid = rememberLazyGridState()
  fun apply(next: BrowseFilter) {
    model.filter.value = next
    scope.launch { grid.scrollToItem(0) }
    if (shell.menu != null) shell.close(false, scope)
  }
  fun filters() {
    lateinit var panel: MenuSpec
    val items = Facet.entries.map { facet ->
      val current = filter.values[facet]
      MenuItem(facet.name, detail = current ?: "All") {
        val choices = listOf("All") + options[facet].orEmpty()
        shell.showMenu(MenuSpec(facet.name, parent = panel, items = choices.map { value ->
          MenuItem(value, if (value == (current ?: "All")) MyraIcons.check else null) {
            val values = if (value == "All") filter.values - facet else filter.values + (facet to value)
            apply(filter.copy(values = values))
          }
        }))
      }
    } + MenuItem("Unwatched only", detail = if (filter.unwatchedOnly) "On" else "Off") {
      apply(filter.copy(unwatchedOnly = !filter.unwatchedOnly))
    }
    panel = MenuSpec("Filters", items = items)
    shell.showMenu(panel)
  }
  val categories = listOf("All") + options[Facet.Genre].orEmpty() + "Other Languages"
  Column(Modifier.fillMaxSize().padding(top = 32.dp, bottom = Layout.safeY)) {
    Text(title, Modifier.padding(start = Layout.contentStart), style = MyraType.headline)
    Row(Modifier.padding(start = 106.dp, end = 50.dp, top = 17.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(6.dp).focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        categories.forEach { category ->
          Chip(category, filter.category == category, {
            apply(if (category == "All") BrowseFilter() else filter.copy(category = category))
          }, Modifier.remembersFocus(memory, category).testTag("category:$category")
            .focusProperties { if (category == "All") left = shell.rail })
        }
      }
      PillButton("Filters", ::filters, Modifier.padding(top = 4.dp).remembersFocus(memory, "filters")
        .testTag("filters"), MyraIcons.settings)
    }
    when {
      facets is Load.Failed -> ErrorState(facets.message, retry)
      refresh is LoadState.Error -> ErrorState("Could not load $title.", cards::retry)
      refresh is LoadState.Loading && cards.itemCount == 0 -> PageSkeleton()
      cards.itemCount == 0 -> EmptyState(MyraIcons.movie, "No matches", "Try another category or filter.",
        "Reset filters", { apply(BrowseFilter()); memory.key = "All"; scope.launch { memory.restore() } })
      else -> {
        Pivot(12.dp) {
          LazyVerticalGrid(GridCells.Fixed(6), Modifier.fillMaxSize(), state = grid,
            contentPadding = PaddingValues(start = 112.dp, end = 48.dp, top = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            items(cards.itemCount, key = cards.itemKey { it.id }) { index ->
              val card = cards[index]
              if (card == null) SkeletonCard() else PosterCard(card, { shell.open(card, title) },
                Modifier.remembersFocus(memory, card.id).testTag("grid:${card.id}")
                  .focusProperties { if (index % 6 == 0) left = shell.rail },
                { shell.showCardMenu(card) }, { shell.playCard(card) })
            }
            if (cards.loadState.append is LoadState.Error) item(span = { GridItemSpan(maxLineSpan) }) {
              PillButton("Retry", cards::retry)
            }
          }
        }
      }
    }
  }
  LaunchedEffect(refresh, cards.itemCount) {
    if (refresh is LoadState.NotLoading && memory.key !in categories && memory.key != "filters" &&
      shell.menu == null && cards.itemSnapshotList.items.none { it.id == memory.key }) {
      memory.key = cards.itemSnapshotList.items.firstOrNull()?.id ?: "All"
      memory.restore()
    }
  }
  PageFocus(memory)
}
