@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.mehedee.myra.tv.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import androidx.compose.foundation.layout.size
import com.mehedee.myra.tv.ui.components.FranchiseTile
import com.mehedee.myra.tv.ui.components.HeroButtonRow
import com.mehedee.myra.tv.ui.components.HeroContent
import com.mehedee.myra.tv.ui.components.HeroPlane
import com.mehedee.myra.tv.ui.components.HeroText
import com.mehedee.myra.tv.ui.components.OnPlane
import com.mehedee.myra.tv.ui.components.PlaneTitle
import com.mehedee.myra.tv.ui.components.rememberPlane
import com.mehedee.myra.tv.ui.components.SeeAllTile
import com.mehedee.myra.tv.ui.components.tag
import com.mehedee.myra.tv.ui.components.films
import com.mehedee.myra.tv.ui.franchise.playFranchise
import com.mehedee.myra.tv.ui.model.FranchiseCard
import com.mehedee.myra.tv.ui.model.HomeChoices
import com.mehedee.myra.tv.ui.model.HomeCustomiser
import com.mehedee.myra.tv.ui.components.EmptyState
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.LandscapeTile
import com.mehedee.myra.tv.ui.components.MetadataLine
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.PosterCard
import com.mehedee.myra.tv.ui.theme.Motion
import com.mehedee.myra.tv.ui.model.HeroItem
import com.mehedee.myra.tv.ui.model.HomeFeed
import com.mehedee.myra.tv.ui.model.HomeRow
import com.mehedee.myra.tv.ui.model.RowStyle
import com.mehedee.myra.tv.library.categoryPage
import com.mehedee.myra.tv.ui.components.CategoryTile
import com.mehedee.myra.tv.ui.components.titles
import com.mehedee.myra.tv.ui.model.CategoryCard
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TonightFeed
import com.mehedee.myra.tv.ui.shell.FocusMemory
import com.mehedee.myra.tv.ui.shell.leftOpensRail
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.Load
import com.mehedee.myra.tv.ui.shell.PageFocus
import com.mehedee.myra.tv.ui.shell.Pivot
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.rememberLoad
import com.mehedee.myra.tv.ui.shell.rememberLoadState
import com.mehedee.myra.tv.ui.shell.remembersFocus
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.LocalReducedMotion
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraType
import com.mehedee.myra.tv.ui.theme.Quiet
import com.mehedee.myra.tv.ui.theme.Spacing
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import com.mehedee.myra.tv.ui.model.TitleInsight
import kotlin.math.roundToInt

internal const val HERO_KEY = "hero:play"
private val rowTitleHeight = 44.dp

/** Row ids hold colons ("recommended:shortOnTime"), so a focus key uses a separator that no id has. */
private const val KEY_SEPARATOR = '\u001F'

internal fun cardKey(row: String, id: String) = "$row$KEY_SEPARATOR$id"

/** The row of a focus key; "hero" for the hero's buttons. */
internal fun rowOfKey(key: String) =
  if (KEY_SEPARATOR in key) key.substringBefore(KEY_SEPARATOR) else key.substringBefore(':')

private fun cardTag(row: String, id: String) = "$row:$id"

/** How long a card holds focus before its details are read and shown. */
private const val DETAIL_DELAY = 600L

/** [tonight] is read by the Tonight row only: it changes every minute, and a feed does not hold it. */
private fun HomeRow.keys(tonight: TonightFeed? = null): List<String> = when (style) {
  RowStyle.Tonight -> tonightKeys(tonight)
  RowStyle.Franchises -> franchises.map { cardKey(id, it.id) } + cardKey(id, SEE_ALL)
  RowStyle.Browse -> categories.map { cardKey(id, it.id) }
  else -> items.map { cardKey(id, it.id) } + listOfNotNull(seeAll?.let { cardKey(id, SEE_ALL) })
}

private fun HomeFeed.firstRowKey(tonight: TonightFeed?): String = rows.firstOrNull()?.keys(tonight)?.firstOrNull() ?: HERO_KEY

