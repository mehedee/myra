package com.mehedee.myra.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType

val PosterSize = DpSize(120.dp, 180.dp)
val TileSize = DpSize(188.dp, 106.dp)
private val similarSize = DpSize(160.dp, 82.dp)
private val tileShade = Brush.verticalGradient(.64f to Color.Transparent, 1f to Color(0xC9000000))
private val similarShade = Brush.verticalGradient(.3f to Color.Transparent, .82f to Color(0xE6000000))

private fun TitleCard.description() = listOfNotNull(
  title, year, language, languages?.badge?.let { "audio $it" }, resume?.episodeLabel, resume?.let { "${it.remainingMinutes} minutes left" },
  "watched".takeIf { watched },
).joinToString(", ")

/** The poster grows 6% upward and sideways when focused. Its title below does not move. */
const val PosterFocusScale = 1.06f

@Composable
fun PosterCard(
  card: TitleCard,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  onLongClick: (() -> Unit)? = null,
  onPlayKey: (() -> Unit)? = null,
  /** False in a tight grid that has no room above the poster for the growth. */
  grow: Boolean = true,
  /** In a grid every poster has its name and year below; in a row only the focused one has its name. */
  grid: Boolean = false,
) {
  // Read by the lines under the poster only, so that a move does not compose the card itself.
  val focused = remember { mutableStateOf(false) }
  Column(Modifier.width(PosterSize.width)) {
    FocusSurface(
      onClick, card.description(), MyraShapes.card,
      modifier.size(PosterSize).onFocusChanged { focused.value = it.hasFocus },
      onLongClick, onPlayKey,
      focusScale = if (grow) PosterFocusScale else 1f,
    ) {
      CardArt(card.poster, PosterSize, Modifier.fillMaxSize(), name = card.title)
      if (card.watched) WatchedBadge(Modifier.align(Alignment.TopEnd).padding(6.dp))
    }
    PosterName(card, grid, focused)
  }
}

@Composable
private fun PosterName(card: TitleCard, grid: Boolean, focused: State<Boolean>) {
  Column {
    // The room stays when the name is not shown, so nothing moves with the focus.
    Text(
      if (grid || focused.value) card.title else "", Modifier.padding(top = 9.dp), style = MyraType.poster,
      color = if (focused.value) Color.White else MyraColors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
    if (grid) Caption(listOfNotNull(card.year), if (focused.value) MyraColors.text else MyraColors.text3)
  }
}

@Composable
private fun Caption(parts: List<Any>, color: Color = MyraColors.text3) {
  Text(
    parts.joinToString(" · "), Modifier.padding(top = 2.dp), style = MyraType.caption,
    color = color, maxLines = 1, overflow = TextOverflow.Ellipsis,
  )
}

@Composable
fun LandscapeTile(
  card: TitleCard,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  onLongClick: (() -> Unit)? = null,
  onPlayKey: (() -> Unit)? = null,
  similar: Boolean = false,
) {
  val size = if (similar) similarSize else TileSize
  Column(Modifier.width(size.width)) {
    FocusSurface(
      onClick, card.description(), if (similar) MyraShapes.still else MyraShapes.card,
      modifier.size(size), onLongClick, onPlayKey,
    ) {
      CardArt(card.tile ?: card.backdrop, size, Modifier.fillMaxSize())
      Box(Modifier.fillMaxSize().background(if (similar) similarShade else tileShade))
      if (similar) {
        Text(
          card.title, Modifier.align(Alignment.BottomStart).padding(horizontal = 10.dp, vertical = 8.dp),
          style = MyraType.similar, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
      } else card.resume?.let {
        ProgressBar(
          it.progress, Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp, vertical = 7.dp).fillMaxWidth(),
          track = Color.White.copy(alpha = .38f),
        )
      }
    }
    if (!similar) {
      Text(card.title, Modifier.padding(top = 8.dp), style = MyraType.action, maxLines = 1, overflow = TextOverflow.Ellipsis)
      card.resume?.let { Caption(listOfNotNull(it.episodeLabel, "${it.remainingMinutes} min left")) }
    }
  }
}

@Composable
fun WatchedBadge(modifier: Modifier = Modifier) {
  Box(modifier.clip(MyraShapes.pill).background(Color(0xB3000000)).padding(3.dp)) {
    Icon(MyraIcons.check, "Watched", Modifier.size(12.dp), tint = MyraColors.text)
  }
}
