package com.mehedee.myra.tv.ui.pages

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.LoadState
import androidx.paging.cachedIn
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.tv.material3.Text
import com.mehedee.myra.tv.core.home.HomeCategoryKind
import com.mehedee.myra.tv.core.home.WorldLanguage
import com.mehedee.myra.tv.ui.components.*
import com.mehedee.myra.tv.ui.model.*
import com.mehedee.myra.tv.ui.shell.*
import com.mehedee.myra.tv.ui.theme.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private class BrowseModel(source: LibraryUiSource, request: BrowseRequest) : ViewModel() {
  private val kind = request.kind ?: TitleKind.Movie

  /** Null until the saved order is read, so the grid is not drawn twice. */
  val filter = MutableStateFlow<BrowseFilter?>(null)
  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val pages = filter.filterNotNull().flatMapLatest { source.browse(kind, it) }.cachedIn(viewModelScope)

  /** Holds the last counts until the next ones are ready, so an open panel never empties. */
  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val options: StateFlow<BrowseOptions?> = filter.filterNotNull()
    .flatMapLatest { chosen -> source.browseOptions(kind, chosen).catch { emit(null) } }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

  init {
    viewModelScope.launch {
      filter.value = if (!request.keepsSort) request.filter
      else request.filter.copy(sort = source.browseSort(kind), reverse = source.browseReverse(kind))
    }
  }
}

/** Every title, a genre, a category or the titles of one row. A new page starts without filters. */
@Composable
fun SeeAllScreen(request: BrowseRequest) = GridPage(request)

/** World's titles of one language, films and series together. [tabs] stand in the place of the title. */
@Composable
internal fun WorldGrid(language: WorldLanguage, initialFocus: String, tabs: @Composable (FocusMemory) -> Unit) =
  GridPage(BrowseRequest("World", null, BrowseFilter(world = language)), initialFocus, tabs)