@Composable
fun HomeScreen() {
  val shell = LocalShell.current
  val (load, retry) = rememberLoad("home") { shell.source.home() }
  when (load) {
    Load.Loading -> LoadingHome()
    is Load.Failed -> {
      val memory = rememberFocusMemory("retry")
      ErrorState(load.message, retry, buttonModifier = Modifier.remembersFocus(memory, "retry"))
      PageFocus(memory)
    }
    is Load.Ready -> if (load.value.hero == null && load.value.rows.isEmpty()) {
      val memory = rememberFocusMemory("action")
      EmptyState(
        MyraIcons.movie,
        "Your library is empty",
        "Add a source in Settings. Myra indexes it and shows your films and series here.",
        "Open Settings",
        onAction = { shell.showSettings() },
        buttonModifier = Modifier.remembersFocus(memory, "action"),
      )
      PageFocus(memory)
    } else {
      // The Franchises row joins when its data and the Customise Home layout are known. Neither blocks Home.
      val (franchises) = rememberLoad("homeFranchises") { shell.source.homeFranchises() }
      val customiser = shell.source as? HomeCustomiser
      val layout = if (customiser != null) rememberLoad("homeChoices") { customiser.homeChoices() }.first else null
      val ready = customiser == null || layout is Load.Ready
      // The Tonight line moves on by the minute. It is not read here, so that only its own row is drawn again.
      val evening = rememberLoadState("tonight") { shell.source.tonight() }
      val tonight = remember(evening) { derivedStateOf { (evening.value as? Load.Ready)?.value } }
      val feed = remember(load.value, franchises, layout) {
        val cards = (franchises as? Load.Ready)?.value.orEmpty()
        if (!ready) load.value else load.value.withFranchises(cards, ((layout as? Load.Ready<*>)?.value as? HomeChoices))
      }
      ShelfPage(feed, { if (it.card.resume != null) "Pick up where you left off" else "A good one for tonight" }, tonight) { hero, memory, play ->
        HomeButtons(hero.card, memory, play)
      }
    }
  }
}

/**
 * A hero over rows: Home, Movies and Series. [line] stands over the hero's title. [buttons] draws the hero's
 * buttons; their focus keys start with "hero", and the first one is "hero:play" on the given requester.
 * [tonight] is what the Tonight row shows.
 */
