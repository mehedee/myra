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
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.paging.map
import androidx.tv.material3.Text
import com.mehedee.myra.tv.core.home.HomeCategoryKind
import com.mehedee.myra.tv.core.home.WorldLanguage
import com.mehedee.myra.tv.ui.components.*
import com.mehedee.myra.tv.ui.model.*
import com.mehedee.myra.tv.ui.shell.*
import com.mehedee.myra.tv.ui.theme.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/** A poster, and which reading of the titles it belongs to. */
private class Poster(val serial: Int, val card: TitleCard)

/** What the page shows for one filter. [serial] changes with the titles, not with the counts. */
private class Grid(
  val serial: Int, val filter: BrowseFilter, val options: BrowseOptions?, val titles: GridTitles,
  val posters: Flow<PagingData<Poster>>, val job: Job,
)

/** The [Grid] whose posters are on screen. */
private class OnScreen(var grid: Grid? = null)

private class BrowseModel(source: LibraryUiSource, request: BrowseRequest) : ViewModel() {
  private val kind = request.kind ?: TitleKind.Movie

  /** Null until the saved order is read, so the grid is not drawn twice. */
  val filter = MutableStateFlow<BrowseFilter?>(null)
  private val attempt = MutableStateFlow(0)
  val failed = MutableStateFlow(false)
  /** How many posters the grid has read, so that a rebuild reads as many and the page keeps its place. */
  var read = 0
  private var last: Grid? = null

  /**
   * The one result of the page: what is counted and what is listed come from the same pass over the library. The
   * pass belongs to the page, so it ends when the page is left, and with the filter.
   */
  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val grid: StateFlow<Grid?> = combine(filter.filterNotNull(), attempt) { filter, _ -> filter }
    .flatMapLatest { filter ->
      flow { emitAll(source.browsePage(kind, filter, last?.titles)) }
        .map {
          failed.value = false
          next(filter, it)
        }
        .catch { failed.value = true }
    }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

  /** The posters. The last ones stay, so that the page comes back as it was left. */
  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val posters: Flow<PagingData<Poster>> = grid.filterNotNull().distinctUntilChangedBy { it.serial }.flatMapLatest { it.posters }
    .shareIn(viewModelScope, SharingStarted.WhileSubscribed(), 1)

  /** The counts of the posters on screen, for the panel. */
  val options = MutableStateFlow<BrowseOptions?>(null)

  private fun next(filter: BrowseFilter, page: BrowsePage): Grid {
    val old = last
    if (old != null && old.titles === page.titles) return Grid(old.serial, filter, page.options, old.titles, old.posters, old.job).also { last = it }
    old?.job?.cancel()
    val job = SupervisorJob(viewModelScope.coroutineContext.job)
    val serial = (old?.serial ?: 0) + 1
    val posters = page.titles.read(if (old?.filter == filter) read else 0).map { data -> data.map { Poster(serial, it) } }
      .cachedIn(CoroutineScope(viewModelScope.coroutineContext + job))
    return Grid(serial, filter, page.options, page.titles, posters, job).also { last = it }
  }

  fun retry() {
    attempt.value++
  }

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
  val found by model.grid.collectAsStateWithLifecycle()
  val failed by model.failed.collectAsStateWithLifecycle()
  val cards = model.posters.collectAsLazyPagingItems()
  val posters = cards.itemSnapshotList.items
  // Nothing is loading yet while the saved order is read, and while the titles are looked up.
  val refresh = if (found == null) LoadState.Loading else cards.loadState.refresh
  // New counts wait for their posters, so that both change together.
  val onScreen = remember(model) { OnScreen() }
  found?.let { next ->
    val drawn = if (posters.isEmpty()) (next.options?.shown ?: 0) == 0 else posters[0].serial == next.serial
    if (drawn || refresh is LoadState.Error) onScreen.grid = next
  }
  val shown = onScreen.grid
  SideEffect {
    if (shown != null) model.options.value = shown.options
    if (posters.isNotEmpty()) model.read = posters.size
  }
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
        shown?.options?.let { counts ->
          listOf(count(counts, shown.filter.activeCount > 0), shown.filter.summary).filter(String::isNotEmpty).joinToString(" · ")
        }.orEmpty(),
        Modifier.padding(start = 14.dp, end = 14.dp, top = if (tabs == null) 6.dp else 0.dp).weight(1f).testTag("count"),
        style = MyraType.label, color = MyraColors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis,
      )
      PillButton(
        if (active == 0) "Filter and sort" else "Filter and sort · $active", { shell.showMenu(filterPanel(controls, shell.showMenu)) },
        Modifier.leftOpensRail(tabs == null).remembersFocus(memory, FILTER).testTag(FILTER), MyraIcons.filters,
      )
    }
    when {
      failed && cards.itemCount == 0 -> ErrorState("Could not load ${request.title}.", model::retry)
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
          items(cards.itemCount, key = cards.itemKey { it.card.id }) { index ->
            val card = cards[index]?.card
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
  val current by rememberUpdatedState(posters)
  SideEffect {
    memory.reveal = { key ->
      val at = current.indexOfFirst { it.card.id == key }
      if (at >= 0) grid.scrollToItem(at)
    }
  }
  LaunchedEffect(refresh, posters, menuOpen) {
    if (refresh !is LoadState.NotLoading) return@LaunchedEffect
    val start = !entered && memory.key == FILTER && !menuOpen
    entered = true
    if (menuOpen) return@LaunchedEffect
    val first = posters.firstOrNull()?.card?.id
    when {
      // "Clear filters" goes when a rebuild brings titles.
      first != null && (start || memory.key == "clear") -> memory.key = first
      isControl(memory.key) -> return@LaunchedEffect
      posters.any { it.card.id == memory.key } -> {
        // It may have moved out of the part of the grid that is drawn.
        repeat(2) { withFrameNanos { } }
        if (memory.isDrawn) return@LaunchedEffect
      }
      // A poster that left the page, also behind a title or a menu, hands the focus to one in view.
      else -> memory.key = posters.getOrNull(grid.firstVisibleItemIndex.coerceAtMost(posters.lastIndex))?.card?.id ?: FILTER
    }
    if (!shell.railFocused) memory.restore()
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
