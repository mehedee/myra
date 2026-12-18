package com.mehedee.myra.tv.ui.pages

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.mehedee.myra.tv.core.home.WorldLanguage
import com.mehedee.myra.tv.ui.components.*
import com.mehedee.myra.tv.ui.model.*
import com.mehedee.myra.tv.ui.shell.*
import com.mehedee.myra.tv.ui.theme.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

private class BrowseModel(source: LibraryUiSource, kind: TitleKind, world: WorldLanguage?) : ViewModel() {
  /** Null until the saved order is read, so the grid is not drawn twice. */
  val filter = MutableStateFlow<BrowseFilter?>(null)
  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val pages = filter.filterNotNull().flatMapLatest { source.browse(kind, it) }.cachedIn(viewModelScope)

  init {
    viewModelScope.launch {
      // A World page lists films and series together and keeps no saved order.
      filter.value = BrowseFilter(sort = if (world == null) source.browseSort(kind) else BrowseSort.RECENT, world = world)
    }
  }
}

@Composable
fun BrowseScreen(kind: TitleKind) {
  BrowseContent(kind, null, if (kind == TitleKind.Movie) "Movies" else "Series")
}

/**
 * The grid, filters and focus of a Movies, Series or World page. With a [world] it lists that
 * language's films and series together. [tabs] draw under the header, in the page's focus.
 */
@Composable
internal fun BrowseContent(
  kind: TitleKind,
  world: WorldLanguage?,
  title: String,
  tabs: (@Composable (FocusMemory) -> Unit)? = null,
  initialFocus: String = "All",
) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val model = viewModel(key = world?.name ?: kind.name) { BrowseModel(shell.source, kind, world) }
  val saved by model.filter.collectAsState()
  val filter = saved ?: BrowseFilter(world = world)
  val (facets, retry) = rememberLoad("facets:${world?.name}") { shell.source.facets(kind, world) }
  val options = (facets as? Load.Ready)?.value.orEmpty()
  val cards = model.pages.collectAsLazyPagingItems()
  // Nothing is loading yet while the saved order is read.
  val refresh = if (saved == null) LoadState.Loading else cards.loadState.refresh
  val memory = rememberFocusMemory(initialFocus)
  val grid = rememberLazyGridState()
  // Another tab starts at the top of its own grid. Coming back to the same tab, after a title page, keeps
  // the place: the key survives leaving the composition, so only a real change scrolls.
  var shownTab by rememberSaveable { mutableStateOf<String?>(null) }
  LaunchedEffect(world) {
    val tab = world?.name.orEmpty()
    if (shownTab != null && shownTab != tab) grid.scrollToItem(0)
    shownTab = tab
  }
  fun apply(next: BrowseFilter) {
    model.filter.value = next
    scope.launch { grid.scrollToItem(0) }
    if (shell.menu != null) shell.close(false, scope)
  }
  /** Everything off, in the same order. */
  fun cleared() = BrowseFilter(sort = filter.sort, world = world)
  fun sorts() {
    shell.showMenu(MenuSpec("Sort", items = BrowseSort.entries.map { sort ->
      MenuItem(sort.label, if (sort == filter.sort) MyraIcons.check else null) {
        apply(filter.copy(sort = sort))
        if (world == null) scope.launch { shell.source.saveBrowseSort(kind, sort) }
      }
    }))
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
  val categories = listOf("All") + options[Facet.Genre].orEmpty() + listOf("Other Languages").filter { world == null }
  val libraries = listOf("All") + options[Facet.Library].orEmpty()
  val chosenLibrary = filter.values[Facet.Library] ?: "All"
  Column(Modifier.fillMaxSize().padding(top = 32.dp, bottom = Layout.safeY)) {
    Row(Modifier.fillMaxWidth().padding(start = Layout.contentStart, end = 140.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(title, Modifier.weight(1f), style = MyraType.headline)
      PillButton("Sort: ${filter.sort.label}", ::sorts, Modifier.remembersFocus(memory, "sort").testTag("sort"))
      Spacer(Modifier.width(9.dp))
      PillButton("Filters", ::filters, Modifier.remembersFocus(memory, "filters").testTag("filters"), MyraIcons.settings)
    }
    if (tabs != null) ChipRow(Modifier.padding(top = 9.dp)) { tabs(memory) }
    // A World tab lists only the libraries its own titles are in, and no row for one library or none.
    if (showLibraryRow(world, libraries)) ChipRow(Modifier.padding(top = 9.dp)) {
      libraries.forEach { library ->
        val key = "library:$library"
        Chip(if (library == "All") "All libraries" else library, chosenLibrary == library, {
          val values = if (library == "All") filter.values - Facet.Library else filter.values + (Facet.Library to library)
          apply(filter.copy(values = values))
        }, Modifier.leftOpensRail(library == "All").remembersFocus(memory, key).testTag(key))
      }
    }
    ChipRow {
      categories.forEach { category ->
        Chip(category, filter.category == category, {
          apply(if (category == "All") cleared() else filter.copy(category = category))
        }, Modifier.leftOpensRail(category == "All").remembersFocus(memory, category).testTag("category:$category"))
      }
    }
    when {
      facets is Load.Failed -> ErrorState(facets.message, retry)
      refresh is LoadState.Error -> ErrorState("Could not load $title.", cards::retry)
      refresh is LoadState.Loading && cards.itemCount == 0 -> PageSkeleton()
      cards.itemCount == 0 -> EmptyState(MyraIcons.movie, "No matches", "Try another category or filter.",
        "Reset filters", { apply(cleared()); memory.key = initialFocus; scope.launch { memory.restore() } })
      else -> {
        // The grid starts 8 dp lower than before: the focused poster grows 6% upward and needs the room.
        Pivot(20.dp) {
          LazyVerticalGrid(GridCells.Fixed(6), Modifier.fillMaxSize(), state = grid,
            contentPadding = PaddingValues(start = 112.dp, end = 48.dp, top = 20.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            items(cards.itemCount, key = cards.itemKey { it.id }) { index ->
              val card = cards[index]
              if (card == null) SkeletonCard() else PosterCard(card, { shell.open(card, title) },
                Modifier.leftOpensRail(index % 6 == 0).remembersFocus(memory, card.id).testTag("grid:${card.id}"),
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
      memory.key != "sort" && !memory.key.startsWith("library:") && !memory.key.startsWith("tab:") &&
      shell.menu == null && cards.itemSnapshotList.items.none { it.id == memory.key }) {
      memory.key = cards.itemSnapshotList.items.firstOrNull()?.id ?: "All"
      memory.restore()
    }
  }
  PageFocus(memory)
}

/** [libraries] begins with "All". A World tab needs two or more real libraries to filter by. */
internal fun showLibraryRow(world: WorldLanguage?, libraries: List<String>): Boolean = world == null || libraries.size > 2

@Composable
internal fun ChipRow(modifier: Modifier = Modifier, chips: @Composable () -> Unit) {
  Row(
    modifier.fillMaxWidth().padding(start = 106.dp, end = 50.dp).horizontalScroll(rememberScrollState())
      .padding(horizontal = 6.dp, vertical = 4.dp).focusGroup(),
    horizontalArrangement = Arrangement.spacedBy(9.dp),
  ) { chips() }
}