@Composable
internal fun ShelfPage(
  feed: HomeFeed,
  line: (HeroItem) -> String,
  tonight: State<TonightFeed?>? = null,
  buttons: @Composable (HeroItem, FocusMemory, FocusRequester) -> Unit,
) {
  val shell = LocalShell.current
  val memory = rememberFocusMemory(
    if (feed.hero != null) HERO_KEY else feed.firstRowKey(Snapshot.withoutReadObservation { tonight?.value }),
  )
  val list = rememberLazyListState()
  val scope = rememberCoroutineScope()
  val cards = remember(feed) {
    buildMap {
      feed.rows.forEach { row ->
        row.items.forEach { put(cardKey(row.id, it.id), it) }
      }
    }
  }
  val currentFeed by rememberUpdatedState(feed)
  val currentCards by rememberUpdatedState(cards)
  fun cardOf(key: String): TitleCard? = currentCards[key] ?: tonight?.value?.blocks?.takeIf { blocks ->
    blocks.isNotEmpty() && currentFeed.rows.any { it.style == RowStyle.Tonight && it.id == rowOfKey(key) }
  }?.firstOrNull { it.card.id == key.substringAfter(KEY_SEPARATOR) }?.card

  // In the rows the hero shrinks and the backdrop and header follow the focused card.
  val inRows = remember(memory) { derivedStateOf { !memory.key.startsWith("hero") } }
  val preview = remember(memory) {
    var last: TitleCard? = null
    derivedStateOf {
      (cardOf(memory.key) ?: last?.let { previous -> currentCards.values.firstOrNull { it.id == previous.id } }
        ?: currentFeed.hero?.card).also { last = it }
    }
  }

  // A focused franchise card puts that franchise in the header. The last card of the row keeps the last one.
  val franchiseCards = remember(feed) {
    buildMap { feed.rows.forEach { row -> row.franchises.forEach { put(cardKey(row.id, it.id), it) } } }
  }
  val currentFranchises by rememberUpdatedState(franchiseCards)
  val franchisePreview = remember(memory) {
    var last: FranchiseCard? = null
    derivedStateOf {
      val key = memory.key
      (currentFranchises[key] ?: last?.takeIf { key == cardKey(FRANCHISES_ROW, SEE_ALL) })
        ?.also { last = it }
    }
  }

  val categoryCards = remember(feed) {
    buildMap { feed.rows.forEach { row -> row.categories.forEach { put(cardKey(row.id, it.id), it) } } }
  }
  val currentCategories by rememberUpdatedState(categoryCards)
  val categoryPreview = remember(memory) { derivedStateOf { currentCategories[memory.key] } }

  // Focus is never lost: when the focused card leaves its row, move to a neighbour.
  val order = remember(memory) { HashMap<String, List<String>>() }
  // The last focused key of each row, for a Home without a hero.
  val lastInRow = remember(memory) { HashMap<String, String>() }
  LaunchedEffect(memory) { snapshotFlow { memory.key }.collect { lastInRow[rowOfKey(it)] = it } }
  val rowStates = remember(memory) { HashMap<String, LazyListState>() }
  SideEffect {
    memory.reveal = { key ->
      val at = currentFeed.rows.indexOfFirst { it.id == rowOfKey(key) }
      if (at >= 0) {
        list.scrollToItem(at)
        withFrameNanos { }
        val item = currentFeed.rows.getOrNull(at)?.takeIf { it.style != RowStyle.Tonight }?.keys()?.indexOf(key) ?: -1
        if (item >= 0) rowStates[rowOfKey(key)]?.scrollToItem(item)
      }
    }
  }
  /** After a change of the rows, or of the titles on the Tonight line. */
  suspend fun follow() {
    val evening = tonight?.value
    val key = memory.key
    val rowId = rowOfKey(key)
    val now = feed.rows.firstOrNull { it.id == rowId }?.keys(evening).orEmpty()
    val hero = feed.hero
    val moved = when {
      rowId == "hero" && hero == null -> feed.firstRowKey(evening)
      rowId == "hero" || key in now -> null
      else -> {
        val index = order[rowId]?.indexOf(key) ?: 0
        now.getOrNull(index.coerceIn(0, maxOf(0, now.lastIndex)))
          ?: if (hero != null) HERO_KEY else feed.firstRowKey(evening)
      }
    }
    feed.rows.forEach { order[it.id] = it.keys(evening) }
    if (moved != null) {
      memory.key = moved
      if (rowId == "hero" && hero == null) list.scrollToItem(0)
      if (shell.menu == null && !shell.railFocused) memory.restore()
    }
  }
  LaunchedEffect(feed) {
    snapshotFlow { tonight?.value?.blocks?.map { it.card.id } }.collect { follow() }
  }

  DisposableEffect(memory) {
    val back: () -> Boolean = {
      // Up to the hero, or without one to the first row; from there Back leaves the page.
      val first = currentFeed.rows.firstOrNull()
      val hero = currentFeed.hero != null
      val wasInRows = if (hero) inRows.value else first != null && rowOfKey(memory.key) != first.id
      if (wasInRows) {
        memory.key = if (hero) HERO_KEY
        else lastInRow[first!!.id]?.takeIf { it in first.keys(tonight?.value) } ?: currentFeed.firstRowKey(tonight?.value)
        scope.launch {
          list.scrollToItem(0)
          memory.restore()
        }
      }
      wasInRows
    }
    shell.pageBack = back
    onDispose { if (shell.pageBack === back) shell.pageBack = null }
  }

  val heroFraction = animateFloatAsState(
    if (inRows.value) COMPACT_HERO else FULL_HERO,
    if (LocalReducedMotion.current) snap() else tween(Motion.page),
    label = "hero",
  )

  val heroId = feed.hero?.card?.id
  val heroInsight by remember(heroId) { heroId?.let(shell.source::insight) ?: flowOf(null) }.collectAsStateWithLifecycle(null)
  // What follows the focus is read in [RowsHeader] and while drawing. A move must not compose this page.
  val plane = rememberPlane {
    if (inRows.value) categoryPreview.value?.backdrop ?: franchisePreview.value?.art ?: preview.value?.backdrop
    else currentFeed.hero?.card?.backdrop
  }
  // The hidden buttons of the hero keep their ink while the plane follows the rows.
  val heroInk = remember(plane) {
    var last = Color.Unspecified
    derivedStateOf { if (inRows.value && last.isSpecified) last else plane.ink.value.also { last = it } }
  }
  Column(Modifier.fillMaxSize()) {
    Box(
      // The height is read in layout, so the animation does not recompose the header.
      Modifier.fillMaxWidth().layout { measurable, constraints ->
        val height = (constraints.maxHeight * heroFraction.value).roundToInt()
        val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
        layout(placeable.width, height) { placeable.place(0, 0) }
      },
      contentAlignment = Alignment.CenterStart,
    ) {
      HeroPlane(plane, Modifier.matchParentSize())
      OnPlane(plane, heroInk) {
        val hero = feed.hero
        if (hero != null) {
          val play = remember { FocusRequester() }
          val details = heroInsight?.takeIf { it.id == hero.card.id }
          // The hero stays composed while hidden, so Up from the first row can reach its buttons.
          HeroContent(
            line(hero), hero.card, details, hero.card.reason ?: details?.reason,
            Modifier.padding(start = Layout.contentStart).wrapContentHeight(unbounded = true)
              .graphicsLayer { alpha = if (inRows.value) 0f else 1f },
          ) { HeroButtonRow(play, shell.rail) { buttons(hero, memory, play) } }
        }
        if (inRows.value) RowsHeader(categoryPreview, franchisePreview, preview) { cardOf(memory.key) != null }
      }
    }
    Pivot(rowTitleHeight) {
      LazyColumn(
        state = list,
        modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds().testTag("rows"),
        contentPadding = PaddingValues(top = 14.dp, bottom = 260.dp),
        verticalArrangement = Arrangement.spacedBy(26.dp),
      ) {
        items(feed.rows, key = { it.id }, contentType = { it.style }) { row ->
          if (row.style == RowStyle.Tonight) TonightSection(row, tonight, memory) else RowSection(row, memory, rowStates)
        }
      }
    }
  }
  PageFocus(memory)
}

