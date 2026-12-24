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
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.combine
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private class BrowseModel(source: LibraryUiSource, kind: TitleKind, world: WorldLanguage?, preset: BrowseFilter?) : ViewModel() {
  /** Null until the saved order is read, so the grid is not drawn twice. */
  val filter = MutableStateFlow<BrowseFilter?>(null)
  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val pages = filter.filterNotNull().flatMapLatest { source.browse(kind, it) }.cachedIn(viewModelScope)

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
  BrowseContent(request.kind ?: TitleKind.Movie, null, request.title, preset = request.filter)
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
  preset: BrowseFilter? = null,
) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val model = viewModel(key = preset?.let { "seeAll:$title" } ?: world?.name ?: kind.name) {
    BrowseModel(shell.source, kind, world, preset)
  }
  val saved by model.filter.collectAsState()
  val filter = saved ?: BrowseFilter(world = world)
  val allKinds = preset?.allKinds == true
  val (facets, retry) = rememberLoad("facets:${world?.name}:$allKinds") {
    if (!allKinds) shell.source.facets(kind, world)
    else combine(shell.source.facets(TitleKind.Movie), shell.source.facets(TitleKind.Series)) { films, series ->
      Facet.entries.associateWith { (films[it].orEmpty() + series[it].orEmpty()).distinct() }
    }
  }
  val count by remember(filter) { saved?.let { shell.source.browseCount(kind, it) } ?: flowOf(null) }
    .collectAsStateWithLifecycle(null)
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
  fun filters() {
    // The panels stay open while values are picked, so each one reads the filter as it is now.
    fun now() = model.filter.value ?: filter
    fun change(next: BrowseFilter) {
      model.filter.value = next
      scope.launch { grid.scrollToItem(0) }
    }
    fun panel(at: Int): MenuSpec {
      lateinit var root: MenuSpec
      fun values(parent: MenuSpec, facet: Facet, index: Int): MenuSpec {
        val chosen = now().values[facet].orEmpty()
        val choices = listOf("All") + options[facet].orEmpty()
        return MenuSpec(facet.name, parent = parent, initialIndex = index, items = choices.mapIndexed { i, value ->
          val on = if (value == "All") chosen.isEmpty() else value in chosen
          MenuItem(value, if (on) MyraIcons.check else null) {
            val next = when {
              value == "All" -> emptySet()
              value in chosen -> chosen - value
              else -> chosen + value
            }
            change(now().copy(values = if (next.isEmpty()) now().values - facet else now().values + (facet to next)))
            shell.showMenu(values(panel(facet.ordinal), facet, i))
          }
        })
      }
      val current = now()
      val items = Facet.entries.map { facet ->
        MenuItem(facet.name, detail = current.values[facet]?.joinToString(", ") ?: "All") {
          shell.showMenu(values(root, facet, 0))
        }
      } + listOf(
        MenuItem("Runtime", detail = current.runtime?.label ?: "Any") {
          val ranges = listOf(null) + RuntimeRange.entries
          change(current.copy(runtime = ranges[(ranges.indexOf(current.runtime) + 1) % ranges.size]))
          shell.showMenu(panel(Facet.entries.size))
        },
        MenuItem("Minimum rating", detail = current.minRating?.let { "$it+" } ?: "Any") {
          val ratings = listOf(null, 6, 7, 8)
          change(current.copy(minRating = ratings[(ratings.indexOf(current.minRating) + 1) % ratings.size]))
          shell.showMenu(panel(Facet.entries.size + 1))
        },
        MenuItem("Unwatched only", detail = if (current.unwatchedOnly) "On" else "Off") {
          change(current.copy(unwatchedOnly = !current.unwatchedOnly))
          shell.showMenu(panel(Facet.entries.size + 2))
        },
      )
      root = MenuSpec("Filters", items = items, initialIndex = at)
      return root
    }
    shell.showMenu(panel(0))
  }
  val categories = listOf("All") + options[Facet.Genre].orEmpty()
  // Movies and Series start with the library's categories. A page of one Home row has its own set of titles.
  val shelves = if (world != null || preset != null) emptyList()
    else (rememberLoad("shelves:${kind.name}") { shell.source.categories(kind) }.first as? Load.Ready)?.value.orEmpty()
  val category = preset?.shelf?.let(HomeCategoryKind::fromId)
  val libraries = listOf("All") + options[Facet.Library].orEmpty()
  val chosenLibraries = filter.values[Facet.Library].orEmpty()
  Column(Modifier.fillMaxSize().padding(top = 32.dp, bottom = Layout.safeY)) {
    Row(Modifier.fillMaxWidth().padding(start = Layout.contentStart, end = 140.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(title, style = MyraType.headline, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 300.dp))
      Text(
        count?.let { "$it ${if (it == 1) "title" else "titles"}" }.orEmpty(),
        Modifier.padding(start = 12.dp).weight(1f).testTag("count"), style = MyraType.label, color = MyraColors.text2,
      )
      if (filter.filtered || filter.shelf != preset?.shelf) {
        PillButton("Clear filters", {
          apply(cleared())
          memory.key = initialFocus
          scope.launch { memory.restore() }
        }, Modifier.remembersFocus(memory, "clear").testTag("clear"))
        Spacer(Modifier.width(9.dp))
      }
      if (category != null) PinButton(category, memory)
      PillButton("Sort: ${filter.sort.label}", ::sorts, Modifier.remembersFocus(memory, "sort").testTag("sort"))
      Spacer(Modifier.width(9.dp))
      PillButton("Filters", ::filters, Modifier.remembersFocus(memory, "filters").testTag("filters"), MyraIcons.settings)
    }
    if (category != null) Text(
      category.rule, Modifier.padding(start = Layout.contentStart, top = 6.dp, bottom = 9.dp).widthIn(max = 640.dp),
      style = MyraType.detail, color = MyraColors.text3, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
    if (tabs != null) ChipRow(Modifier.padding(top = 9.dp)) { tabs(memory) }
    // A World tab lists only the libraries its own titles are in, and no row for one library or none.
    if (showLibraryRow(world, libraries)) ChipRow(Modifier.padding(top = 9.dp)) {
      libraries.forEach { library ->
        val key = "library:$library"
        Chip(if (library == "All") "All libraries" else library, if (library == "All") chosenLibraries.isEmpty() else library in chosenLibraries, {
          val values = if (library == "All") filter.values - Facet.Library else filter.values + (Facet.Library to setOf(library))
          apply(filter.copy(values = values))
        }, Modifier.leftOpensRail(library == "All").remembersFocus(memory, key).testTag(key))
      }
    }
    if (shelves.size > 1) ChipRow(Modifier.padding(top = 9.dp)) {
      (listOf<CategoryChip?>(null) + shelves).forEach { chip ->
        val key = "shelf:${chip?.id ?: "all"}"
        Chip(chip?.let { "${it.name}  ${"%,d".format(it.count)}" } ?: "All", filter.shelf == chip?.id, {
          apply(filter.copy(shelf = chip?.id))
        }, Modifier.leftOpensRail(chip == null).remembersFocus(memory, key).testTag(key))
      }
    }
    ChipRow {
      categories.forEach { category ->
        Chip(if (category == "All") "All genres" else category, filter.category == category, {
          apply(filter.copy(category = category))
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
      memory.key != "sort" && memory.key != "clear" && !memory.key.startsWith("library:") && !memory.key.startsWith("shelf:") && memory.key != "pin" && !memory.key.startsWith("tab:") &&
      shell.menu == null && cards.itemSnapshotList.items.none { it.id == memory.key }) {
      memory.key = cards.itemSnapshotList.items.firstOrNull()?.id ?: "All"
      memory.restore()
    }
  }
  PageFocus(memory)
}

/** [libraries] begins with "All". A World tab needs two or more real libraries to filter by; other pages have categories. */
internal fun showLibraryRow(world: WorldLanguage?, libraries: List<String>): Boolean = world != null && libraries.size > 2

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
internal fun ChipRow(modifier: Modifier = Modifier, chips: @Composable () -> Unit) {
  Row(
    modifier.fillMaxWidth().padding(start = 106.dp, end = 50.dp).horizontalScroll(rememberScrollState())
      .padding(horizontal = 6.dp, vertical = 4.dp).focusGroup(),
    horizontalArrangement = Arrangement.spacedBy(9.dp),
  ) { chips() }
}
