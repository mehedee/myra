@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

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
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import androidx.compose.foundation.layout.size
import com.mehedee.myra.tv.ui.components.HeroBackdrop
import com.mehedee.myra.tv.ui.components.FranchiseTile
import com.mehedee.myra.tv.ui.components.SeeAllTile
import com.mehedee.myra.tv.ui.components.tag
import com.mehedee.myra.tv.ui.components.films
import com.mehedee.myra.tv.ui.franchise.playFranchise
import com.mehedee.myra.tv.ui.model.FranchiseCard
import com.mehedee.myra.tv.ui.model.HomeChoices
import com.mehedee.myra.tv.ui.model.HomeCustomiser
import com.mehedee.myra.tv.ui.components.Chip
import com.mehedee.myra.tv.ui.components.EmptyState
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.LandscapeTile
import com.mehedee.myra.tv.ui.components.MetadataLine
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.PosterCard
import com.mehedee.myra.tv.ui.components.ProgressBar
import com.mehedee.myra.tv.ui.components.TvClock
import com.mehedee.myra.tv.ui.theme.Motion
import com.mehedee.myra.tv.ui.model.HeroItem
import com.mehedee.myra.tv.ui.model.HomeFeed
import com.mehedee.myra.tv.ui.model.HomeRow
import com.mehedee.myra.tv.ui.model.RowStyle
import com.mehedee.myra.tv.library.categoryPage
import com.mehedee.myra.tv.ui.components.CategoryTile
import com.mehedee.myra.tv.ui.components.FiltersTile
import com.mehedee.myra.tv.ui.components.titles
import com.mehedee.myra.tv.ui.model.CategoryCard
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.shell.FocusMemory
import com.mehedee.myra.tv.ui.shell.leftOpensRail
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.Load
import com.mehedee.myra.tv.ui.shell.PageFocus
import com.mehedee.myra.tv.ui.shell.Pivot
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.rememberLoad
import com.mehedee.myra.tv.ui.shell.remembersFocus
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.LocalReducedMotion
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraType
import com.mehedee.myra.tv.ui.theme.Spacing
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import com.mehedee.myra.tv.ui.model.TitleInsight
import com.mehedee.myra.tv.ui.components.ThumbButtons
import com.mehedee.myra.tv.ui.components.InsightBlock
import kotlin.math.roundToInt

private const val HERO_KEY = "hero:play"
private val rowTitleHeight = 39.dp

/** Row ids hold colons ("recommended:shortOnTime"), so a focus key uses a separator that no id has. */
private const val KEY_SEPARATOR = '\u001F'

internal fun cardKey(row: String, id: String) = "$row$KEY_SEPARATOR$id"

/** The row of a focus key; "hero" for the hero's buttons. */
internal fun rowOfKey(key: String) =
  if (KEY_SEPARATOR in key) key.substringBefore(KEY_SEPARATOR) else key.substringBefore(':')

private fun cardTag(row: String, id: String) = "$row:$id"

/** How long a card holds focus before its details are read and shown. */
private const val DETAIL_DELAY = 600L

private fun HomeRow.keys(): List<String> = when (style) {
  RowStyle.Moods -> moods.map { cardKey(id, it.id) }
  RowStyle.Franchises -> franchises.map { cardKey(id, it.id) } + cardKey(id, SEE_ALL)
  RowStyle.Browse -> categories.map { cardKey(id, it.id) } + listOfNotNull(seeAll?.let { cardKey(id, SEE_ALL) })
  else -> items.map { cardKey(id, it.id) } + listOfNotNull(seeAll?.let { cardKey(id, SEE_ALL) })
}

private fun HomeFeed.firstRowKey(): String = rows.firstOrNull()?.keys()?.firstOrNull() ?: HERO_KEY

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
      val feed = remember(load.value, franchises, layout) {
        val cards = (franchises as? Load.Ready)?.value.orEmpty()
        if (!ready) load.value else load.value.withFranchises(cards, ((layout as? Load.Ready<*>)?.value as? HomeChoices))
      }
      HomeContent(feed)
    }
  }
}

