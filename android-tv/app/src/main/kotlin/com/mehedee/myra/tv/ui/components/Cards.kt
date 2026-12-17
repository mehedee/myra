package com.mehedee.myra.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.model.TitleCard
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType

val PosterSize = DpSize(120.dp, 180.dp)
val TileSize = DpSize(188.dp, 106.dp)
private val similarSize = DpSize(160.dp, 82.dp)
private val tileShade = Brush.verticalGradient(.64f to Color.Transparent, 1f to Color(0xC9020711))
private val similarShade = Brush.verticalGradient(.3f to Color.Transparent, .82f to Color(0xEA02070C))

private fun TitleCard.description() = listOfNotNull(
  title, year, language, resume?.episodeLabel, resume?.let { "${it.remainingMinutes} minutes left" },
  "watched".takeIf { watched },
).joinToString(", ")

@Composable
fun PosterCard(
  card: TitleCard,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  onLongClick: (() -> Unit)? = null,
  onPlayKey: (() -> Unit)? = null,
) {
  Column(Modifier.width(PosterSize.width)) {
    FocusSurface(onClick, card.description(), MyraShapes.card, modifier.size(PosterSize), onLongClick, onPlayKey) {
      CardArt(card.poster, PosterSize, Modifier.fillMaxSize())
      if (card.poster.overlayTitle || (card.poster.url == null && card.poster.drawable == null)) {
        if (card.poster.overlayTitle) Box(Modifier.fillMaxSize().background(similarShade))
        Text(
          card.title, Modifier.align(Alignment.BottomStart).padding(12.dp),
          style = MyraType.title.copy(fontSize = if (card.title.split(" ").any { it.length >= 9 }) 17.sp else 22.5.sp, letterSpacing = (-1).sp, fontWeight = FontWeight.Bold),
          maxLines = 5, overflow = TextOverflow.Ellipsis,
        )
      }
      if (card.watched) WatchedBadge(Modifier.align(Alignment.TopEnd).padding(6.dp))
    }
    Text(card.title, Modifier.padding(top = 9.dp), style = MyraType.poster, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Caption(listOfNotNull(card.year, card.language))
  }
}

@Composable
private fun Caption(parts: List<Any>) {
  Text(
    parts.joinToString("  ·  "), Modifier.padding(top = 2.dp), style = MyraType.caption,
    color = MyraColors.text3, maxLines = 1, overflow = TextOverflow.Ellipsis,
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
          track = Color(0x61FFFFFF),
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
