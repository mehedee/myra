package com.mehedee.myra.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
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
import com.mehedee.myra.tv.ui.theme.Spacing

val PosterSize = DpSize(100.dp, 150.dp)
val TileSize = DpSize(196.dp, 110.dp)

private val textShade = Brush.verticalGradient(0.25f to Color.Transparent, 1f to Color(0xE6000000))
private val badgeBack = Color(0xB3000000)

private fun TitleCard.description() = buildString {
  append(title)
  year?.let { append(", $it") }
  resume?.let { append(", ${it.remainingMinutes} minutes left") }
  if (watched) append(", watched")
}

/** 2:3 poster. Without artwork the title is set on the gradient. */
@Composable
fun PosterCard(
  card: TitleCard,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  onLongClick: (() -> Unit)? = null,
  onPlayKey: (() -> Unit)? = null,
) {
  FocusSurface(
    onClick = onClick,
    onLongClick = onLongClick,
    onPlayKey = onPlayKey,
    description = card.description(),
    shape = MyraShapes.card,
    modifier = modifier.size(PosterSize),
  ) {
    CardArt(card.poster, PosterSize, Modifier.fillMaxSize())
    if (card.poster.url == null) {
      Box(Modifier.fillMaxSize().background(textShade))
      Text(
        card.title,
        Modifier.align(Alignment.BottomStart).padding(Spacing.s),
        style = MyraType.label,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (card.watched) WatchedBadge(Modifier.align(Alignment.TopEnd).padding(6.dp))
    card.resume?.let { ProgressBar(it.progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth(), height = 3) }
  }
}

/** 16:9 tile with title, time left and progress. */
@Composable
fun LandscapeTile(
  card: TitleCard,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  onLongClick: (() -> Unit)? = null,
  onPlayKey: (() -> Unit)? = null,
) {
  FocusSurface(
    onClick = onClick,
    onLongClick = onLongClick,
    onPlayKey = onPlayKey,
    description = card.description(),
    shape = MyraShapes.card,
    modifier = modifier.size(TileSize),
  ) {
    CardArt(card.backdrop, TileSize, Modifier.fillMaxSize())
    Box(Modifier.fillMaxSize().background(textShade))
    Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 10.dp, vertical = 8.dp)) {
      Text(card.title, style = MyraType.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
      card.resume?.let { resume ->
        Text(
          listOfNotNull(resume.episodeLabel, "${resume.remainingMinutes} min left").joinToString("  ·  "),
          style = MyraType.caption,
          color = MyraColors.text,
          maxLines = 1,
        )
        ProgressBar(resume.progress, Modifier.padding(top = 5.dp).fillMaxWidth(), height = 3)
      }
    }
  }
}

@Composable
fun WatchedBadge(modifier: Modifier = Modifier) {
  Box(modifier.clip(MyraShapes.pill).background(badgeBack).padding(3.dp)) {
    Icon(MyraIcons.check, "Watched", Modifier.size(12.dp), tint = MyraColors.text)
  }
}
