@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mehedee.myra.tv.ui.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.LoadState
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.tv.material3.Text
import com.mehedee.myra.tv.data.library.TitleOrder
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.FocusSurface
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.PosterCard
import com.mehedee.myra.tv.ui.home.Offline
import com.mehedee.myra.tv.ui.model.ChannelItem
import com.mehedee.myra.tv.ui.model.TitleCard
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
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

private val posterSize = DpSize(104.dp, 156.dp)
private const val COLUMNS = 5
/** How long the focus rests on a channel before its titles are read. */
private const val REST = 180L

/** All channels at the left, the titles of one at the right. */
@Composable
fun ChannelsScreen() {
  val shell = LocalShell.current
  val (load, retry) = rememberLoad("channels") { shell.library.channels() }
  val channels = (load as? Load.Ready)?.value
  when {
    load == Load.Loading -> Spacer(Modifier.fillMaxSize())
    channels.isNullOrEmpty() -> {
      val memory = rememberFocusMemory("retry")
      ErrorState((load as? Load.Failed)?.message ?: "The library has no channels.", retry, buttonModifier = Modifier.remembersFocus(memory, "retry"))
      PageFocus(memory)
    }
    else -> Content(channels)
  }
}

@Composable
private fun Content(channels: List<ChannelItem>) {
  val shell = LocalShell.current
  val scope = rememberCoroutineScope()
  var shown by rememberSaveable { mutableLongStateOf(shell.channel ?: channels.first().id) }
  var order by rememberSaveable { mutableStateOf(TitleOrder.NEWEST) }
  val memory = rememberFocusMemory("channel:$shown")
  val current = channels.firstOrNull { it.id == shown } ?: channels.first()
  // Home asked for one channel.
  LaunchedEffect(Unit) {
    shell.channel?.let {
      shown = it
      memory.key = "channel:$it"
      shell.channel = null
    }
  }
  val resting = remember { mutableStateOf<Long?>(null) }
  LaunchedEffect(resting.value) {
    val next = resting.value ?: return@LaunchedEffect
    delay(REST)
    shown = next
  }
  val onList = remember { FocusRequester() }
  val header = remember { FocusRequester() }
  val grid = rememberFocusMemory("")
  DisposableEffect(shell) {
    shell.pageBack = {
      (!memory.key.startsWith("channel:")).also {
        if (it) {
          memory.key = "channel:$shown"
          scope.launch { memory.restore() }
        }
      }
    }
    onDispose { shell.pageBack = null }
  }
  val list = rememberLazyListState(maxOf(0, channels.indexOf(current) - 4))
  LazyColumn(
    Modifier.padding(start = Layout.safeX - 6.dp, top = 70.dp).width(258.dp).fillMaxHeight()
      .focusProperties {
        enter = { onList }
        exit = { if (it == FocusDirection.Left || it == FocusDirection.Down) FocusRequester.Cancel else FocusRequester.Default }
      }.focusGroup().testTag("channels"),
    list, contentPadding = PaddingValues(6.dp, 6.dp, 6.dp, 80.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    items(channels, key = { it.id }) { channel ->
      val key = "channel:${channel.id}"
      FocusSurface(
        { scope.launch { shown = channel.id; header.requestFocus() } },
        listOfNotNull(channel.name, "${channel.titles} titles", "not answering".takeIf { channel.down }).joinToString(", "),
        RoundedCornerShape(9.dp),
        Modifier.fillMaxWidth().height(36.dp).remembersFocus(memory, key).testTag(key)
          .then(if (channel.id == current.id) Modifier.focusRequester(onList) else Modifier)
          .onFocusChanged { if (it.isFocused) resting.value = channel.id else if (resting.value == channel.id) resting.value = null }
          .focusProperties { right = header },
        containerColor = if (channel.id == current.id) MyraColors.selected else Color.Transparent,
        contentColor = if (channel.id == current.id) Color.White else MyraColors.text2,
        focusedContainerColor = MyraColors.focusFill, focusedContentColor = MyraColors.ink,
      ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
          Text(channel.name, Modifier.weight(1f), style = MyraType.action, maxLines = 1, overflow = TextOverflow.Ellipsis)
          if (channel.down) Spacer(Modifier.padding(horizontal = 8.dp).size(7.dp).background(MyraColors.danger, MyraShapes.pill))
          Text(number(channel.titles), style = MyraType.caption)
        }
      }
    }
  }
  Box(Modifier.fillMaxSize().padding(start = 322.dp)) {
    key(current.id) { Titles(current, order, memory, grid, header, onList) { order = it } }
  }
  if (current.down) Offline(all = channels.all { it.down }, listOf(current))
  PageFocus(memory)
}

