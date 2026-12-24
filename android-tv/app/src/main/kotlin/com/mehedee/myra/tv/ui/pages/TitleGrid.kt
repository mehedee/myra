package com.mehedee.myra.tv.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.LoadState
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.mehedee.myra.tv.ui.components.PosterCard
import com.mehedee.myra.tv.ui.components.SkeletonCard
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.shell.FocusMemory
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.Pivot
import com.mehedee.myra.tv.ui.shell.remembersFocus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

private class PagesModel<T : Any>(source: (visible: Flow<Boolean>) -> Flow<PagingData<T>>) : ViewModel() {
  val visible = MutableStateFlow(false)
  val pages = source(visible).cachedIn(viewModelScope)
}

/**
 * The pages of one list, kept while a page is open and after coming back to it. The cache collects for as
 * long as the page is on the back stack, so [source] gets a flow that says when the page is visible.
 */
@Composable
internal fun <T : Any> rememberPages(key: String, source: (visible: Flow<Boolean>) -> Flow<PagingData<T>>): LazyPagingItems<T> {
  val model = viewModel(key = "pages:$key") { PagesModel(source) }
  LifecycleStartEffect(model) {
    model.visible.value = true
    onStopOrDispose { model.visible.value = false }
  }
  return model.pages.collectAsLazyPagingItems()
}

/** Posters in six columns, on a page without the rail. */
@Composable
internal fun TitleGrid(cards: LazyPagingItems<TitleCard>, memory: FocusMemory, from: String) {
  val shell = LocalShell.current
  Pivot(28.dp) {
    LazyVerticalGrid(
      GridCells.Fixed(6), Modifier.fillMaxSize(), state = rememberLazyGridState(),
      contentPadding = PaddingValues(start = 56.dp, end = 56.dp, top = 28.dp, bottom = 27.dp),
      horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
      items(cards.itemCount, key = cards.itemKey { it.id }) { index ->
        val card = cards[index]
        if (card == null) SkeletonCard() else PosterCard(
          card, { shell.open(card, from) }, Modifier.remembersFocus(memory, card.id).testTag("grid:${card.id}"),
          { shell.showCardMenu(card) }, { shell.playCard(card) },
        )
      }
    }
  }
}

/**
 * Keeps focus on the page while its list changes: when the focused item is gone, the first one takes
 * over, or [fallback] in an empty list. [others] are the page's own buttons, which stay focused.
 */
@Composable
internal fun <T : Any> KeepListFocus(items: LazyPagingItems<T>, memory: FocusMemory, fallback: String, others: Set<String>, key: (T) -> String) {
  val shell = LocalShell.current
  val refresh = items.loadState.refresh
  LaunchedEffect(refresh, items.itemCount) {
    if (refresh !is LoadState.NotLoading || memory.key in others) return@LaunchedEffect
    val loaded = items.itemSnapshotList.items
    if (loaded.any { key(it) == memory.key }) return@LaunchedEffect
    memory.key = loaded.firstOrNull()?.let(key) ?: fallback
    // Behind a panel only the place is noted: closing the panel gives focus back.
    if (shell.menu == null && !shell.formOpen && !shell.railFocused) memory.restore()
  }
}
