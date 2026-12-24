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
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.core.home.HomeCategoryKind
import com.mehedee.myra.tv.core.home.WorldLanguage
import com.mehedee.myra.tv.ui.components.*
import com.mehedee.myra.tv.ui.model.*
import com.mehedee.myra.tv.ui.shell.*
import com.mehedee.myra.tv.ui.theme.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private class BrowseModel(source: LibraryUiSource, kind: TitleKind, world: WorldLanguage?, preset: BrowseFilter?) : ViewModel() {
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
      // A World page lists films and series together and keeps no saved order.
      filter.value = preset ?: if (world != null) BrowseFilter(world = world)
      else BrowseFilter(sort = source.browseSort(kind), reverse = source.browseReverse(kind))
    }
  }
}

@Composable
fun BrowseScreen(kind: TitleKind) {
  BrowseContent(kind, null, if (kind == TitleKind.Movie) "Movies" else "Series")
}

/** The titles of one Home row, with the sort and filters it starts with. */
@Composable
fun SeeAllScreen(request: BrowseRequest) {
  BrowseContent(request.kind ?: TitleKind.Movie, null, request.title, preset = request.filter, choosesKind = request.choosesKind)
}

/**
 * The grid, filters and focus of a Movies, Series or World page. With a [world] it lists that
 * language's films and series together. [tabs] draw under the header, in the page's focus, and on Movies
 * share their row with the categories. [choosesKind] offers All, Movies and Series there.
 */
