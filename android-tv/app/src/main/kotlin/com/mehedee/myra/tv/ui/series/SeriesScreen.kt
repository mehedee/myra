@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.series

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
import com.mehedee.myra.tv.ui.components.Backdrop
import com.mehedee.myra.tv.ui.components.CardArt
import com.mehedee.myra.tv.ui.components.Chip
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.components.MetadataLine
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.PageSkeleton
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.ProgressBar
import com.mehedee.myra.tv.ui.components.SkeletonBlock
import com.mehedee.myra.tv.ui.model.EpisodeItem
import com.mehedee.myra.tv.ui.model.SeasonInfo
import com.mehedee.myra.tv.ui.model.TitleDetail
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

private val stillSize = DpSize(112.dp, 63.dp)
private val episodeHeight = 76.dp

@Composable
fun SeriesScreen(titleId: String) {
  val shell = LocalShell.current
  val (detail, retryDetail) = rememberLoad("title:$titleId") { shell.source.title(titleId) }
  val (seasons, retrySeasons) = rememberLoad("seasons:$titleId") { shell.source.seasons(titleId) }
  when {
    detail is Load.Ready && seasons is Load.Ready && detail.value != null && seasons.value.isNotEmpty() ->
      Content(detail.value, seasons.value)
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
private fun Content(detail: TitleDetail, seasons: List<SeasonInfo>) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val card = detail.card
  val next = detail.nextEpisode
  // Both are fixed on the first visit: marking an episode watched must not move the page.
  val start = rememberSaveable { next?.season ?: seasons.first().number }
  var season by rememberSaveable { mutableIntStateOf(start) }
  val memory = rememberFocusMemory(next?.let { "ep:${it.id}" } ?: "btn:play")
  val play = remember { FocusRequester() }
  val tab = remember { FocusRequester() }
  val (episodes, retry) = rememberLoad("episodes:${card.id}:$season") { shell.source.episodes(card.id, season) }

  Box(Modifier.fillMaxSize()) {
    Backdrop(card.backdrop)
    Column(Modifier.fillMaxSize().padding(top = Layout.safeY, bottom = Layout.safeY)) {
      Column(Modifier.padding(horizontal = Layout.safeX)) {
        Text(card.title, style = MyraType.headline, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(Spacing.xs))
        MetadataLine(
          listOfNotNull(card.year?.toString(), "${seasons.size} ${if (seasons.size == 1) "season" else "seasons"}", card.rating, detail.genres.joinToString(", ")),
          quality = card.quality,
        )
        Spacer(Modifier.height(Spacing.s))
        Text(card.synopsis, Modifier.widthIn(max = 560.dp), style = MyraType.body, color = MyraColors.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(Spacing.m))
        Row(
          Modifier.focusProperties { enter = { if (it == FocusDirection.Up) play else FocusRequester.Default } }.focusGroup(),
          horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
          val label = when {
            next == null -> "Play from start"
            next.progress > 0f -> "Resume S${next.season} · E${next.number}"
            else -> "Play S${next.season} · E${next.number}"
          }
          PillButton(
            label,
            onClick = { shell.play.onPlay(card.id, next?.versionId) },
            icon = MyraIcons.play,
            modifier = Modifier.focusRequester(play).remembersFocus(memory, "btn:play"),
          )
          PillButton(
            if (card.watchlisted) "In Watchlist" else "Watchlist",
            { scope.launch { shell.source.toggleWatchlist(card.id) } },
            Modifier.remembersFocus(memory, "btn:watchlist"),
            if (card.watchlisted) MyraIcons.bookmarkFilled else MyraIcons.bookmark,
          )
          PillButton("Trailer", { shell.play.onTrailer(card.id) }, Modifier.remembersFocus(memory, "btn:trailer"), MyraIcons.trailer)
        }
      }
      Spacer(Modifier.height(Spacing.s))
      LazyRow(
        Modifier
          .fillMaxWidth()
          .focusProperties {
            enter = { if (it == FocusDirection.Up || it == FocusDirection.Down) tab else FocusRequester.Default }
            exit = { if (it == FocusDirection.Left || it == FocusDirection.Right) FocusRequester.Cancel else FocusRequester.Default }
          }
          .focusGroup(),
        contentPadding = PaddingValues(horizontal = Layout.safeX, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
      ) {
        items(seasons, key = { it.number }) { info ->
          Chip(
            "S${info.number}",
            selected = info.number == season,
            onClick = { season = info.number },
            modifier = Modifier
              .testTag("season:${info.number}")
              .then(if (info.number == season) Modifier.focusRequester(tab) else Modifier)
              .onFocusChanged { if (it.isFocused) season = info.number }
              .remembersFocus(memory, "season:${info.number}"),
            leading = { SeasonRing(info) },
          )
        }
      }
      when (episodes) {
        Load.Loading -> SkeletonBlock(Modifier.padding(horizontal = Layout.safeX).fillMaxWidth().height(episodeHeight))
        is Load.Failed -> ErrorState(episodes.message, retry)
        // Keyed by season: each season has its own scroll position and remembered row.
        is Load.Ready -> key(season) { Episodes(detail, episodes.value, memory, tab, Modifier.weight(1f)) }
      }
    }
  }
  PageFocus(memory)
}

/** Small ring showing how much of a season has been watched. */
@Composable
private fun SeasonRing(info: SeasonInfo) {
  val color = LocalContentColor.current
  val fraction = if (info.episodeCount == 0) 0f else info.watchedCount.toFloat() / info.episodeCount
  Spacer(
    Modifier.size(12.dp).drawBehind {
      val stroke = Stroke(2.dp.toPx())
      drawCircle(color, alpha = 0.3f, style = stroke)
      drawArc(color, -90f, 360f * fraction, useCenter = false, style = stroke)
    }
  )
}

@Composable
private fun Episodes(
  detail: TitleDetail,
  episodes: List<EpisodeItem>,
  memory: FocusMemory,
  tab: FocusRequester,
  modifier: Modifier,
) {
  val target = remember(episodes) {
    episodes.firstOrNull { it.id == detail.nextEpisode?.id }
      ?: episodes.firstOrNull { !it.watched && !it.missing }
      ?: episodes.firstOrNull { !it.missing }
  }
  val inList = rememberFocusMemory("ep:${target?.id}")
  // Start one row above the next episode, so the previous one gives context.
  val list = rememberLazyListState(maxOf(0, episodes.indexOfFirst { it.id == target?.id } - 1))
  val otherFiles = detail.otherFiles
  val shell = LocalShell.current

  Pivot(episodeHeight + Spacing.xs) {
    LazyColumn(
      modifier
        .fillMaxWidth()
        .clipToBounds()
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
      // The extra inset keeps the scaled focused row inside the safe area.
      contentPadding = PaddingValues(horizontal = Layout.safeX + 9.dp, vertical = Spacing.xs),
      verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
      items(episodes, key = { it.id }, contentType = { it.missing }) { episode ->
        if (episode.missing) {
          MissingEpisode(episode)
        } else {
          val key = "ep:${episode.id}"
          Episode(detail, episode, Modifier.remembersFocus(memory, key).remembersFocus(inList, key).testTag(key))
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
            focusedScale = 1.01f,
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
    }
  }
}

@Composable
private fun Episode(detail: TitleDetail, episode: EpisodeItem, modifier: Modifier) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val card = detail.card
  val label = "E${episode.number} · ${episode.title}"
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
    description = if (episode.watched) "$label, watched" else label,
    shape = MyraShapes.card,
    focusedScale = 1.02f,
    focusedContainerColor = MyraColors.surfaceRaised,
    modifier = modifier.fillMaxWidth().height(episodeHeight),
  ) {
    Row(Modifier.align(Alignment.CenterStart).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.size(stillSize).clip(MyraShapes.card)) {
        episode.still?.let { CardArt(it, stillSize, Modifier.fillMaxSize()) }
          ?: Box(Modifier.fillMaxSize().background(MyraColors.surfaceRaised))
        Text("${episode.number}", Modifier.align(Alignment.Center), style = MyraType.title)
        if (episode.progress > 0f) {
          ProgressBar(episode.progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp).height(3.dp), height = 3)
        }
      }
      Spacer(Modifier.width(Spacing.l))
      Column(Modifier.weight(1f)) {
        Text(label, style = MyraType.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
          listOfNotNull(episode.runtimeMinutes?.let { "$it min" }, minutesLeft?.let { "$it min left" }).joinToString("  ·  "),
          style = MyraType.caption,
          color = MyraColors.text2,
        )
        Text(episode.synopsis, Modifier.widthIn(max = 560.dp), style = MyraType.caption, color = MyraColors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
      if (episode.watched) Icon(MyraIcons.check, null, Modifier.padding(horizontal = Spacing.m).size(20.dp), tint = MyraColors.text2)
    }
  }
}

/** A gap in the numbering. It is not focusable: there is nothing to do with it. */
@Composable
private fun MissingEpisode(episode: EpisodeItem) {
  Row(
    Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp).alpha(0.7f),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(Modifier.size(stillSize.width, 36.dp).clip(MyraShapes.card).background(Color(0x14FFFFFF)))
    Spacer(Modifier.width(Spacing.l))
    Text("E${episode.number} missing", style = MyraType.label, color = MyraColors.text2)
  }
}
