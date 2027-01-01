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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.CardArt
import com.mehedee.myra.tv.ui.components.Chip
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.components.HeroPlane
import com.mehedee.myra.tv.ui.components.MetadataLine
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.OnPlane
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.PlaneTitle
import com.mehedee.myra.tv.ui.components.ProgressBar
import com.mehedee.myra.tv.ui.components.ReturnLabel
import com.mehedee.myra.tv.ui.components.rememberPlane
import com.mehedee.myra.tv.ui.model.EpisodeItem
import com.mehedee.myra.tv.ui.model.TitleDetail
import com.mehedee.myra.tv.ui.shell.FocusMemory
import com.mehedee.myra.tv.ui.shell.Load
import com.mehedee.myra.tv.ui.shell.LocalShell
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
import com.mehedee.myra.tv.ui.theme.Quiet
import com.mehedee.myra.tv.ui.theme.Spacing
import com.mehedee.myra.tv.ui.title.WatchlistButton
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

private val stillSize = DpSize(96.dp, 54.dp)
private val episodeHeight = 68.dp

@Composable
fun SeriesScreen(titleId: String) {
  val shell = LocalShell.current
  val (load, retry) = rememberLoad("title:$titleId") { shell.library.detail(titleId) }
  val detail = (load as? Load.Ready)?.value
  if (load == Load.Loading) return Spacer(Modifier.fillMaxSize())
  if (detail != null && (detail.seasons.isNotEmpty() || detail.otherFiles.isNotEmpty())) return Content(detail)
  val memory = rememberFocusMemory("retry")
  ErrorState((load as? Load.Failed)?.message ?: "This series is no longer in the library.", retry, buttonModifier = Modifier.remembersFocus(memory, "retry"))
  PageFocus(memory)
}

internal fun seasonName(number: Int) = if (number == 0) "Specials" else "Season $number"