@Composable
internal fun BrowseContent(
  kind: TitleKind,
  world: WorldLanguage?,
  title: String,
  tabs: (@Composable (FocusMemory) -> Unit)? = null,
  initialFocus: String = FIRST_FILTER,
  preset: BrowseFilter? = null,
  choosesKind: Boolean = false,
) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val model = viewModel(key = preset?.let { "seeAll:$title" } ?: world?.name ?: kind.name) {
    BrowseModel(shell.source, kind, world, preset)
  }
  val saved by model.filter.collectAsState()
  val filter = saved ?: BrowseFilter(world = world)
  val options by model.options.collectAsStateWithLifecycle()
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
  fun cleared() = filter.cleared().copy(shelf = preset?.shelf)
  fun order(next: BrowseFilter) {
    apply(next)
    if (world == null && preset == null) scope.launch { shell.source.saveBrowseSort(kind, next.sort, next.reverse) }
  }
  fun sorts() {
    shell.showMenu(MenuSpec("Sort", items = BrowseSort.entries.map { sort ->
      MenuItem(sort.label, if (sort == filter.sort) MyraIcons.check else null) { order(filter.copy(sort = sort, reverse = false)) }
    } + MenuItem("Reverse order", detail = if (filter.reverse) "On" else "Off") { order(filter.copy(reverse = !filter.reverse)) }))
  }
  /** From an open panel, which stays. */
  val controls = remember(model) {
    FilterControls(model.filter, model.options) { next ->
      model.filter.value = next
      scope.launch { grid.scrollToItem(0) }
    }
  }
  // A page whose titles share one library has nothing to choose there.
  val offersLibrary = offersLibrary(options?.values?.get(Facet.Library).orEmpty().map { it.label })
  // Movies and Series start with the library's categories. A page of one Home row has its own set of titles.
  val shelves = if (world != null || preset != null) emptyList()
    else (rememberLoad("shelves:${kind.name}") { shell.source.categories(kind) }.first as? Load.Ready)?.value.orEmpty()
  val category = preset?.shelf?.let(HomeCategoryKind::fromId)
  val active = filter.activeCount + if (filter.shelf != preset?.shelf) 1 else 0
  Column(Modifier.fillMaxSize().padding(top = 32.dp, bottom = Layout.safeY)) {
    Row(Modifier.fillMaxWidth().padding(start = Layout.contentStart, end = 140.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(title, style = MyraType.headline, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = if (category != null) 230.dp else 300.dp))
      Text(
        options?.let { "%,d of %s".format(it.shown, titles(it.total)) }.orEmpty(),
        Modifier.padding(start = 12.dp, end = 9.dp).weight(1f).testTag("count"), style = MyraType.label, color = MyraColors.text2,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
      )
      if (category != null) PinButton(category, memory)
      PillButton("Sort: ${filter.sort.label}", ::sorts, Modifier.remembersFocus(memory, "sort").testTag("sort"))
    }
    if (category != null) Text(
      category.rule, Modifier.padding(start = Layout.contentStart, top = 6.dp, bottom = 9.dp).widthIn(max = 640.dp),
      style = MyraType.detail, color = MyraColors.text3, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
    if (choosesKind) ChipRow(Modifier.padding(top = 9.dp)) {
      listOf(null, TitleKind.Movie, TitleKind.Series).forEach { only ->
        val key = "kind:${only?.name ?: "All"}"
        val label = when (only) { null -> "All"; TitleKind.Movie -> "Movies"; TitleKind.Series -> "Series" }
        Chip(label, filter.only == only, { apply(filter.copy(only = only)) },
          Modifier.leftOpensRail(only == null).remembersFocus(memory, key).testTag(key))
      }
    }
    if (tabs != null || shelves.size > 1) ChipRow(Modifier.padding(top = 9.dp)) {
      tabs?.invoke(memory)
      if (shelves.size > 1) {
        if (tabs != null) Box(Modifier.padding(horizontal = 3.dp).align(Alignment.CenterVertically).size(1.dp, 20.dp).background(MyraColors.track))
        (listOf<CategoryChip?>(null) + shelves).forEach { chip ->
          val key = "shelf:${chip?.id ?: "all"}"
          Chip(chip?.let { "${it.name}  ${"%,d".format(it.count)}" } ?: if (tabs == null) "All" else "All categories", filter.shelf == chip?.id, {
            apply(filter.copy(shelf = chip?.id))
          }, Modifier.leftOpensRail(chip == null && tabs == null).remembersFocus(memory, key).testTag(key))
        }
      }
    }
    ChipRow(Modifier.padding(top = if (choosesKind || tabs != null || shelves.size > 1) 0.dp else 9.dp)) {
      chipFacets.forEach { facet ->
        val key = "facet:${facet.name}"
        Chip(facetLabel(facet, filter), !filter.values[facet].isNullOrEmpty(), { shell.showMenu(facetPanel(controls, facet)) },
          Modifier.leftOpensRail(key == FIRST_FILTER).remembersFocus(memory, key).testTag(key), opens = true)
      }
      Chip("Hide watched", filter.unwatchedOnly, { apply(filter.copy(unwatchedOnly = !filter.unwatchedOnly)) },
        Modifier.remembersFocus(memory, "watched").testTag("watched"),
        leading = if (!filter.unwatchedOnly) null else ({ Icon(MyraIcons.check, null, Modifier.size(12.dp)) }))
      val more = filter.moreCount + if (filter.values[Facet.Library].isNullOrEmpty()) 0 else 1
      Chip(if (more == 0) "More" else "More · $more", more > 0, { shell.showMenu(morePanel(controls, offersLibrary, shell.showMenu)) },
        Modifier.remembersFocus(memory, "more").testTag("more"), opens = true)
      if (active > 0) Chip("Clear $active", false, {
        apply(cleared())
        memory.key = initialFocus
        scope.launch { memory.restore() }
      }, Modifier.remembersFocus(memory, "clear").testTag("clear"))
    }
    when {
      refresh is LoadState.Error -> ErrorState("Could not load $title.", cards::retry)
      refresh is LoadState.Loading && cards.itemCount == 0 -> PageSkeleton()
      cards.itemCount == 0 -> EmptyState(MyraIcons.movie, "No matches", "Try another category or filter.",
        "Reset filters", { apply(cleared()); memory.key = initialFocus; scope.launch { memory.restore() } })
      else -> {
        // The grid starts 8 dp lower than before: the focused poster grows 6% upward and needs the room.
        Pivot(20.dp) {
          LazyVerticalGrid(GridCells.Fixed(6), Modifier.fillMaxSize(), state = grid,
            contentPadding = PaddingValues(start = Layout.contentStart, end = 48.dp, top = 20.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            items(cards.itemCount, key = cards.itemKey { it.id }) { index ->
              val card = cards[index]
              if (card == null) SkeletonCard() else PosterCard(card, { shell.open(card, title) },
                Modifier.leftOpensRail(index % 6 == 0).remembersFocus(memory, card.id).testTag("grid:${card.id}"),
                { shell.showCardMenu(card) }, { shell.playCard(card) }, grid = true)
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
    if (refresh is LoadState.NotLoading && !isControl(memory.key) && shell.menu == null &&
      cards.itemSnapshotList.items.none { it.id == memory.key }) {
      memory.key = cards.itemSnapshotList.items.firstOrNull()?.id ?: FIRST_FILTER
      memory.restore()
    }
  }
  PageFocus(memory)
}

/** The facets with a chip of their own. The library is behind "More". */
private val chipFacets = listOf(Facet.Genre, Facet.Language, Facet.Year, Facet.Quality, Facet.Source)

/** Where focus starts: Down goes to the grid, and Up to the categories. */
internal const val FIRST_FILTER = "facet:Genre"

private val controlKeys = listOf("facet:", "shelf:", "kind:", "tab:", "watched", "more", "clear", "sort", "pin")

/** True for the focus key of a chip or button; the others are title ids. */
private fun isControl(key: String) = controlKeys.any { if (it.endsWith(':')) key.startsWith(it) else key == it }

/** A page needs two or more libraries to filter by. */
internal fun offersLibrary(libraries: List<String>): Boolean = libraries.size > 1

/** Pins the category of this page to the top of Home, or takes it off again. */
@Composable
private fun PinButton(category: HomeCategoryKind, memory: FocusMemory) {
  val source = LocalShell.current.source as? HomeCustomiser ?: return
  val scope = rememberCoroutineScope()
  val choices = (rememberLoad("homeChoices") { source.homeChoices() }.first as? Load.Ready)?.value ?: return
  val pinned = choices.categories.firstOrNull { it.id == category.id }?.pinned ?: return
  PillButton(
    if (pinned) "Unpin from Home" else "Pin to Home", { scope.launch { source.setHomePinned(category.id, !pinned) } },
    Modifier.remembersFocus(memory, "pin").testTag("pin"),
  )
  Spacer(Modifier.width(9.dp))
}

@Composable
internal fun ChipRow(modifier: Modifier = Modifier, chips: @Composable RowScope.() -> Unit) {
  Row(
    modifier.fillMaxWidth().padding(start = 106.dp, end = 50.dp).horizontalScroll(rememberScrollState())
      .padding(horizontal = 6.dp, vertical = 4.dp).focusGroup(),
    horizontalArrangement = Arrangement.spacedBy(9.dp),
      content = chips,
  )
}