/** The hero takes 318 of the 540 dp, and 212 dp while the focus is in the rows. */
private const val FULL_HERO = 318f / 540f
private const val COMPACT_HERO = 212f / 540f

/** The header over the rows. It alone is composed again when the focus moves. */
@Composable
private fun RowsHeader(category: State<CategoryCard?>, franchise: State<FranchiseCard?>, card: State<TitleCard?>, onCard: () -> Boolean) {
  val source = LocalShell.current.source
  // Details are read only for a card that keeps the focus.
  var settled by remember { mutableStateOf<String?>(null) }
  val focused by rememberUpdatedState(onCard)
  LaunchedEffect(card) {
    snapshotFlow { card.value?.id?.takeIf { focused() } }.collectLatest {
      settled = null
      delay(DETAIL_DELAY)
      settled = it
    }
  }
  val insight by remember(settled) { settled?.let(source::insight) ?: flowOf(null) }.collectAsStateWithLifecycle(null)
  Column(Modifier.padding(start = Layout.contentStart).widthIn(max = HeroText)) {
    val group = category.value
    val part = franchise.value
    if (group != null) CategorySummary(group)
    else if (part != null) FranchiseSummary(part)
    else card.value?.let { CardSummary(it, insight?.takeIf { found -> found.id == it.id && settled == it.id }) }
  }
}

