@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.series

import androidx.compose.ui.text.font.FontWeight
import com.mehedee.myra.tv.ui.title.Rating
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mehedee.myra.tv.ui.components.Backdrop
import com.mehedee.myra.tv.ui.title.FranchiseLinkRow
import com.mehedee.myra.tv.ui.components.CardArt
import com.mehedee.myra.tv.ui.components.Chip
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.components.MetadataLine
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.PageSkeleton
import com.mehedee.myra.tv.ui.components.ReturnLabel
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.input.key.*
import com.mehedee.myra.tv.ui.components.ProgressBar
import com.mehedee.myra.tv.ui.components.SkeletonBlock
import com.mehedee.myra.tv.ui.model.EpisodeItem
import com.mehedee.myra.tv.ui.model.LibraryPages
import com.mehedee.myra.tv.ui.model.MatchFixer
import com.mehedee.myra.tv.ui.pages.addToCollection
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.model.SeasonInfo
import com.mehedee.myra.tv.ui.model.TitleChoices
import com.mehedee.myra.tv.ui.model.TitleDetail
import com.mehedee.myra.tv.ui.title.qualityItem
import com.mehedee.myra.tv.ui.shell.FocusMemory
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.Load
import com.mehedee.myra.tv.ui.shell.MenuItem
import com.mehedee.myra.tv.ui.shell.MenuSpec
import com.mehedee.myra.tv.ui.shell.PageFocus
import com.mehedee.myra.tv.ui.shell.Pivot
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.rememberLoad
import com.mehedee.myra.tv.ui.shell.remembersFocus
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import com.mehedee.myra.tv.ui.theme.Spacing
import kotlinx.coroutines.launch
import com.mehedee.myra.tv.core.recommend.Thumb
import com.mehedee.myra.tv.ui.components.LandscapeTile
import com.mehedee.myra.tv.ui.components.ThumbButtons
import com.mehedee.myra.tv.ui.shell.PageIcons

private val stillSize = DpSize(112.dp, 63.dp)
private val episodeHeight = 78.dp

@Composable
fun SeriesScreen(titleId: String, showSimilar: Boolean = false) {
  val shell = LocalShell.current
  val (detail, retryDetail) = rememberLoad("title:$titleId") { shell.source.title(titleId) }
  val (seasons, retrySeasons) = rememberLoad("seasons:$titleId") { shell.source.seasons(titleId) }
  when {
    detail is Load.Ready && seasons is Load.Ready && detail.value != null && seasons.value.isNotEmpty() ->
      Content(detail.value, seasons.value, showSimilar)
    detail == Load.Loading || seasons == Load.Loading -> PageSkeleton(Layout.safeX)
    else -> {
      val memory = rememberFocusMemory("retry")
      ErrorState(
        (detail as? Load.Failed)?.message ?: (seasons as? Load.Failed)?.message ?: "This series is no longer in the library.",
        onRetry = {
          retryDetail()
          retrySeasons()
        },
        buttonModifier = Modifier.remembersFocus(memory, "retry"),
      )
      PageFocus(memory)
    }
  }
}