@Composable
private fun HomeContent(feed: HomeFeed) {
  val shell = LocalShell.current
  val memory = rememberFocusMemory(if (feed.hero != null) HERO_KEY else feed.firstRowKey())
  val list = rememberLazyListState()
  val scope = rememberCoroutineScope()
  val cards = remember(feed) {
    buildMap {
      feed.rows.forEach { row -> row.items.forEach { put(cardKey(row.id, it.id), it) } }
    }
  }
  val currentFeed by rememberUpdatedState(feed)
  val currentCards by rememberUpdatedState(cards)

  // In the rows the hero shrinks and the backdrop and header follow the focused card.
  val inRows = remember(memory) { derivedStateOf { !memory.key.startsWith("hero") } }
  val preview = remember(memory) {
    var last: TitleCard? = null
    derivedStateOf {
      (currentCards[memory.key] ?: last?.let { previous -> currentCards.values.firstOrNull { it.id == previous.id } }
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
  LaunchedEffect(feed) {
    val key = memory.key
    val rowId = rowOfKey(key)
    val now = feed.rows.firstOrNull { it.id == rowId }?.keys().orEmpty()
    val hero = feed.hero
    val moved = when {
      rowId == "hero" && hero == null -> feed.firstRowKey()
      // A resume card has no "Not tonight".
      key == "hero:dismiss" && hero?.card?.resume != null -> HERO_KEY
      rowId == "hero" || key in now -> null
      else -> {
        val index = order[rowId]?.indexOf(key) ?: 0
        now.getOrNull(index.coerceIn(0, maxOf(0, now.lastIndex)))
          ?: if (hero != null) HERO_KEY else feed.firstRowKey()
      }
    }
    feed.rows.forEach { order[it.id] = it.keys() }
    if (moved != null) {
      memory.key = moved
      if (rowId == "hero" && hero == null) list.scrollToItem(0)
      if (shell.menu == null && !shell.railFocused) memory.restore()
    }
  }

  DisposableEffect(memory) {
    val back: () -> Boolean = {
      // Up to the hero, or without one to the first row; from there Back leaves the page.
      val first = currentFeed.rows.firstOrNull()
      val hero = currentFeed.hero != null
      val wasInRows = if (hero) inRows.value else first != null && rowOfKey(memory.key) != first.id
      if (wasInRows) {
        memory.key = if (hero) HERO_KEY
        else lastInRow[first!!.id]?.takeIf { it in first.keys() } ?: currentFeed.firstRowKey()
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
    if (inRows.value) 242.5f / 540f else 334.5f / 540f,
    if (LocalReducedMotion.current) snap() else tween(Motion.page),
    label = "hero",
  )

  val heroId = feed.hero?.card?.id
  val heroInsight by remember(heroId) { heroId?.let(shell.source::insight) ?: flowOf(null) }.collectAsStateWithLifecycle(null)
  // Details are read only for a card that keeps the focus.
  var settled by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(memory) {
    snapshotFlow { preview.value?.id?.takeIf { inRows.value && memory.key in currentCards } }.collectLatest {
      settled = null
      delay(DETAIL_DELAY)
      settled = it
    }
  }
  val settledInsight by remember(settled) { settled?.let(shell.source::insight) ?: flowOf(null) }.collectAsStateWithLifecycle(null)
  Box(Modifier.fillMaxSize()) {
    HomeBackdrop(feed.hero, inRows, preview, franchisePreview, categoryPreview)
    Column(Modifier.fillMaxSize()) {
      Header(
        feed.hero, memory, inRows, preview, franchisePreview, categoryPreview, heroFraction, heroInsight,
        { card -> settledInsight?.takeIf { it.id == card.id && settled == card.id } },
      )
      Pivot(rowTitleHeight) {
        LazyColumn(
          state = list,
          modifier = Modifier.weight(1f).fillMaxWidth().padding(bottom = 24.dp).clipToBounds().testTag("rows"),
          contentPadding = PaddingValues(bottom = 260.dp),
          verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
          items(feed.rows, key = { it.id }, contentType = { it.style }) { row -> RowSection(row, memory) }
        }
      }
    }
  }
  PageFocus(memory)
}

@Composable
private fun HomeBackdrop(
  hero: HeroItem?,
  inRows: androidx.compose.runtime.State<Boolean>,
  preview: androidx.compose.runtime.State<TitleCard?>,
  franchise: androidx.compose.runtime.State<FranchiseCard?>,
  category: androidx.compose.runtime.State<CategoryCard?>,
) {
  HeroBackdrop(
    (if (inRows.value) category.value?.backdrop ?: franchise.value?.art ?: preview.value?.backdrop else hero?.card?.backdrop),
    compact = inRows.value,
  )
}

@Composable
private fun Header(
  hero: HeroItem?,
  memory: FocusMemory,
  inRows: androidx.compose.runtime.State<Boolean>,
  preview: androidx.compose.runtime.State<TitleCard?>,
  franchise: androidx.compose.runtime.State<FranchiseCard?>,
  category: androidx.compose.runtime.State<CategoryCard?>,
  fraction: androidx.compose.runtime.State<Float>,
  insight: TitleInsight?,
  focusedInsight: (TitleCard) -> TitleInsight?,
) {
  Box(
    Modifier
      .fillMaxWidth()
      // The height is read in layout, so the animation does not recompose the header.
      .layout { measurable, constraints ->
        val height = (constraints.maxHeight * fraction.value).roundToInt()
        val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
        layout(placeable.width, height) { placeable.place(0, 0) }
      }
      .padding(start = Layout.contentStart, end = Layout.safeX, bottom = 19.5.dp),
    contentAlignment = Alignment.BottomStart,
  ) {
    if (hero != null) {
      // The hero stays composed while hidden, so Up from the first row can reach its buttons.
      Column(
        Modifier
          .wrapContentHeight(Alignment.Bottom, unbounded = true)
          .graphicsLayer { alpha = if (inRows.value) 0f else 1f },
      ) {
        Summary(hero.card, compact = false, insight?.takeIf { it.id == hero.card.id })
        hero.card.resume?.let { resume ->
          Spacer(Modifier.height(8.dp))
          Row(verticalAlignment = Alignment.CenterVertically) {
            ProgressBar(resume.progress, Modifier.width(128.dp))
            TvClock(Modifier.padding(start = 11.dp), resume.remainingMinutes)
          }
        }
        Spacer(Modifier.height(10.dp))
        HeroButtons(hero.card, memory, insight?.takeIf { it.id == hero.card.id })
      }
    }
    if (inRows.value) {
      val focused = franchise.value
      val group = category.value
      if (group != null) Column(Modifier.padding(bottom = 13.dp).testTag("category:header")) { CategorySummary(group) }
      else if (focused != null) Column(Modifier.padding(bottom = 13.dp).testTag("franchise:header")) { FranchiseSummary(focused) }
      else preview.value?.let { Column(Modifier.padding(bottom = 13.dp)) { Summary(it, compact = true, focusedInsight(it)) } }
    }
  }
}

@Composable
private fun Summary(card: TitleCard, compact: Boolean, insight: TitleInsight?) {
  // "NOW" leads the line under the title: a line of its own would reach up to the logo.
  val now = "NOW".takeUnless { compact }
  val long = card.title.length > 26
  Text(
    card.title, Modifier.widthIn(max = 580.dp), style = if (compact || long || insight != null) MyraType.compact else MyraType.display,
    maxLines = 2, overflow = TextOverflow.Ellipsis,
  )
  Spacer(Modifier.height(if (compact) 7.dp else 3.dp))
  val episode = card.resume?.episodeLabel
  // Before the details arrive, and for titles without them, the card's own facts stand in.
  if (insight != null && (episode == null || !compact) && (insight.overview.isNotEmpty() || insight.match != null)) {
    if (episode != null) {
      Labelled(now) {
        Text(listOfNotNull(episode, card.resume.episodeTitle).joinToString("  \u00b7  "), style = MyraType.label, color = MyraColors.metadata, maxLines = 1)
      }
      Spacer(Modifier.height(4.dp))
    }
    InsightBlock(
      insight, card.synopsis, if (compact) 420.dp else 450.dp, card.match, card.reason, if (compact && long) 2 else 3,
      label = now.takeIf { episode == null },
    )
    return
  }
  Labelled(now) {
    MetadataLine(
      if (episode != null) listOfNotNull(episode, card.resume.episodeTitle, card.rating)
      else listOfNotNull(card.year?.toString(), card.lengthLabel, card.genre, card.rating),
      quality = card.quality, score = card.score,
    )
  }
  Spacer(Modifier.height(16.dp))
  Text(
    card.synopsis, Modifier.widthIn(max = if (compact) 303.dp else 332.dp),
    style = MyraType.body, color = MyraColors.body, maxLines = if (long) 1 else 2,
    overflow = TextOverflow.Ellipsis,
  )
}

@Composable
private fun Labelled(label: String?, content: @Composable () -> Unit) {
  if (label == null) content()
  else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
    Text(label, style = MyraType.section, color = MyraColors.section)
    content()
  }
}

/** The header over a focused category tile: its name, its size and how titles join it. */
@Composable
private fun CategorySummary(card: CategoryCard) {
  Text(titles(card.count).uppercase(), style = MyraType.section, color = MyraColors.currentIcon, maxLines = 1)
  Spacer(Modifier.height(4.dp))
  Text(card.name, Modifier.widthIn(max = 580.dp), style = MyraType.headline, maxLines = 1, overflow = TextOverflow.Ellipsis)
  Spacer(Modifier.height(7.dp))
  Text(card.rule, Modifier.widthIn(max = 480.dp), style = MyraType.label, color = MyraColors.body, maxLines = 3, overflow = TextOverflow.Ellipsis)
}

/** The header over a focused franchise card: what it is, how far along, and what plays next. */
@Composable
private fun FranchiseSummary(card: FranchiseCard) {
  Text(
    "${card.kind.tag} · ${card.onServer} ON YOUR SERVERS", style = MyraType.section, color = MyraColors.currentIcon,
    maxLines = 1,
  )
  Spacer(Modifier.height(4.dp))
  Text(card.name, Modifier.widthIn(max = 580.dp), style = MyraType.headline, maxLines = 2, overflow = TextOverflow.Ellipsis)
  Spacer(Modifier.height(7.dp))
  MetadataLine(
    listOfNotNull(
      when {
        card.onServer > 0 && card.watched >= card.onServer -> "Complete"
        card.watched == 0 -> "Not started · ${films(card.onServer)}"
        else -> "${card.watched} of ${card.onServer} watched"
      },
      card.nextLabel?.let { "Next: $it" },
      card.languageLabel,
    ),
  )
}

@Composable
private fun HeroButtons(card: TitleCard, memory: FocusMemory, insight: TitleInsight?) {
  val shell = LocalShell.current
  val play = remember { FocusRequester() }
  Row(
    Modifier
      .focusProperties {
        enter = { if (it == FocusDirection.Up) play else FocusRequester.Default }
        exit = { if (it == FocusDirection.Left) shell.rail else FocusRequester.Default }
      }
      .focusGroup(),
    horizontalArrangement = Arrangement.spacedBy(Spacing.gutter),
  ) {
    PillButton(
      if (card.resume != null) "Resume" else "Play",
      onClick = { shell.playCard(card) },
      icon = MyraIcons.play,
      modifier = Modifier.leftOpensRail().focusRequester(play).remembersFocus(memory, HERO_KEY).testTag("hero:play"),
    )
    val scope = rememberCoroutineScope()
    if (insight?.hasTrailer == true) {
      PillButton("Trailer", { shell.play.onTrailer(card.id) }, Modifier.remembersFocus(memory, "hero:trailer").testTag("hero:trailer"), MyraIcons.trailer)
    }
    ThumbButtons(insight?.thumb, { scope.launch { shell.source.setThumb(card.id, it) } }) {
      Modifier.remembersFocus(memory, "hero:thumb:${it.value}")
    }
    // Only a suggestion can be turned down; what is half watched stays.
    if (card.resume == null) {
      PillButton(
        "Not Tonight",
        onClick = {
          scope.launch {
            // The button may go with the hero, so focus returns to Play first.
            runCatching { play.requestFocus() }
            shell.source.deferPick(card.id)
          }
        },
        modifier = Modifier.remembersFocus(memory, "hero:dismiss").testTag("hero:dismiss"),
      )
    }
    PillButton("More Info", { shell.open(card) }, Modifier.remembersFocus(memory, "hero:details").testTag("hero:details"), MyraIcons.info)
    PillButton(
      if (card.watchlisted) "In Watchlist" else "Watchlist",
      onClick = { scope.launch { shell.source.toggleWatchlist(card.id) } },
      modifier = Modifier.remembersFocus(memory, "hero:watchlist"),
      icon = if (card.watchlisted) MyraIcons.bookmarkFilled else MyraIcons.plus,
    )
  }
}

/** One horizontal row. It returns to its own last focused item when entered from above or below. */
@Composable
private fun RowSection(row: HomeRow, page: FocusMemory) {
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
        modifier = Modifier
          .padding(end = Layout.safeX - Layout.ringSpace)
          .fillMaxWidth()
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
        contentPadding = PaddingValues(start = Layout.contentStart, end = Layout.ringSpace * 2, top = when (row.style) { RowStyle.Landscape, RowStyle.Browse -> 6.5.dp; RowStyle.Franchises -> 14.dp; else -> 16.dp }, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(when (row.style) {
          RowStyle.Landscape, RowStyle.Browse -> 12.dp
          RowStyle.Poster, RowStyle.Franchises -> 16.dp
          RowStyle.Moods -> 7.dp
        }),
      ) {
        if (row.style == RowStyle.Moods) {
          itemsIndexed(row.moods, key = { _, mood -> mood.id }) { index, mood ->
            val key = cardKey(row.id, mood.id)
            val tag = cardTag(row.id, mood.id)
            Chip(
              mood.label,
              mood.selected,
              onClick = { shell.showPick(mood.id) },
              modifier = Modifier.leftOpensRail(index == 0).remembersFocus(page, key).remembersFocus(inRow, key)
                .testTag(tag),
            )
          }
        } else if (row.style == RowStyle.Browse) {
          itemsIndexed(row.categories, key = { _, card -> card.id }) { index, card ->
            val key = cardKey(row.id, card.id)
            CategoryTile(
              card, { shell.showBrowse(categoryPage(card.id, card.name)) },
              Modifier.leftOpensRail(index == 0).remembersFocus(page, key).remembersFocus(inRow, key).testTag(cardTag(row.id, card.id)),
            )
          }
          row.seeAll?.let { request ->
            item(key = SEE_ALL) {
              val key = cardKey(row.id, SEE_ALL)
              FiltersTile(
                row.total, { shell.showBrowse(request) },
                Modifier.remembersFocus(page, key).remembersFocus(inRow, key).testTag(cardTag(row.id, SEE_ALL)),
              )
            }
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