/** The header over a focused card: its name, its facts, and what it is about. */
@Composable
private fun CardSummary(card: TitleCard, insight: TitleInsight?) {
  PlaneTitle(card.title, large = MyraType.headline)
  Spacer(Modifier.height(6.dp))
  val episode = card.resume?.episodeLabel
  if (episode != null) {
    Text(listOfNotNull(episode, card.resume.episodeTitle).joinToString(" · "), style = MyraType.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
  } else {
    val match = card.match ?: insight?.match
    MetadataLine(
      listOfNotNull(
        (card.year ?: insight?.year)?.toString(), card.lengthLabel ?: insight?.runtime, card.genre, match?.let { "$it% match" },
      ),
      Modifier.testTag("facts"), score = insight?.tmdbRating ?: card.score,
    )
  }
  // Before the details arrive, and for titles without them, the card's own words stand in.
  val about = insight?.overview?.ifEmpty { null } ?: card.synopsis
  if (about.isNotEmpty()) {
    Text(
      about, Modifier.padding(top = 8.dp), style = MyraType.body, color = Quiet.text2,
      maxLines = if (card.title.length > 26) 2 else 3, overflow = TextOverflow.Ellipsis,
    )
  }
}

/** The header over a focused category tile: its name, its size and what it holds. */
@Composable
private fun CategorySummary(card: CategoryCard) {
  Column(Modifier.testTag("category:header")) {
    PlaneTitle(card.name, large = MyraType.headline)
    Text(titles(card.count), Modifier.padding(top = 6.dp), style = MyraType.label, maxLines = 1)
    Text(card.about, Modifier.padding(top = 8.dp), style = MyraType.body, color = Quiet.text2, maxLines = 3, overflow = TextOverflow.Ellipsis)
  }
}

/** The header over a focused franchise card: what it is, how far along, and what plays next. */
@Composable
private fun FranchiseSummary(card: FranchiseCard) {
  Column(Modifier.testTag("franchise:header")) {
    PlaneTitle(card.name, large = MyraType.headline)
    Text("${card.kind.tag} · ${card.onServer} on your servers", Modifier.padding(top = 6.dp), style = MyraType.label, maxLines = 1)
    Text(
      when {
        card.onServer > 0 && card.watched >= card.onServer -> "Complete"
        card.watched == 0 -> "Not started · ${films(card.onServer)}"
        else -> "${card.watched} of ${card.onServer} watched"
      },
      Modifier.padding(top = 8.dp), style = MyraType.body, color = Quiet.text2, maxLines = 1,
    )
    card.nextLabel?.let {
      Text("Next: $it", style = MyraType.body, color = Quiet.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}

/** Play, the title's page, and everything else a title offers. */
@Composable
private fun HomeButtons(card: TitleCard, memory: FocusMemory, play: FocusRequester) {
  val shell = LocalShell.current
  val menu = { shell.showCardMenu(card) }
  PillButton(
    if (card.resume != null) "Resume" else "Play",
    onClick = { shell.playCard(card) },
    icon = MyraIcons.play, prominent = true, onLongClick = menu,
    modifier = Modifier.leftOpensRail().focusRequester(play).remembersFocus(memory, HERO_KEY).testTag("hero:play"),
  )
  PillButton(
    "Details", { shell.open(card) }, Modifier.remembersFocus(memory, "hero:details").testTag("hero:details"), onLongClick = menu,
  )
  PillButton("More", menu, Modifier.remembersFocus(memory, "hero:more").testTag("hero:more"), onLongClick = menu)
}

/** Posters that scrolled past the start end here, so that they never lie under the rail's icons. */
private fun Modifier.endsAtRail() = drawWithContent {
  clipRect(left = Layout.railEdge.toPx(), top = -size.height, bottom = 2 * size.height) { this@drawWithContent.drawContent() }
}

/** Posters that fit beside each other on the screen. */
private const val CARDS_IN_VIEW = 7

/** One horizontal row. It returns to its own last focused item when entered from above or below. */
@Composable
private fun RowSection(row: HomeRow, page: FocusMemory, states: MutableMap<String, LazyListState>) {
  // The row below is composed while nothing moves, with every card that will show, not in the frame that scrolls to it.
  val ahead = remember { LazyListPrefetchStrategy(CARDS_IN_VIEW) }
  val state = rememberLazyListState(prefetchStrategy = ahead)
  DisposableEffect(row.id, state) {
    states[row.id] = state
    onDispose { states.remove(row.id, state) }
  }
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val keys = remember(row) { row.keys() }
  val inRow = rememberFocusMemory(keys.firstOrNull().orEmpty())
  LaunchedEffect(keys) { if (inRow.key !in keys) inRow.key = keys.firstOrNull().orEmpty() }
  Column {
    if (row.style == RowStyle.Franchises) {
      Row(Modifier.fillMaxWidth().padding(start = Layout.contentStart, end = Layout.safeX), verticalAlignment = Alignment.CenterVertically) {
        Text(row.title, Modifier.weight(1f), style = MyraType.title, maxLines = 1)
        Text("See all", style = MyraType.caption, color = MyraColors.text3)
        Icon(MyraIcons.next, null, Modifier.padding(start = 3.dp).size(11.dp), tint = MyraColors.text3)
      }
    } else Text(row.title, Modifier.padding(start = Layout.contentStart), style = MyraType.title, maxLines = 1)
    Pivot(Layout.contentStart) {
      LazyRow(
        state = state,
        modifier = Modifier
          .fillMaxWidth()
          .endsAtRail()
          .focusProperties {
            enter = {
              if ((it == FocusDirection.Up || it == FocusDirection.Down) && inRow.key in keys) inRow.entry
              else FocusRequester.Default
            }
            exit = {
              when (it) {
                FocusDirection.Left -> shell.rail
                FocusDirection.Right -> FocusRequester.Cancel
                else -> FocusRequester.Default
              }
            }
          }
          .focusGroup(),
        // Posters grow 6% upward, so they need the room above; tiles only draw the ring.
        contentPadding = PaddingValues(start = Layout.contentStart, end = Layout.safeX, top = when (row.style) { RowStyle.Landscape, RowStyle.Browse -> 11.dp; RowStyle.Franchises -> 18.dp; else -> 22.dp }, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(when (row.style) {
          RowStyle.Landscape, RowStyle.Browse -> 12.dp
          else -> 16.dp
        }),
      ) {
        if (row.style == RowStyle.Browse) {
          itemsIndexed(row.categories, key = { _, card -> card.id }) { index, card ->
            val key = cardKey(row.id, card.id)
            CategoryTile(
              card, { shell.showBrowse(card.page ?: categoryPage(card.id, card.name)) },
              Modifier.leftOpensRail(index == 0).remembersFocus(page, key).remembersFocus(inRow, key).testTag(cardTag(row.id, card.id)),
            )
          }
        } else if (row.style == RowStyle.Franchises) {
          itemsIndexed(row.franchises, key = { _, card -> card.id }) { index, card ->
            val key = cardKey(row.id, card.id)
            val tag = cardTag(row.id, card.id)
            FranchiseTile(
              card,
              onClick = { shell.openFranchise(card.id, null) },
              modifier = Modifier.leftOpensRail(index == 0).remembersFocus(page, key).remembersFocus(inRow, key).testTag(tag),
              onLongClick = { shell.showFranchiseMenu(card) },
              onPlayKey = { scope.launch { shell.playFranchise(card) } },
            )
          }
          item(key = SEE_ALL) {
            val key = cardKey(row.id, SEE_ALL)
            val tag = cardTag(row.id, SEE_ALL)
            SeeAllTile(
              "See all Franchises", { shell.showFranchises() },
              Modifier.remembersFocus(page, key).remembersFocus(inRow, key).testTag(tag),
            )
          }
        } else {
          itemsIndexed(row.items, key = { _, card -> card.id }) { index, card ->
            val key = cardKey(row.id, card.id)
            val tag = cardTag(row.id, card.id)
            val modifier = Modifier.leftOpensRail(index == 0).remembersFocus(page, key).remembersFocus(inRow, key).testTag(tag)
            if (row.style == RowStyle.Landscape) {
              LandscapeTile(
                card,
                onClick = { shell.playCard(card) },
                modifier = modifier,
                onLongClick = { shell.showCardMenu(card) },
                onPlayKey = { shell.playCard(card) },
              )
            } else {
              PosterCard(
                card,
                onClick = { shell.open(card, row.title) },
                modifier = modifier,
                onLongClick = { shell.showCardMenu(card) },
                onPlayKey = { shell.playCard(card) },
              )
            }
          }
          row.seeAll?.let { request ->
            item(key = SEE_ALL) {
              val key = cardKey(row.id, SEE_ALL)
              val tag = cardTag(row.id, SEE_ALL)
              SeeAllTile(
                "See All", { shell.showBrowse(request) },
                Modifier.remembersFocus(page, key).remembersFocus(inRow, key).testTag(tag),
              )
            }
          }
        }
      }
    }
  }
}
