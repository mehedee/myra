package com.mehedee.myra.tv.ui.home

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.CardRow
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.components.HeroContent
import com.mehedee.myra.tv.ui.components.HeroHeight
import com.mehedee.myra.tv.ui.components.HeroPlane
import com.mehedee.myra.tv.ui.components.LandscapeTile
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.OnPlane
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.coverArt
import com.mehedee.myra.tv.ui.components.rememberPlane
import com.mehedee.myra.tv.ui.components.showsFromTop
import com.mehedee.myra.tv.ui.model.ChannelItem
import com.mehedee.myra.tv.ui.model.HomeFeed
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.model.TitleKind
import com.mehedee.myra.tv.ui.model.artOf
import com.mehedee.myra.tv.ui.shell.FocusMemory
import com.mehedee.myra.tv.ui.shell.Load
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.PageFocus
import com.mehedee.myra.tv.ui.shell.Pivot
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.rememberLoad
import com.mehedee.myra.tv.ui.shell.remembersFocus
import com.mehedee.myra.tv.ui.start.number
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

@Composable
fun HomeScreen() {
  val shell = LocalShell.current
  val (load, retry) = rememberLoad("home") { shell.library.home() }
  when (load) {
    Load.Loading -> Spacer(Modifier.fillMaxSize())
    is Load.Failed -> {
      val memory = rememberFocusMemory("retry")
      ErrorState(load.message, retry, buttonModifier = Modifier.remembersFocus(memory, "retry"))
      PageFocus(memory)
    }
    is Load.Ready -> Content(load.value)
  }
}

@Composable
private fun Content(feed: HomeFeed) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  val memory = rememberFocusMemory("hero:play")
  val list = rememberLazyListState()
  val down = feed.channels.filter { it.down }
  val edge = with(LocalDensity.current) { 40.dp.toPx() }
  LaunchedEffect(list) {
    snapshotFlow { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > edge }.collect { shell.tabsHidden = it }
  }
  DisposableEffect(shell) {
    shell.pageBack = {
      (list.firstVisibleItemIndex > 0 || !memory.key.startsWith("hero:")).also {
        if (it) scope.launch {
          list.scrollToItem(0)
          memory.key = "hero:play"
          memory.restore()
        }
      }
    }
    onDispose {
      shell.pageBack = null
      shell.tabsHidden = false
    }
  }
  // The element with the focus stays clear of the row's name above it.
  Pivot(118.dp) {
    LazyColumn(Modifier.fillMaxSize().testTag("home"), list, contentPadding = PaddingValues(bottom = if (down.isEmpty()) 40.dp else 84.dp)) {
      item(key = "hero") { Hero(feed, memory) }
      item(key = "watching") { Tiles("Continue Watching", feed.watching.drop(1), memory, "watching:") }
      item(key = "channels") {
        CardRow("Channels", feed.channels, { it.id.toString() }, memory, "channel:", "hero:play", Modifier.padding(top = 14.dp)) { channel, modifier ->
          ChannelTile(channel, { shell.openChannel(channel.id) }, modifier)
        }
      }
      item(key = "watchlist") { Tiles("Watchlist", feed.watchlist, memory, "watchlist:") }
      item(key = "newest") { Tiles("Recently added", feed.newest, memory, "new:") }
    }
  }
  if (down.isNotEmpty()) Offline(all = down.size == feed.channels.size, down)
  PageFocus(memory)
}

@Composable
private fun Tiles(title: String, cards: List<TitleCard>, memory: FocusMemory, prefix: String) {
  val shell = LocalShell.current
  CardRow(title, cards, { it.id }, memory, prefix, "hero:play", if (cards.isEmpty()) Modifier else Modifier.padding(top = 14.dp)) { card, modifier ->
    LandscapeTile(
      card, { if (card.resume != null) shell.playCard(card) else shell.open(card) }, modifier,
      { shell.showCardMenu(card) }, { shell.playCard(card) },
    )
  }
}

@Composable
private fun Hero(feed: HomeFeed, memory: FocusMemory) {
  val shell = LocalShell.current
  val card = feed.hero ?: return Column(Modifier.padding(start = Layout.safeX, top = 110.dp)) {
    Text("Nothing in your library yet", style = MyraType.headline)
    Spacer(Modifier.height(16.dp))
    PillButton("Channels", { shell.openChannel(feed.channels.firstOrNull()?.id ?: return@PillButton) }, Modifier.remembersFocus(memory, "hero:play"))
  }
  val plane = rememberPlane(card.backdrop)
  Box(Modifier.fillMaxWidth().height(HeroHeight).showsFromTop()) {
    HeroPlane(plane, Modifier.matchParentSize())
    OnPlane(plane) {
      HeroContent(if (card.resume != null) "Pick up where you left off" else "New in your library", card, Modifier.padding(start = Layout.safeX, top = 78.dp)) {
        Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          val series = card.kind == TitleKind.Series
          val starts = card.resume != null || !series
          PillButton(
            if (card.resume != null) "Resume" else if (series) "Episodes" else "Play", { if (starts) shell.playCard(card) else shell.open(card) },
            Modifier.remembersFocus(memory, "hero:play").testTag("hero:play"), MyraIcons.play.takeIf { starts }, prominent = true,
          )
          if (starts) PillButton(if (series) "Episodes" else "Details", { shell.open(card) }, Modifier.remembersFocus(memory, "hero:open").testTag("hero:open"))
        }
      }
    }
  }
}

/** A channel in the Home row: its own colour and how many titles it has. */
@Composable
private fun ChannelTile(channel: ChannelItem, onClick: () -> Unit, modifier: Modifier) {
  val art = remember(channel.name) { artOf(channel.name) }
  FocusSurface(
    onClick, listOfNotNull(channel.name, "${channel.titles} titles", "not answering".takeIf { channel.down }).joinToString(", "),
    MyraShapes.card, modifier.size(188.dp, 74.dp),
  ) {
    Column(Modifier.fillMaxSize().coverArt(art).padding(horizontal = 14.dp, vertical = 11.dp)) {
      Text(channel.name, style = MyraType.cover, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(if (channel.down) "Not answering" else "${number(channel.titles)} titles", Modifier.padding(top = 3.dp), style = MyraType.caption, color = Color.White)
    }
  }
}

/** Says which channels cannot play now. */
@Composable
internal fun Offline(all: Boolean, down: List<ChannelItem>) {
  Box(Modifier.fillMaxSize()) {
    Text(
      if (all) "Your servers are not answering. Check that the TV is on your home network."
      else "Not answering: ${down.joinToString(", ") { it.name }}. You can browse them, but nothing will play.",
      Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0xFF4A1D1B)).padding(horizontal = Layout.safeX, vertical = 11.dp).testTag("offline"),
      style = MyraType.action, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
  }
}