/** One line, and the posters right under it: a title, how many titles, and one button for sort and filters. */
@Composable
private fun GridPage(request: BrowseRequest, initialFocus: String? = null, tabs: (@Composable (FocusMemory) -> Unit)? = null) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val world = request.filter.world
  val model = viewModel(key = "grid:${request.title}:${world?.name}") { BrowseModel(shell.source, request) }
  val saved by model.filter.collectAsState()
  val filter = saved ?: request.filter
  val options by model.options.collectAsStateWithLifecycle()
  val cards = model.pages.collectAsLazyPagingItems()
  // Nothing is loading yet while the saved order is read.
  val refresh = if (saved == null) LoadState.Loading else cards.loadState.refresh
  // The button holds the focus until there is a poster to give it to.
  val memory = rememberFocusMemory(initialFocus ?: FILTER)
  val grid = rememberLazyGridState()
  // Another tab starts at the top of its own grid. Coming back to the same tab, after a title page, keeps
  // the place: the key survives leaving the composition, so only a real change scrolls.
  var shownTab by rememberSaveable { mutableStateOf<String?>(null) }
  LaunchedEffect(world) {
    val tab = world?.name.orEmpty()
    if (shownTab != null && shownTab != tab) grid.scrollToItem(0)
    shownTab = tab
  }
  val category = request.filter.shelf?.let(HomeCategoryKind::fromId)
  /** The panel stays open, so the page changes behind it. */
  val controls = remember(model) {
    FilterControls(model.filter, model.options, category) { next ->
      val before = model.filter.value
      model.filter.value = next
      scope.launch {
        grid.scrollToItem(0)
        if (request.keepsSort && request.kind != null && (before?.sort != next.sort || before.reverse != next.reverse)) {
          shell.source.saveBrowseSort(request.kind, next.sort, next.reverse)
        }
      }
    }
  }
  val active = filter.activeCount
  Column(Modifier.fillMaxSize().padding(top = 28.dp, bottom = Layout.safeY)) {
    // The clock stands at the end of this line.
    Row(Modifier.fillMaxWidth().padding(start = Layout.contentStart, end = 140.dp).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
      if (tabs != null) Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(9.dp)) { tabs(memory) }
      else Text(request.title, style = MyraType.headline, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 340.dp).testTag("page:title"))
      Text(
        options?.let { listOf(count(it, active > 0), filter.summary).filter(String::isNotEmpty).joinToString(" · ") }.orEmpty(),
        Modifier.padding(start = 14.dp, end = 14.dp, top = if (tabs == null) 6.dp else 0.dp).weight(1f).testTag("count"),
        style = MyraType.label, color = MyraColors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis,
      )
      PillButton(
        if (active == 0) "Filter and sort" else "Filter and sort · $active", { shell.showMenu(filterPanel(controls, shell.showMenu)) },
        Modifier.leftOpensRail(tabs == null).remembersFocus(memory, FILTER).testTag(FILTER), MyraIcons.filters,
      )
    }
    when {
      refresh is LoadState.Error -> ErrorState("Could not load ${request.title}.", cards::retry)
      refresh is LoadState.Loading && cards.itemCount == 0 -> GridSkeleton()
      cards.itemCount == 0 -> EmptyState(
        MyraIcons.movie, "No matches", if (active > 0) "Nothing has all of: ${filter.summary}." else "No title is here any more.",
        if (active > 0) "Clear filters" else "Go to Home",
        {
          memory.key = initialFocus ?: FILTER
          if (active > 0) controls.change(filter.cleared()) else shell.openHome()
          scope.launch { memory.restore() }
        },
        buttonModifier = Modifier.remembersFocus(memory, "clear").testTag("clear"),
      )
      else -> Pivot(20.dp) {
        // The focused poster grows 6% upward and needs the 20 dp.
        LazyVerticalGrid(GridCells.Fixed(COLUMNS), Modifier.fillMaxSize().testTag("grid"), state = grid,
          contentPadding = PaddingValues(start = Layout.contentStart, end = Layout.safeX, top = 20.dp, bottom = 12.dp),
          horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
          items(cards.itemCount, key = cards.itemKey { it.id }) { index ->
            val card = cards[index]
            if (card == null) SkeletonCard() else PosterCard(card, { shell.open(card, request.title) },
              Modifier.leftOpensRail(index % COLUMNS == 0).remembersFocus(memory, card.id).testTag("grid:${card.id}"),
              { shell.showCardMenu(card) }, { shell.playCard(card) }, grid = true)
          }
          if (cards.loadState.append is LoadState.Error) item(span = { GridItemSpan(maxLineSpan) }) {
            PillButton("Retry", cards::retry)
          }
        }
      }
    }
  }
  // The first poster takes the focus once, when the page opens.
  var entered by rememberSaveable { mutableStateOf(initialFocus != null) }
  val menuOpen = shell.menu != null
  LaunchedEffect(refresh, cards.itemCount, menuOpen) {
    if (refresh !is LoadState.NotLoading) return@LaunchedEffect
    val shown = cards.itemSnapshotList.items
    val start = !entered && memory.key == FILTER && !menuOpen
    entered = true
    // A poster that left the page hands the focus to the first one, also after its menu closed.
    val lost = !isControl(memory.key) && shown.none { it.id == memory.key }
    if (!menuOpen && (start && shown.isNotEmpty() || lost)) {
      memory.key = shown.firstOrNull()?.id ?: FILTER
      memory.restore()
    }
  }
  PageFocus(memory)
}

private const val COLUMNS = 6

/** The one button of a grid page. */
internal const val FILTER = "filter"

/** True for the focus key of a button or a tab; the others are title ids. */
private fun isControl(key: String) = key == FILTER || key == "clear" || key.startsWith("tab:")

/** "1,284 of 26,950" while a filter is on, else "26,950 titles". */
private fun count(options: BrowseOptions, filtered: Boolean) =
  if (filtered) "%,d of %,d".format(options.shown, options.total) else titles(options.total)

/** The posters of the page to come, under its line. */
@Composable
private fun GridSkeleton() {
  Column(Modifier.padding(start = Layout.contentStart, top = 20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
    repeat(2) { Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { repeat(COLUMNS) { SkeletonCard() } } }
  }
}

@Composable
internal fun ChipRow(modifier: Modifier = Modifier, chips: @Composable RowScope.() -> Unit) {
  Row(
    modifier.fillMaxWidth().padding(start = Layout.contentStart - 6.dp, end = 50.dp).horizontalScroll(rememberScrollState())
      .padding(horizontal = 6.dp, vertical = 4.dp).focusGroup(),
    horizontalArrangement = Arrangement.spacedBy(9.dp), content = chips,
  )
}