@Composable
private fun Content(detail: TitleDetail, seasons: List<SeasonInfo>, showSimilar: Boolean) {
  val shell = LocalShell.current
  val card = detail.card
  val next = detail.nextEpisode
  // Both are fixed on the first visit: marking an episode watched must not move the page.
  val start = rememberSaveable { next?.season ?: seasons.first().number }
  var season by rememberSaveable { mutableIntStateOf(start) }
  val similarFirst = showSimilar && detail.moreLikeThis.isNotEmpty()
  val memory = rememberFocusMemory(
    if (similarFirst) "more:${detail.moreLikeThis.first().id}" else next?.let { "ep:${it.id}" } ?: "season:$season",
  )
  val scope = rememberCoroutineScope()
  val insight by remember(card.id) { shell.source.insight(card.id) }.collectAsStateWithLifecycle(null)
  val tab = remember { FocusRequester() }
  val vote = remember { FocusRequester() }
  val more = remember { FocusRequester() }
  val choices = shell.source as? TitleChoices
  val pages = shell.source as? LibraryPages
  // What Home called new is seen now.
  LaunchedEffect(card.id, detail.followed) { if (detail.followed) runCatching { choices?.episodesSeen(card.id) } }
  fun moreMenu() {
    lateinit var menu: MenuSpec
    menu = MenuSpec(card.title, "Series", listOfNotNull(
      choices?.let {
        MenuItem(if (detail.hasNote) "Private note" else "Add a note", MyraIcons.note) {
          shell.menu = null
          shell.note = detail
        }
      },
      qualityItem(shell, detail, scope) { menu },
      MenuItem("Fix match", MyraIcons.info) {
        shell.menu = null
        shell.fix = card
      }.takeIf { shell.source is MatchFixer },
      pages?.let { MenuItem("Add to collection", PageIcons.collection) { addToCollection(shell, it.collections, card.id, card.title, scope, menu) } },
    ))
    shell.showMenu(menu)
  }
  val hasMore = choices != null || pages != null || shell.source is MatchFixer
  val (episodes, retry) = rememberLoad("episodes:${card.id}:$season") { shell.source.episodes(card.id, season) }
  // The franchise this series is part of (a series joins one only through the curated list).
  val links by remember(card.id) { shell.source.titleFranchises(card.id) }.collectAsStateWithLifecycle(emptyList())
  val link = links.firstOrNull()

  val selected = seasons.firstOrNull { it.number == season } ?: seasons.first()
  LaunchedEffect(selected.number) {
    if (selected.number != season) season = selected.number
  }
  val tabs = rememberLazyListState(maxOf(0, seasons.indexOf(selected) - 5))
  Box(Modifier.fillMaxSize()) {
    Backdrop(detail.seriesBackdrop ?: card.backdrop, series = true)
    Column(Modifier.fillMaxSize().padding(top = 34.dp, bottom = Layout.safeY)) {
      ReturnLabel("Series", Modifier.padding(start = 52.dp))
      // Two columns that cannot overlap, then the season line with the viewer's controls across.
      Row(Modifier.padding(start = 56.dp, end = 56.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(Modifier.weight(1f)) {
          Text(card.title, style = MyraType.compact, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Spacer(Modifier.height(9.dp))
          MetadataLine(
            listOfNotNull(
              card.yearRange ?: card.year?.toString(), "${seasons.size} ${if (seasons.size == 1) "season" else "seasons"}",
              detail.genres.take(3).joinToString(", ").ifEmpty { card.genre }, insight?.certification ?: card.rating,
            ),
            quality = card.quality, score = card.score,
          )
          insight?.match?.let { match ->
            Row(Modifier.padding(top = 4.dp).testTag("series:match"), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
              Text("$match% match", style = MyraType.label, color = MyraColors.success, fontWeight = FontWeight.Bold, maxLines = 1)
              insight?.reason?.let { Text(it, style = MyraType.label, color = MyraColors.text3, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
          }
          // For a series the runtime is that of one episode.
          listOfNotNull(
            insight?.runtime?.let { "$it episodes" },
            insight?.directors?.takeIf { it.isNotEmpty() }?.let { "Created by ${it.joinToString(", ")}" },
          ).takeIf { it.isNotEmpty() }?.let {
            Text(
              it.joinToString("  \u00b7  "), Modifier.padding(top = 4.dp).testTag("series:credits"), style = MyraType.label,
              color = MyraColors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
          }
          if (link != null) {
            Spacer(Modifier.height(8.dp))
            FranchiseLinkRow(link, links.drop(1), onOpen = { shell.openFranchise(link.franchiseId, card.id) }, tab, memory)
          }
        }
        Column(Modifier.width(320.dp).testTag("series:about")) {
          insight?.tagline?.let { Text(it, style = MyraType.label, color = MyraColors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis) }
          Text(
            detail.description ?: card.synopsis, Modifier.padding(top = 4.dp),
            style = MyraType.detail, color = MyraColors.body, maxLines = 3, overflow = TextOverflow.Ellipsis,
          )
          val cast = insight?.cast?.takeIf { it.isNotEmpty() } ?: detail.cast
          if (cast.isNotEmpty()) {
            Text("With ${cast.joinToString(", ")}", Modifier.padding(top = 4.dp), style = MyraType.caption, color = MyraColors.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
        }
      }
      Row(Modifier.padding(start = 56.dp, end = 56.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Season $season", style = MyraType.title)
        Text(
          "${selected.watchedCount} of ${selected.episodeCount} watched",
          Modifier.padding(start = 14.dp), style = MyraType.label, color = MyraColors.text2,
        )
        Spacer(Modifier.weight(1f))
        Rating(detail, memory, Modifier.focusProperties { down = tab }, compact = true)
        Spacer(Modifier.width(12.dp))
        ThumbButtons(insight?.thumb, { thumb -> scope.launch { shell.source.setThumb(card.id, thumb) } }) {
          Modifier.focusProperties { down = tab }.remembersFocus(memory, "thumb:${it.value}")
            .then(if (it == Thumb.UP) Modifier.focusRequester(vote) else Modifier)
        }
        Spacer(Modifier.width(7.dp))
        FocusSurface(
          onClick = { scope.launch { shell.source.toggleWatchlist(card.id) } },
          description = if (card.watchlisted) "Remove from Watchlist" else "Add to Watchlist",
          shape = MyraShapes.pill, containerColor = if (card.watchlisted) MyraColors.accent else MyraColors.surfaceRaised,
          focusedContainerColor = MyraColors.focusFill, contentColor = MyraColors.action,
          focusedContentColor = if (card.watchlisted) MyraColors.accent else MyraColors.ink,
          modifier = Modifier.size(38.dp).focusProperties { down = tab }.remembersFocus(memory, "btn:watchlist").testTag("btn:watchlist"),
        ) { Icon(if (card.watchlisted) MyraIcons.bookmarkFilled else MyraIcons.bookmark, null, Modifier.align(Alignment.Center).size(16.dp)) }
        if (choices != null) {
          Spacer(Modifier.width(10.dp))
          PillButton(
            if (detail.followed) "Following" else "Follow",
            { scope.launch { choices.setFollowed(card.id, !detail.followed) } },
            Modifier.focusProperties { down = tab }.remembersFocus(memory, "btn:follow").testTag("btn:follow"),
            if (detail.followed) MyraIcons.check else MyraIcons.bell,
          )
        }
        if (insight?.hasTrailer == true) {
          Spacer(Modifier.width(10.dp))
          PillButton(
            "Trailer", { shell.play.onTrailer(card.id) },
            Modifier.focusProperties { down = tab }.remembersFocus(memory, "btn:trailer").testTag("btn:trailer"), MyraIcons.trailer,
          )
        }
        if (hasMore) {
          Spacer(Modifier.width(10.dp))
          PillButton(
            "More", ::moreMenu,
            Modifier.focusRequester(more).focusProperties { down = tab }.remembersFocus(memory, "btn:more").testTag("btn:more"),
          )
        }
      }
      Spacer(Modifier.height(8.dp))
      LazyRow(
        Modifier
          .fillMaxWidth()
          .focusProperties {
            enter = { if (it == FocusDirection.Up || it == FocusDirection.Down) tab else FocusRequester.Default }
            exit = { if (it == FocusDirection.Left || it == FocusDirection.Right) FocusRequester.Cancel else FocusRequester.Default }
          }
          .focusGroup(),
        state = tabs,
        contentPadding = PaddingValues(horizontal = 56.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        items(seasons, key = { it.number }) { info ->
          Chip(
            "S${info.number}",
            selected = info.number == season,
            onClick = { season = info.number },
            modifier = Modifier
              .width(78.dp)
              .testTag("season:${info.number}")
              .then(if (info.number == season) Modifier.focusRequester(tab) else Modifier)
              .onFocusChanged { if (it.isFocused) season = info.number }
              .focusProperties { up = if (hasMore) more else vote }
              .remembersFocus(memory, "season:${info.number}"),
            leading = { SeasonRing(info) },
          )
        }
      }
      Spacer(Modifier.height(10.dp))
      when (episodes) {
        Load.Loading -> SkeletonBlock(Modifier.padding(horizontal = Layout.safeX).fillMaxWidth().height(episodeHeight))
        is Load.Failed -> {
          val failure = rememberFocusMemory("retry")
          ErrorState(episodes.message, retry, buttonModifier = Modifier.remembersFocus(failure, "retry"))
          PageFocus(failure)
        }
        // Keyed by season: each season has its own scroll position and remembered row.
        is Load.Ready -> key(season) {
          val available = episodes.value.count { !it.missing }
          Episodes(detail, episodes.value, memory, tab, similarFirst, Modifier.weight(1f))
          Row(
            Modifier.padding(start = 56.dp).height(27.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
          ) {
            Icon(MyraIcons.series, null, Modifier.size(14.dp), tint = MyraColors.text3)
            Text(
              "Season $season   ·   $available ${if (available == 1) "episode" else "episodes"} available",
              style = MyraType.caption, color = MyraColors.text3,
            )
          }
        }
      }
    }
  }
  if (episodes is Load.Ready) {
    LaunchedEffect(episodes) {
      if (memory.key.startsWith("ep:") && episodes.value.none { !it.missing && "ep:${it.id}" == memory.key }) {
        memory.key = "season:$season"
        memory.restore()
      }
    }
    PageFocus(memory)
  }
}

/** Small ring showing how much of a season has been watched. */
@Composable
private fun SeasonRing(info: SeasonInfo) {
  val fraction = if (info.episodeCount == 0) 0f else info.watchedCount.toFloat() / info.episodeCount
  Spacer(
    Modifier.size(15.dp).drawBehind {
      val stroke = Stroke(2.5.dp.toPx())
      val diameter = size.width - stroke.width
      drawCircle(Color(0xFF596473), diameter / 2, style = stroke)
      drawArc(
        MyraColors.seasonProgress, -90f, 360f * fraction, useCenter = false,
        topLeft = Offset(stroke.width / 2, stroke.width / 2), size = Size(diameter, diameter), style = stroke,
      )
    }
  )
}

@Composable
private fun Episodes(
  detail: TitleDetail,
  episodes: List<EpisodeItem>,
  memory: FocusMemory,
  tab: FocusRequester,
  similarFirst: Boolean,
  modifier: Modifier,
) {
  val target = remember(episodes) {
    episodes.firstOrNull { it.id == detail.nextEpisode?.id }
      ?: episodes.firstOrNull { !it.watched && !it.missing }
      ?: episodes.firstOrNull { !it.missing }
  }
  val inList = rememberFocusMemory("ep:${target?.id}")
  // Start one row above the next episode, so the previous one gives context.
  val otherFiles = detail.otherFiles
  val similar = detail.moreLikeThis
  val similarAt = episodes.size + if (otherFiles.isEmpty()) 0 else otherFiles.size + 1
  val list = rememberLazyListState(
    if (similarFirst) similarAt else maxOf(0, episodes.indexOfFirst { it.id == target?.id } - 1),
  )
  // Left and Right move within "More Like This"; elsewhere Left goes to the season tabs.
  var inSimilar by remember { mutableStateOf(false) }
  val shell = LocalShell.current

  val view = LocalView.current
  var previous by remember { mutableIntStateOf(-1) }
  Pivot(episodeHeight + 21.dp) {
    LazyColumn(
      modifier
        .fillMaxWidth()
        .clipToBounds()
        .onPreviewKeyEvent {
          if (it.key == Key.DirectionLeft && !inSimilar) {
            if (it.type == KeyEventType.KeyDown) tab.requestFocus()
            true
          } else false
        }
        .focusProperties {
          enter = { if (it == FocusDirection.Down) inList.entry else FocusRequester.Default }
          exit = {
            when (it) {
              FocusDirection.Up -> tab
              FocusDirection.Left, FocusDirection.Right -> FocusRequester.Cancel
              else -> FocusRequester.Default
            }
          }
        }
        .focusGroup(),
      state = list,
      contentPadding = PaddingValues(horizontal = 56.dp, vertical = 6.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      items(episodes, key = { it.id }, contentType = { it.missing }) { episode ->
        if (episode.missing) {
          MissingEpisode(episode)
        } else {
          val key = "ep:${episode.id}"
          val modifier = Modifier.remembersFocus(memory, key).remembersFocus(inList, key).testTag(key)
            .onFocusChanged { focus ->
              if (focus.isFocused) {
                if (previous >= 0) {
                  val range = minOf(previous, episode.number)..maxOf(previous, episode.number)
                  val gaps = episodes.filter { it.missing && it.number in range }
                  if (gaps.isNotEmpty()) {
                    @Suppress("DEPRECATION")
                    view.announceForAccessibility(gaps.joinToString { "Episode ${it.number} missing" })
                  }
                }
                previous = episode.number
              }
            }
          Episode(detail, episode, modifier)
        }
      }
      if (otherFiles.isNotEmpty()) {
        item(key = "other", contentType = "header") {
          Text("Other Files", Modifier.padding(top = Spacing.l, bottom = Spacing.xs), style = MyraType.title)
        }
        items(otherFiles, key = { it.id }, contentType = { "file" }) { file ->
          FocusSurface(
            onClick = { shell.play.onPlay(detail.card.id, file.id) },
            description = file.label,
            shape = MyraShapes.card,
            focusedContainerColor = MyraColors.surfaceRaised,
            modifier = Modifier.fillMaxWidth().height(48.dp).remembersFocus(memory, "file:${file.id}"),
          ) {
            Row(Modifier.align(Alignment.CenterStart).padding(horizontal = Spacing.m)) {
              Text(file.label, Modifier.weight(1f), style = MyraType.label, maxLines = 1)
              Text(file.detail, style = MyraType.caption, color = MyraColors.text2)
            }
          }
        }
      }
      if (similar.isNotEmpty()) {
        item(key = "similar", contentType = "similar") {
          Column(Modifier.onFocusChanged { inSimilar = it.hasFocus }.testTag("series:similar")) {
            Text("More like this", Modifier.padding(bottom = Spacing.xs), style = MyraType.title)
            LazyRow(
              Modifier.focusGroup(), contentPadding = PaddingValues(6.dp),
              horizontalArrangement = Arrangement.spacedBy(13.dp),
            ) {
              items(similar, key = { it.id }) { other ->
                LandscapeTile(
                  other, similar = true,
                  onClick = { shell.open(other, "More like this") },
                  modifier = Modifier.remembersFocus(memory, "more:${other.id}").testTag("more:${other.id}"),
                  onLongClick = { shell.showCardMenu(other) },
                  onPlayKey = { shell.playCard(other) },
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun Episode(detail: TitleDetail, episode: EpisodeItem, modifier: Modifier) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val card = detail.card
  val label = "E${episode.number}   ${episode.title}"
  val minutesLeft = episode.runtimeMinutes?.takeIf { episode.progress > 0f }?.let { (it * (1 - episode.progress)).toInt() }
  FocusSurface(
    onClick = { shell.play.onPlay(card.id, episode.versionId) },
    onPlayKey = { shell.play.onPlay(card.id, episode.versionId) },
    onLongClick = {
      shell.showMenu(
        MenuSpec(label, card.title, listOf(
          MenuItem(if (episode.watched) "Mark unwatched" else "Mark watched", MyraIcons.check) {
            scope.launch {
              shell.source.setWatched(card.id, !episode.watched, episode.id)
              shell.close(false, scope)
            }
          },
          MenuItem("Play in VLC", MyraIcons.external) {
            shell.close(false, scope)
            shell.play.onPlayInVlc(card.id, episode.versionId)
          },
        ))
      )
    },
    description = listOfNotNull(label, "watched".takeIf { episode.watched }, minutesLeft?.let { "$it minutes left" }).joinToString(", "),
    shape = MyraShapes.card,
    containerColor = MyraColors.surface,
    focusedContainerColor = MyraColors.episodeFocus,
    modifier = modifier.fillMaxWidth().height(episodeHeight),
  ) {
    Row(Modifier.align(Alignment.CenterStart).padding(start = 8.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.size(stillSize).clip(MyraShapes.still).background(MyraColors.surfaceRaised)) {
        if (episode.still != null) CardArt(episode.still, stillSize, Modifier.fillMaxSize())
        else Text("${episode.number}", Modifier.align(Alignment.Center), style = MyraType.title)
      }
      Spacer(Modifier.width(Spacing.l))
      Column(Modifier.weight(1f).padding(end = 12.dp)) {
        Text(label, style = MyraType.episode, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(5.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          if (minutesLeft != null) {
            ProgressBar(episode.progress, Modifier.width(82.5.dp))
            Spacer(Modifier.width(10.dp))
          }
          Text(
            if (minutesLeft == null) episode.synopsis else "$minutesLeft min left   ·   ${episode.runtimeMinutes} min",
            style = MyraType.detail, color = MyraColors.text3, maxLines = 1, overflow = TextOverflow.Ellipsis,
          )
        }
      }
      val status = when {
        episode.watched -> "Watched"
        minutesLeft != null -> "Resume"
        else -> "Play"
      }
      Icon(if (episode.watched) MyraIcons.check else MyraIcons.play, null, Modifier.size(15.dp))
      val runtime = episode.runtimeMinutes?.takeIf { minutesLeft == null }?.let { "   ·   $it min" }.orEmpty()
      Text(status + runtime, Modifier.padding(start = 7.dp), style = MyraType.label)
    }
  }
}

@Composable
private fun MissingEpisode(episode: EpisodeItem) {
  Box(
    Modifier.fillMaxWidth().height(40.dp).background(Color(0xFF151A22), MyraShapes.card).padding(start = 136.dp),
    contentAlignment = Alignment.CenterStart,
  ) {
    Text("E${episode.number}   ·   Missing from your library", style = MyraType.detail, color = MyraColors.missing)
  }
}