@Composable
private fun Titles(
  channel: ChannelItem, order: TitleOrder, memory: FocusMemory, grid: FocusMemory, header: FocusRequester, onList: FocusRequester,
  onOrder: (TitleOrder) -> Unit,
) {
  val shell = LocalShell.current
  val data = shell.library.data
  val pages = rememberPages("${channel.id}:$order") { visible -> shell.library.pages(channel.id, order, visible) }
  KeepGridFocus(pages, memory, grid)
  val check by data.checkProgress.collectAsStateWithLifecycle()
  val checking = check?.let { it.running && it.target == "channel:${channel.id}" } == true
  val scope = rememberCoroutineScope()
  Column(Modifier.fillMaxSize()) {
    Row(Modifier.padding(start = 14.dp, top = 74.dp, end = Layout.safeX), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      Text(channel.name, Modifier.weight(1f), style = MyraType.compact, maxLines = 1, overflow = TextOverflow.Ellipsis)
      PillButton(
        if (order == TitleOrder.NEWEST) "Newest first" else "A to Z", { onOrder(if (order == TitleOrder.NEWEST) TitleOrder.NAME else TitleOrder.NEWEST) },
        Modifier.focusRequester(header).remembersFocus(memory, "btn:order").testTag("btn:order").focusProperties { left = onList; down = grid.entry },
      )
      PillButton(
        if (checking) "Stop" else "Check for new", { if (checking) scope.launch { data.stopCheck() } else data.checkChannel(channel.id) },
        Modifier.remembersFocus(memory, "btn:check").testTag("btn:check").focusProperties { down = grid.entry },
      )
    }
    when {
      pages.itemCount > 0 -> Pivot(24.dp) {
        LazyVerticalGrid(
          GridCells.Fixed(COLUMNS),
          Modifier.fillMaxSize().padding(top = 4.dp).focusProperties {
            exit = { if (it == FocusDirection.Right || it == FocusDirection.Down) FocusRequester.Cancel else if (it == FocusDirection.Up) header else FocusRequester.Default }
          }.focusGroup(),
          key(order) { rememberLazyGridState() }, PaddingValues(start = 14.dp, end = Layout.safeX - 6.dp, top = 14.dp, bottom = 60.dp),
          horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          items(pages.itemCount, key = pages.itemKey { it.id }) { index ->
            val card = pages[index] ?: return@items
            PosterCard(
              card, { shell.open(card) },
              Modifier.remembersFocus(memory, "grid:${card.id}").remembersFocus(grid, card.id).testTag("grid:${card.id}")
                .then(if (index % COLUMNS == 0) Modifier.focusProperties { left = onList } else Modifier),
              { shell.showCardMenu(card) }, { shell.playCard(card) }, grow = false, grid = true, size = posterSize,
            )
          }
        }
      }
      pages.loadState.refresh is LoadState.Error -> Text("This channel could not be read.", Modifier.padding(14.dp), style = MyraType.body, color = MyraColors.text2)
      pages.loadState.refresh is LoadState.NotLoading -> Text("No titles in this channel yet.", Modifier.padding(14.dp), style = MyraType.body, color = MyraColors.text2)
    }
  }
}

/** The title with the focus may leave the list: the first one then takes its place. */
@Composable
private fun KeepGridFocus(pages: LazyPagingItems<TitleCard>, memory: FocusMemory, grid: FocusMemory) {
  val shell = LocalShell.current
  val refresh = pages.loadState.refresh
  // Coming back to the page, the titles arrive after the page asked for its focus.
  val arrived = remember { booleanArrayOf(false) }
  LaunchedEffect(refresh, pages.itemCount) {
    if (refresh !is LoadState.NotLoading) return@LaunchedEffect
    val loaded = pages.itemSnapshotList.items
    if (!arrived[0] && loaded.any { "grid:${it.id}" == memory.key }) {
      arrived[0] = true
      if (shell.menu == null && !shell.tabsFocused) memory.restore()
    }
    if (loaded.none { it.id == grid.key }) grid.key = loaded.firstOrNull()?.id.orEmpty()
    if (!memory.key.startsWith("grid:") || loaded.any { "grid:${it.id}" == memory.key }) return@LaunchedEffect
    memory.key = if (loaded.isEmpty()) "btn:order" else "grid:${grid.key}"
    if (shell.menu == null && !shell.tabsFocused) memory.restore()
  }
}

private class PagesModel<T : Any>(source: (visible: Flow<Boolean>) -> Flow<PagingData<T>>) : ViewModel() {
  val visible = MutableStateFlow(false)
  val pages = source(visible).cachedIn(viewModelScope)
}

/**
 * The pages of one list, kept while a page is open and after coming back to it. [source] gets a flow that says when
 * the page is visible.
 */
@Composable
private fun <T : Any> rememberPages(key: String, source: (visible: Flow<Boolean>) -> Flow<PagingData<T>>): LazyPagingItems<T> {
  val model = viewModel(key = "pages:$key") { PagesModel(source) }
  LifecycleStartEffect(model) {
    model.visible.value = true
    onStopOrDispose { model.visible.value = false }
  }
  return model.pages.collectAsLazyPagingItems()
}
