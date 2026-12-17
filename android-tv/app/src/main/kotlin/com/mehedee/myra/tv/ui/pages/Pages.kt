package com.mehedee.myra.tv.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.EmptyState
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.PageSkeleton
import com.mehedee.myra.tv.ui.components.PosterCard
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.Load
import com.mehedee.myra.tv.ui.shell.PageFocus
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.rememberLoad
import com.mehedee.myra.tv.ui.shell.remembersFocus
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraType
import com.mehedee.myra.tv.ui.theme.Spacing

/** A rail destination that is not built yet. */
@Composable
fun ComingPage(title: String, icon: ImageVector, message: String) {
  val shell = LocalShell.current
  val memory = rememberFocusMemory("action")
  EmptyState(icon, title, message, "Go to Home", { shell.openHome() }, buttonModifier = Modifier.remembersFocus(memory, "action"))
  PageFocus(memory)
}

@Composable
fun WatchlistScreen() {
  val shell = LocalShell.current
  val (load, retry) = rememberLoad("watchlist") { shell.source.watchlist() }
  when (load) {
    Load.Loading -> PageSkeleton()
    is Load.Failed -> {
      val memory = rememberFocusMemory("retry")
      ErrorState(load.message, retry, buttonModifier = Modifier.remembersFocus(memory, "retry"))
      PageFocus(memory)
    }
    is Load.Ready -> if (load.value.isEmpty()) {
      val memory = rememberFocusMemory("action")
      EmptyState(
        MyraIcons.bookmark,
        "Your Watchlist is empty",
        "Hold OK on a film or series, then choose Add to Watchlist.",
        "Go to Home",
        { shell.openHome() },
        buttonModifier = Modifier.remembersFocus(memory, "action"),
      )
      PageFocus(memory)
    } else {
      Grid(load.value)
    }
  }
}

@Composable
private fun Grid(cards: List<TitleCard>) {
  val shell = LocalShell.current
  val memory = rememberFocusMemory(cards.first().id)
  // A card removed from the list hands focus to the first one.
  LaunchedEffect(cards) {
    if (cards.none { it.id == memory.key }) {
      memory.key = cards.first().id
      if (shell.menu == null) memory.restore()
    }
  }
  Column(Modifier.fillMaxSize().padding(top = Layout.safeY)) {
    Text("Watchlist", Modifier.padding(start = Layout.contentStart), style = MyraType.headline)
    LazyVerticalGrid(
      GridCells.Fixed(6),
      contentPadding = PaddingValues(start = Layout.contentStart, end = Layout.safeX, top = Spacing.l, bottom = Layout.safeY),
      horizontalArrangement = Arrangement.spacedBy(Spacing.l),
      verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
      items(cards, key = { it.id }) { card ->
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          PosterCard(
            card,
            onClick = { shell.open(card, "Watchlist") },
            modifier = Modifier.remembersFocus(memory, card.id),
            onLongClick = { shell.showCardMenu(card) },
            onPlayKey = { shell.playCard(card) },
          )
        }
      }
    }
  }
  PageFocus(memory)
}