@Composable
private fun Content(detail: TitleDetail) {
  val shell = LocalShell.current
  val data = shell.library.data
  val scope = rememberCoroutineScope()
  val card = detail.card
  val seasons = detail.seasons
  // Fixed on the first visit: marking an episode watched must not move the page.
  var season by rememberSaveable { mutableIntStateOf(detail.nextEpisode?.season ?: seasons.firstOrNull()?.number ?: 1) }
  val selected = seasons.firstOrNull { it.number == season } ?: seasons.firstOrNull()
  val episodes = detail.episodes[selected?.number].orEmpty()
  val memory = rememberFocusMemory(
    detail.nextEpisode?.takeIf { it.versionId != null }?.let { "ep:${it.id}" } ?: selected?.let { "season:${it.number}" } ?: "btn:check",
  )
  val tab = remember { FocusRequester() }
  val check by data.checkProgress.collectAsStateWithLifecycle()
  val checking = check?.let { it.running && it.target == "title:${card.id}" } == true
  LaunchedEffect(detail) {
    val gone = memory.key.startsWith("ep:") && episodes.none { !it.missing && "ep:${it.id}" == memory.key } ||
      memory.key.startsWith("season:") && seasons.none { "season:${it.number}" == memory.key }
    if (gone) {
      memory.key = selected?.let { "season:${it.number}" } ?: "btn:check"
      if (shell.menu == null) memory.restore()
    }
  }
  val plane = rememberPlane(card.backdrop)
  Column(Modifier.fillMaxSize()) {
    // The plane is low here: the episodes are what this page is for.
    Box(Modifier.fillMaxWidth().height(206.dp)) {
      HeroPlane(plane, Modifier.matchParentSize())
      OnPlane(plane) {
        Column(Modifier.padding(start = Layout.safeX, top = 30.dp).widthIn(max = 380.dp)) {
          ReturnLabel("Back")
          Spacer(Modifier.height(10.dp))
          PlaneTitle(card.title, 380.dp, MyraType.headline)
          Spacer(Modifier.height(5.dp))
          MetadataLine(listOfNotNull(card.year?.toString(), card.genre, card.lengthLabel), score = card.score)
          Text(
            detail.description.ifEmpty { "No description for this series yet. It still plays." }, Modifier.padding(top = 7.dp),
            style = MyraType.body, color = Quiet.text2, maxLines = 2, overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
    Row(Modifier.padding(top = 8.dp, end = Layout.safeX), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      LazyRow(
        Modifier.weight(1f).focusProperties {
          enter = { if (it == FocusDirection.Up || it == FocusDirection.Down) tab else FocusRequester.Default }
        }.focusGroup(),
        rememberLazyListState(maxOf(0, seasons.indexOf(selected) - 2)), PaddingValues(start = Layout.safeX, end = 8.dp, top = 7.dp, bottom = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        items(seasons, key = { it.number }) { info ->
          val current = info == selected
          Chip(
            seasonName(info.number), current, { season = info.number },
            Modifier.testTag("season:${info.number}").then(if (current) Modifier.focusRequester(tab) else Modifier)
              .onFocusChanged { if (it.isFocused) season = info.number }
              .remembersFocus(memory, "season:${info.number}"),
          )
        }
      }
      PillButton(
        if (checking) "Stop" else "Check for new episodes", { if (checking) scope.launch { data.stopCheck() } else data.checkTitle(card.id) },
        Modifier.remembersFocus(memory, "btn:check").testTag("btn:check"),
      )
      WatchlistButton(card, memory)
    }
    selected?.let {
      Text(
        listOfNotNull("${it.watchedCount} of ${it.episodeCount} watched", episodes.count { it.missing }.takeIf { it > 0 }?.let { "$it missing" }).joinToString(" · "),
        Modifier.padding(start = Layout.safeX, top = 2.dp, bottom = 4.dp), style = MyraType.caption, color = MyraColors.text2,
      )
    }
    // Keyed by season: each season has its own scroll position and remembered row.
    key(selected?.number) { Episodes(detail, episodes, memory, tab, Modifier.weight(1f)) }
  }
  PageFocus(memory)
}

@Composable
private fun Episodes(detail: TitleDetail, episodes: List<EpisodeItem>, memory: FocusMemory, tab: FocusRequester, modifier: Modifier) {
  val shell = LocalShell.current
  val target = remember {
    episodes.firstOrNull { it.id == detail.nextEpisode?.id } ?: episodes.firstOrNull { !it.watched && !it.missing } ?: episodes.firstOrNull { !it.missing }
  }
  val inList = rememberFocusMemory(target?.let { "ep:${it.id}" } ?: detail.otherFiles.firstOrNull()?.let { "file:${it.id}" }.orEmpty())
  // Start one row above the next episode, so the previous one gives context.
  val list = rememberLazyListState(maxOf(0, episodes.indexOfFirst { it.id == target?.id } - 1))
  Pivot(episodeHeight + 16.dp) {
    LazyColumn(
      modifier.fillMaxWidth().clipToBounds().focusProperties {
        enter = { if (it == FocusDirection.Down) inList.entry else FocusRequester.Default }
        exit = {
          when (it) {
            FocusDirection.Up -> if (episodes.isEmpty()) FocusRequester.Default else tab
            FocusDirection.Left, FocusDirection.Right -> FocusRequester.Cancel
            else -> FocusRequester.Default
          }
        }
      }.focusGroup(),
      list, PaddingValues(start = Layout.safeX, end = Layout.safeX, top = 6.dp, bottom = 60.dp), verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
      items(episodes, key = { it.id }, contentType = { it.missing }) { episode ->
        val key = "ep:${episode.id}"
        if (episode.missing) MissingEpisode(episode)
        else Episode(detail, episode, Modifier.remembersFocus(memory, key).remembersFocus(inList, key).testTag(key))
      }
      if (detail.otherFiles.isNotEmpty()) {
        item(key = "other", contentType = "header") { Text("Other files", Modifier.padding(top = Spacing.l, bottom = Spacing.xs), style = MyraType.title) }
        items(detail.otherFiles, key = { it.id }, contentType = { "file" }) { file ->
          val key = "file:${file.id}"
          FocusSurface(
            { shell.play.onPlay(detail.card.id, file.id) }, file.label, MyraShapes.card,
            Modifier.fillMaxWidth().height(48.dp).remembersFocus(memory, key).remembersFocus(inList, key),
            containerColor = MyraColors.surface, focusedContainerColor = MyraColors.surfaceRaised,
          ) {
            Row(Modifier.align(Alignment.CenterStart).padding(horizontal = Spacing.l)) {
              Text(file.label, Modifier.weight(1f), style = MyraType.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
  val label = "E${episode.number}   ${episode.title}"
  val minutesLeft = episode.runtimeMinutes?.takeIf { episode.progress > 0f && !episode.watched }?.let { (it * (1 - episode.progress)).toInt() }
  val play = { shell.play.onPlay(card.id, episode.versionId) }
  FocusSurface(
    play, listOfNotNull(label, "watched".takeIf { episode.watched }, minutesLeft?.let { "$it minutes left" }).joinToString(", "), MyraShapes.card,
    modifier.fillMaxWidth().height(episodeHeight),
    onLongClick = {
      shell.showMenu(MenuSpec(label, card.title, listOf(
        MenuItem(if (episode.watched) "Mark unwatched" else "Mark watched", MyraIcons.check) {
          scope.launch {
            shell.library.setEpisodeWatched(card.id, episode.id, !episode.watched)
            shell.close(scope)
          }
        },
        MenuItem("Play in VLC", MyraIcons.external) {
          shell.close(scope)
          shell.play.onPlayInVlc(card.id, episode.versionId)
        },
      )))
    },
    onPlayKey = play,
    containerColor = MyraColors.surface, focusedContainerColor = MyraColors.surfaceRaised,
  ) {
    Row(Modifier.align(Alignment.CenterStart).padding(start = 7.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.size(stillSize).clip(MyraShapes.still).background(MyraColors.surfaceRaised)) {
        if (episode.still != null) CardArt(episode.still, stillSize, Modifier.fillMaxSize())
        else Text("${episode.number}", Modifier.align(Alignment.Center), style = MyraType.title)
      }
      Spacer(Modifier.width(Spacing.l))
      Column(Modifier.weight(1f).padding(end = 12.dp)) {
        Text(label, style = MyraType.episode, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (minutesLeft != null) Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
          ProgressBar(episode.progress, Modifier.width(82.dp))
          Text("$minutesLeft min left", Modifier.padding(start = 10.dp), style = MyraType.detail, color = MyraColors.text2, maxLines = 1)
        }
      }
      Icon(if (episode.watched) MyraIcons.check else MyraIcons.play, null, Modifier.size(15.dp))
      val status = if (episode.watched) "Watched" else if (minutesLeft != null) "Resume" else "Play"
      val runtime = episode.runtimeMinutes?.takeIf { minutesLeft == null }?.let { " · $it min" }.orEmpty()
      Text(status + runtime, Modifier.padding(start = 7.dp), style = MyraType.label)
    }
  }
}

@Composable
private fun MissingEpisode(episode: EpisodeItem) {
  Box(
    Modifier.fillMaxWidth().height(36.dp).background(Color.White.copy(alpha = .03f), MyraShapes.card).padding(start = 119.dp),
    contentAlignment = Alignment.CenterStart,
  ) { Text("E${episode.number} is missing from your library", style = MyraType.detail, color = MyraColors.text3) }
}
